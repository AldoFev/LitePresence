package dev.litepresence;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

import dev.litepresence.core.Gateway;
import dev.litepresence.core.MiniJson;

/**
 * Otak aplikasi: menerima kejadian (aplikasi di depan, layar, jaringan, pengaturan), memutuskan apakah harus
 * terhubung ke Discord dan presence apa yang ditampilkan. Semua berjalan di SATU thread (lp-ctl), sehingga
 * tidak ada lock dan tidak ada balapan data.
 */
final class Engine implements Gateway.Listener {
    private static final String HOME = "\u0000home";
    private static final String GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json";
    private static final HashSet<String> BUILTIN_IGNORED = new HashSet<>(Arrays.asList(
            "com.android.systemui", "android",
            "com.google.android.permissioncontroller", "com.android.permissioncontroller"));

    private final PresenceService host;
    private final Context ctx;
    private final PackageManager pm;
    private final Handler h;
    private final Gateway gw;
    private final Assets assets;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.getDefault());

    private UsagePoller poller;
    private PowerManager.WakeLock wl;
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback netCb;
    private Network curNet;

    private volatile boolean paused;
    private boolean started, fatal, gwRunning;
    private boolean screenOn = true, offApplied, onWifi;
    private String token = "";
    private String candidate, fg, appPkg;
    private long appSince, sessionStart;
    private String lastJson = "", lastNotif = "";
    private int level = -1;
    private boolean charging;
    private final HashSet<String> homePkgs = new HashSet<>();
    private final HashSet<String> imePkgs = new HashSet<>();
    private final HashMap<String, String> labels = new HashMap<>();

    private final Runnable commitTask = this::commit;
    private final Runnable offTask = () -> {
        offApplied = true;
        recompute();
    };
    private final Runnable refreshTask = () -> {
        lastJson = "";
        recompute();
    };
    private final Runnable recomputeTask = this::recompute;

    Engine(PresenceService host, Looper looper) {
        this.host = host;
        this.ctx = host.getApplicationContext();
        this.pm = ctx.getPackageManager();
        this.h = new Handler(looper);
        this.gw = new Gateway(new HandlerSched(h), this, GATEWAY_URL);
        this.assets = new Assets(ctx, new Runnable() {
            @Override
            public void run() {
                h.post(recomputeTask);
            }
        });
    }

    // ------------------------------------------------------------------ siklus hidup

    void start() {
        h.post(() -> {
            started = true;
            sessionStart = System.currentTimeMillis();
            token = Cfg.token();
            PowerManager p = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            screenOn = p == null || p.isInteractive();
            if (!screenOn) { // dimulai saat layar sudah mati (mis. service dihidupkan ulang sistem): ikuti aturan layar mati
                int d = Cfg.offDelay();
                if (d <= 0) offApplied = true;
                else h.postDelayed(offTask, d * 1000L);
            }
            loadSystemPackages();
            registerNet();
            startDetector();
            recompute();
        });
    }

    /** Berhenti dengan rapi; {@code done} dijalankan setelah soket Discord ditutup (urutan FIFO di handler). */
    void stop(final Runnable done) {
        h.post(() -> {
            started = false;
            h.removeCallbacks(commitTask);
            h.removeCallbacks(offTask);
            h.removeCallbacks(refreshTask);
            if (poller != null) poller.stop();
            unregisterNet();
            releaseWake();
            gwRunning = false;
            gw.stop();
            assets.shutdown();
            h.post(done);
        });
    }

    boolean isPaused() {
        return paused;
    }

    // ------------------------------------------------------------------ kejadian masuk (aman dari thread mana pun)

    /** Dipanggil detektor (aksesibilitas / usage stats) saat ada aplikasi yang tampil di depan. */
    void onForegroundRaw(final String pkg) {
        h.post(() -> foreground(pkg));
    }

    void onScreen(final boolean on) {
        h.post(() -> {
            if (!started) return;
            screenOn = on;
            h.removeCallbacks(offTask);
            if (on) {
                offApplied = false;
                loadSystemPackages(); // launcher/keyboard bawaan bisa saja diganti sejak terakhir dibaca
            } else {
                int d = Cfg.offDelay();
                if (d <= 0) offApplied = true;
                else h.postDelayed(offTask, d * 1000L);
            }
            if (poller != null) poller.setActive(on);
            recompute();
        });
    }

    void configChanged() {
        h.post(() -> {
            if (!started) return;
            lastJson = "";
            startDetector();
            recompute();
        });
    }

    void togglePause() {
        h.post(() -> {
            paused = !paused;
            recompute();
            host.refreshActions();
        });
    }

    /** Dipanggil setelah login baru berhasil. */
    void loginChanged() {
        h.post(() -> {
            if (!started) return;
            token = Cfg.token();
            fatal = false;
            lastJson = "";
            if (gwRunning) {
                gw.stop();
                gwRunning = false;
            }
            recompute();
        });
    }

    // ------------------------------------------------------------------ aplikasi di depan

    private void foreground(String pkg) {
        if (!started || pkg == null || pkg.equals(ctx.getPackageName()) || isIgnored(pkg)) return;
        String c = homePkgs.contains(pkg) ? HOME : pkg;
        if (c.equals(candidate)) return;
        candidate = c;
        h.removeCallbacks(commitTask);
        int sec = Cfg.debounce();
        if (sec <= 0) commit();
        else h.postDelayed(commitTask, sec * 1000L);
    }

    private void commit() {
        String c = candidate;
        if (c == null || c.equals(fg)) return;
        fg = c;
        if (!c.equals(HOME)) {
            appPkg = c;
            appSince = System.currentTimeMillis();
        }
        recompute();
    }

    private boolean isIgnored(String pkg) {
        if (BUILTIN_IGNORED.contains(pkg) || imePkgs.contains(pkg)) return true;
        String u = Cfg.ignore();
        if (u.isEmpty()) return false;
        for (String p : u.split("[,;\\s]+")) {
            if (p.equals(pkg)) return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private void loadSystemPackages() {
        homePkgs.clear();
        imePkgs.clear();
        try {
            Intent hi = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo ri : pm.queryIntentActivities(hi, 0)) {
                if (ri.activityInfo != null) homePkgs.add(ri.activityInfo.packageName);
            }
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                for (InputMethodInfo i : imm.getEnabledInputMethodList()) imePkgs.add(i.getPackageName());
            }
        } catch (RuntimeException e) {
            Logx.i("gagal memuat daftar launcher/keyboard: " + e);
        }
    }

    private void startDetector() {
        if (Cfg.detect().equals("usage")) {
            if (poller == null) poller = new UsagePoller(ctx, h, this);
            poller.start(Math.max(1, Cfg.poll()) * 1000L, screenOn);
        } else if (poller != null) {
            poller.stop();
        }
    }

    // ------------------------------------------------------------------ keputusan utama

    private void recompute() {
        if (!started) return;
        readBattery();
        String why = "";
        boolean want = true;
        if (!Cfg.enabled()) {
            want = false;
            why = "Nonaktif";
        } else if (paused) {
            want = false;
            why = "Dijeda";
        } else if (fatal) {
            want = false;
            why = "Token ditolak, login ulang";
        } else if (token.isEmpty()) {
            want = false;
            why = "Belum login";
        } else if (Cfg.wifiOnly() && !onWifi) {
            want = false;
            why = "Menunggu Wi-Fi";
        } else if (!batteryOk()) {
            want = false;
            why = "Baterai rendah";
        } else if (!screenOn && offApplied && Cfg.screenOff().equals("disconnect")) {
            want = false;
            why = "Layar mati";
        }
        State.idle = why;
        if (!want) {
            if (gwRunning) {
                gw.stop();
                gwRunning = false;
            }
            lastJson = "";
            State.app = "";
            releaseWake();
            h.removeCallbacks(refreshTask);
            refreshNotif();
            State.changed();
            return;
        }
        if (!gwRunning) {
            gw.start(token, Cfg.platform());
            gwRunning = true;
            lastJson = "";
        }
        String json = presenceJson();
        if (!json.equals(lastJson)) {
            lastJson = json;
            gw.setPresence(json);
        }
        updateWake();
        scheduleRefresh();
        refreshNotif();
        State.changed();
    }

    private String target() {
        if (!screenOn && offApplied && Cfg.screenOff().equals("clear")) return null;
        if (fg == null) return null;
        if (fg.equals(HOME)) return Cfg.home().equals("keep") ? appPkg : null;
        return fg;
    }

    private String presenceJson() {
        String status = Cfg.status();
        if (!(status.equals("online") || status.equals("idle") || status.equals("dnd") || status.equals("invisible"))) {
            status = "online";
        }
        String tgt = target();
        String act = null;
        State.app = "";
        if (tgt != null) {
            act = buildActivity(tgt);
            if (act != null) State.app = labelOf(tgt);
        }
        return "{\"since\":0,\"activities\":[" + (act == null ? "" : act) + "],\"status\":\"" + status
                + "\",\"afk\":" + Cfg.afk() + "}";
    }

    /** Membangun objek activity untuk paket ini, atau null bila aplikasi harus disembunyikan. */
    private String buildActivity(String pkg) {
        Rules.Rule r = Rules.get(pkg);
        if (r != null && r.mode == Rules.HIDE) return null;
        if (Cfg.appMode().equals("listed") && (r == null || r.mode != Rules.SHOW)) return null;
        String label = labelOf(pkg);

        String nameT = r != null && !r.name.isEmpty() ? r.name : Cfg.pname();
        String detT = r != null && !r.details.isEmpty() ? r.details : Cfg.pdetails();
        String stT = r != null && !r.state.isEmpty() ? r.state : Cfg.pstate();

        String name = cut(tpl(nameT, pkg, label), 128);
        if (name.trim().isEmpty()) name = label;
        int type = Cfg.ptype();
        if (type != 0 && type != 1 && type != 2 && type != 3 && type != 5) type = 0;
        String appId = Cfg.appId();
        boolean idOk = appId.matches("\\d{5,25}");

        StringBuilder a = new StringBuilder(256);
        a.append("{\"name\":").append(MiniJson.quote(name)).append(",\"type\":").append(type);
        if (idOk) a.append(",\"application_id\":").append(MiniJson.quote(appId));
        String det = cut(tpl(detT, pkg, label), 128);
        if (det.trim().length() >= 2) a.append(",\"details\":").append(MiniJson.quote(det));
        String st = cut(tpl(stT, pkg, label), 128);
        if (st.trim().length() >= 2) a.append(",\"state\":").append(MiniJson.quote(st));

        long start = 0;
        String tm = Cfg.timer();
        if (tm.equals("app")) start = appSince;
        else if (tm.equals("session")) start = sessionStart;
        if (start > 0) a.append(",\"timestamps\":{\"start\":").append(start).append('}');

        // gambar besar: aturan aplikasi > ikon Play Store (bila dipilih) > URL global
        String bigUrl = r != null && !r.image.isEmpty() ? r.image : null;
        if (bigUrl == null) {
            String mode = Cfg.imgMode();
            if (mode.equals("play")) {
                bigUrl = assets.playIcon(pkg);
                if (bigUrl == null) bigUrl = Cfg.bigUrl();
            } else if (mode.equals("fixed")) {
                bigUrl = Cfg.bigUrl();
            }
        }
        String big = bigUrl == null ? null : assets.resolve(bigUrl, token, appId);
        String small = assets.resolve(Cfg.smallUrl(), token, appId);
        StringBuilder as = new StringBuilder();
        if (big != null) {
            as.append("\"large_image\":").append(MiniJson.quote(big));
            String bt = cut(tpl(Cfg.bigText(), pkg, label), 128);
            if (bt.trim().length() >= 2) as.append(",\"large_text\":").append(MiniJson.quote(bt));
        }
        if (small != null) {
            if (as.length() > 0) as.append(',');
            as.append("\"small_image\":").append(MiniJson.quote(small));
            String sx = cut(tpl(Cfg.smallText(), pkg, label), 128);
            if (sx.trim().length() >= 2) as.append(",\"small_text\":").append(MiniJson.quote(sx));
        }
        if (as.length() > 0) a.append(",\"assets\":{").append(as).append('}');

        if (idOk) { // tombol hanya muncul bila Application ID terisi
            StringBuilder labelsJson = new StringBuilder();
            StringBuilder urlsJson = new StringBuilder();
            addButton(labelsJson, urlsJson, tpl(Cfg.b1l(), pkg, label), Cfg.b1u());
            addButton(labelsJson, urlsJson, tpl(Cfg.b2l(), pkg, label), Cfg.b2u());
            if (labelsJson.length() > 0) {
                a.append(",\"buttons\":[").append(labelsJson).append("],\"metadata\":{\"button_urls\":[")
                        .append(urlsJson).append("]}");
            }
        }
        if (type == 1) {
            String u = Cfg.streamUrl();
            if (u.startsWith("http")) a.append(",\"url\":").append(MiniJson.quote(u));
        }
        return a.append('}').toString();
    }

    private static void addButton(StringBuilder labelsJson, StringBuilder urlsJson, String label, String url) {
        label = cut(label.trim(), 32);
        if (label.isEmpty() || !url.matches("https?://\\S{3,500}")) return;
        if (labelsJson.length() > 0) {
            labelsJson.append(',');
            urlsJson.append(',');
        }
        labelsJson.append(MiniJson.quote(label));
        urlsJson.append(MiniJson.quote(url));
    }

    private static String cut(String s, int max) {
        if (s.length() <= max) return s;
        int n = max;
        if (Character.isHighSurrogate(s.charAt(n - 1))) n--;
        return s.substring(0, n);
    }

    /** Mengganti variabel {app} {pkg} {battery} {charging} {net} {model} {time}. */
    private String tpl(String t, String pkg, String label) {
        if (t == null || t.isEmpty()) return "";
        if (t.indexOf('{') < 0) return t;
        String out = t.replace("{app}", label).replace("{pkg}", pkg);
        if (out.indexOf('{') >= 0) {
            out = out.replace("{battery}", level < 0 ? "?" : level + "%")
                    .replace("{charging}", charging ? "⚡" : "")
                    .replace("{net}", curNet == null ? "Offline" : (onWifi ? "Wi-Fi" : "Seluler"))
                    .replace("{model}", Build.MODEL == null ? "" : Build.MODEL)
                    .replace("{time}", clock.format(new Date()));
        }
        return out;
    }

    private String labelOf(String pkg) {
        String l = labels.get(pkg);
        if (l != null) return l;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            l = String.valueOf(pm.getApplicationLabel(ai));
        } catch (PackageManager.NameNotFoundException e) {
            l = pkg;
        }
        if (labels.size() > 300) labels.clear();
        labels.put(pkg, l);
        return l;
    }

    // ------------------------------------------------------------------ baterai, jaringan, wake lock

    private void readBattery() {
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return;
        int l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        level = (l < 0 || sc <= 0) ? -1 : l * 100 / sc;
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
    }

    private boolean batteryOk() {
        int min = Cfg.minBat();
        return min <= 0 || level < 0 || charging || level >= min;
    }

    private void updateWake() {
        if (gwRunning && Cfg.wakeLock()) {
            if (wl == null) {
                PowerManager p = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (p == null) return;
                wl = p.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LitePresence:gateway");
                wl.setReferenceCounted(false);
            }
            if (!wl.isHeld()) wl.acquire();
        } else {
            releaseWake();
        }
    }

    private void releaseWake() {
        if (wl != null && wl.isHeld()) wl.release();
    }

    private void scheduleRefresh() {
        h.removeCallbacks(refreshTask);
        int m = Cfg.refresh();
        if (m > 0 && gwRunning && screenOn) h.postDelayed(refreshTask, m * 60000L);
    }

    private void registerNet() {
        cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        netCb = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                boolean changed = curNet != null && !curNet.equals(n);
                curNet = n;
                if (changed) gw.networkChanged();
                else gw.netUp();
                recompute();
            }

            @Override
            public void onLost(Network n) {
                if (n.equals(curNet)) {
                    curNet = null;
                    gw.netDown();
                    recompute();
                }
            }

            @Override
            public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
                boolean w = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                if (w != onWifi) {
                    onWifi = w;
                    recompute();
                }
            }
        };
        try {
            cm.registerDefaultNetworkCallback(netCb, h); // callback berjalan di thread kontrol
            if (cm.getActiveNetwork() == null) gw.netDown();
        } catch (RuntimeException e) {
            Logx.i("callback jaringan gagal: " + e);
            netCb = null;
        }
    }

    private void unregisterNet() {
        if (cm != null && netCb != null) {
            try {
                cm.unregisterNetworkCallback(netCb);
            } catch (RuntimeException ignore) {
                // sudah tidak terdaftar
            }
        }
        netCb = null;
    }

    // ------------------------------------------------------------------ Gateway.Listener (berjalan di thread kontrol)

    private void refreshNotif() {
        if (!started) return; // service sedang berhenti: jangan memunculkan notifikasi lagi
        String t;
        switch (State.conn) {
            case Gateway.ONLINE:
                t = "Online" + (State.info.isEmpty() ? "" : " sebagai " + State.info)
                        + (State.app.isEmpty() ? " • tanpa aplikasi" : " • " + State.app);
                break;
            case Gateway.CONNECTING:
                t = "Menyambung ke Discord…";
                break;
            case Gateway.WAITING:
                t = "Mencoba lagi (" + State.info + ")";
                break;
            case Gateway.NO_NET:
                t = "Menunggu jaringan…";
                break;
            case Gateway.FATAL:
                t = "Token ditolak, login ulang";
                break;
            default:
                t = State.idle.isEmpty() ? "Siap" : State.idle;
        }
        if (!t.equals(lastNotif)) {
            lastNotif = t;
            host.updateNotification(t);
        }
    }

    @Override
    public void onState(int state, String info) {
        State.conn = state;
        State.info = info;
        Logx.i("gateway: " + stateName(state) + (info.isEmpty() ? "" : " (" + info + ")"));
        refreshNotif();
        State.changed();
    }

    @Override
    public void onFatal(int code, String why) {
        fatal = true;
        gwRunning = false;
        Logx.i("gateway menolak koneksi (" + code + "): " + why);
        recompute();
    }

    @Override
    public void log(String msg) {
        Logx.i("gw: " + msg);
    }

    private static String stateName(int s) {
        switch (s) {
            case Gateway.CONNECTING: return "menyambung";
            case Gateway.ONLINE: return "online";
            case Gateway.WAITING: return "menunggu coba lagi";
            case Gateway.NO_NET: return "tanpa jaringan";
            case Gateway.FATAL: return "ditolak";
            default: return "mati";
        }
    }
}
