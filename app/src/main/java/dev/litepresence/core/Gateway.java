package dev.litepresence.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Random;

/**
 * Sesi Discord Gateway: hello, identify/resume, heartbeat, pembaruan presence, dan koneksi ulang
 * otomatis (backoff eksponensial) yang tahan banting untuk dijalankan 24 jam.
 *
 * Semua state hanya disentuh di thread {@link Sched}. Satu-satunya thread lain adalah
 * thread pembaca soket (hidup hanya selama ada koneksi) yang mengirim hasil parse lewat post().
 */
public final class Gateway {

    public interface Listener {
        void onState(int state, String info);

        /** Kesalahan yang tidak boleh dicoba ulang (token ditolak, dsb). */
        void onFatal(int code, String why);

        void log(String msg);
    }

    public static final int OFF = 0, CONNECTING = 1, ONLINE = 2, WAITING = 3, NO_NET = 4, FATAL = 5;

    /** Parameter waktu; dapat diubah untuk pengujian. */
    public static final class Tune {
        public long backoffBase = 1000;
        public long backoffMax = 60000;
        public long presenceGap = 4000;
        public long connectTimeout = 15000;
        public long netDelay = 1500;
        /** Interval heartbeat dari server di bawah ini dianggap tidak masuk akal dan diganti 41,25 dtk. */
        public long minInterval = 1000;
    }

    public final Tune tune = new Tune();

    private final Sched sched;
    private final Listener ls;
    private final String baseUrl;
    private final Random rnd = new Random();

    private String token = "";
    private String props = "";
    private boolean wantRun;
    private boolean netUp = true;
    private boolean busy;
    private int state = OFF;
    private String stateInfo = "";
    private String userName = "";
    private int gen;
    private int attempts;
    private Ws ws;
    private String sessionId;
    private String resumeUrl;
    private long seq = -1;
    private long interval = 41250;
    private boolean acked = true;
    private long onlineSince;
    private String pending;
    private String sent;
    private long lastSend = Long.MIN_VALUE / 4;
    private boolean flushScheduled;

    private final Runnable connectTask = this::connectNow;
    private final Runnable hbTask = this::heartbeat;
    private final Runnable flushTask = () -> {
        flushScheduled = false;
        flushPresence();
    };

    public Gateway(Sched sched, Listener ls, String baseUrl) {
        this.sched = sched;
        this.ls = ls;
        this.baseUrl = baseUrl;
    }

    // ------------------------------------------------------------------ API (aman dari thread mana pun)

    /** Mulai (atau mulai ulang) koneksi. platform: "desktop" atau "android". */
    public void start(final String token, final String platform) {
        sched.post(() -> {
            this.token = token;
            this.props = "android".equals(platform)
                    ? "{\"os\":\"Android\",\"browser\":\"Discord Android\",\"device\":\"Android\"}"
                    : "{\"os\":\"Windows\",\"browser\":\"Discord Client\",\"device\":\"LitePresence\"}";
            wantRun = true;
            if (state == FATAL) state = OFF;
            attempts = 0;
            sched.cancel(connectTask);
            connectNow();
        });
    }

    /** Berhenti dan keluar dengan rapi (close 1000) sehingga status langsung offline. */
    public void stop() {
        sched.post(() -> {
            wantRun = false;
            Ws w = ws;
            if (w != null && state == ONLINE) {
                try {
                    w.sendClose(1000);
                } catch (IOException ignore) {
                    // abaikan
                }
            }
            dropSocket();
            sched.cancel(connectTask);
            sched.cancel(flushTask);
            flushScheduled = false;
            sessionId = null;
            resumeUrl = null;
            seq = -1;
            sent = null;
            setState(OFF, "");
        });
    }

    /** Presence (isi "d" dari op 3, berupa JSON). Digabung otomatis agar tidak melanggar rate limit. */
    public void setPresence(final String presenceJson) {
        sched.post(() -> {
            pending = presenceJson;
            flushPresence();
        });
    }

    public void netDown() {
        sched.post(() -> {
            netUp = false;
            dropSocket();
            sched.cancel(connectTask);
            if (wantRun && state != FATAL) setState(NO_NET, "");
        });
    }

    public void netUp() {
        sched.post(() -> {
            netUp = true;
            if (wantRun && state != FATAL && !busy) {
                sched.cancel(connectTask);
                sched.postDelayed(connectTask, tune.netDelay);
            }
        });
    }

    /** Jaringan berganti (Wi-Fi <-> seluler): putuskan soket lama dan sambung lagi. */
    public void networkChanged() {
        sched.post(() -> {
            if (wantRun && state != FATAL && busy) {
                dropSocket();
                scheduleReconnect(tune.netDelay);
            }
        });
    }

    // ------------------------------------------------------------------ koneksi

    private void connectNow() {
        if (!wantRun || busy || state == FATAL) return;
        if (!netUp) {
            setState(NO_NET, "");
            return;
        }
        final int g = ++gen;
        busy = true;
        final String url = (sessionId != null && seq >= 0 && resumeUrl != null) ? resumeUrl : baseUrl;
        setState(CONNECTING, "");
        Thread t = new Thread(() -> readerLoop(g, url), "lp-gw-read");
        t.setDaemon(true);
        t.start();
    }

    /** Berjalan di thread pembaca. */
    private void readerLoop(final int g, String url) {
        Ws w = null;
        int code = -1;
        String reason = "";
        try {
            w = Ws.connect(url, (int) tune.connectTimeout);
            final Ws fw = w;
            sched.post(() -> onOpen(g, fw));
            while (true) {
                InputStream msg = w.nextMessage();
                if (msg == null) break;
                MiniJson.Msg m = new MiniJson.Msg();
                MiniJson.parseGateway(msg, m);
                sched.post(() -> onFrame(g, m));
            }
            code = w.closeCode;
            reason = w.closeReason;
        } catch (Throwable e) {
            reason = e.toString();
        } finally {
            if (w != null) w.close();
        }
        final int fc = code;
        final String fr = reason;
        sched.post(() -> onClosed(g, fc, fr));
    }

    private void onOpen(int g, Ws w) {
        if (g != gen || !wantRun) {
            w.close();
            return;
        }
        ws = w;
    }

    private void onFrame(int g, MiniJson.Msg m) {
        if (g != gen || ws == null) return;
        if (m.s >= 0) seq = m.s;
        switch (m.op) {
            case 10:
                hello(m);
                break;
            case 11:
                acked = true;
                break;
            case 1:
                sendHeartbeat();
                break;
            case 0:
                dispatch(m);
                break;
            case 7:
                ls.log("server meminta reconnect (op 7)");
                dropSocket();
                scheduleReconnect(300);
                break;
            case 9:
                ls.log("sesi tidak valid, dapat dilanjutkan=" + m.dBool);
                if (m.dBool != 1) clearSession();
                dropSocket();
                scheduleReconnect(1000 + rnd.nextInt(4000));
                break;
            default:
                break;
        }
    }

    private void hello(MiniJson.Msg m) {
        interval = m.interval >= tune.minInterval ? m.interval : 41250;
        ws.setReadTimeout((int) Math.min(interval * 2 + 15000, Integer.MAX_VALUE));
        acked = true;
        boolean resume = sessionId != null && seq >= 0;
        String payload = resume
                ? "{\"op\":6,\"d\":{\"token\":" + MiniJson.quote(token) + ",\"session_id\":" + MiniJson.quote(sessionId) + ",\"seq\":" + seq + "}}"
                : "{\"op\":2,\"d\":{\"token\":" + MiniJson.quote(token) + ",\"capabilities\":65,\"compress\":false,\"properties\":" + props + "}}";
        ls.log(resume ? "mengirim RESUME" : "mengirim IDENTIFY");
        if (!send(payload)) return;
        sched.cancel(hbTask);
        sched.postDelayed(hbTask, (long) (interval * rnd.nextDouble()));
    }

    private void dispatch(MiniJson.Msg m) {
        if ("READY".equals(m.t)) {
            sessionId = m.sessionId;
            resumeUrl = normalizeResume(m.resumeUrl);
            userName = m.userName == null ? "" : m.userName;
            onlineSince = sched.now();
            sent = null;
            setState(ONLINE, userName);
            flushPresence();
        } else if ("RESUMED".equals(m.t)) {
            onlineSince = sched.now();
            setState(ONLINE, userName);
            flushPresence();
        }
    }

    private void onClosed(int g, int code, String reason) {
        if (g != gen) return;
        ws = null;
        busy = false;
        sched.cancel(hbTask);
        ls.log("koneksi ditutup, kode=" + code + " " + reason);
        if (!wantRun) return;
        if (onlineSince > 0 && sched.now() - onlineSince > 30000) attempts = 0;
        onlineSince = 0;
        if (code == 4004 || (code >= 4010 && code <= 4014)) {
            setState(FATAL, "kode " + code);
            ls.onFatal(code, reason);
            return;
        }
        if (code == 1000 || code == 1001 || code == 4003 || code == 4005 || code == 4007 || code == 4009) clearSession();
        scheduleReconnect(code == 4008 ? 30000 : -1);
    }

    // ------------------------------------------------------------------ heartbeat

    private void heartbeat() {
        if (ws == null) return;
        if (!acked) {
            ls.log("heartbeat tidak dibalas, menyambung ulang");
            dropSocket();
            scheduleReconnect(500);
            return;
        }
        sendHeartbeat();
    }

    private void sendHeartbeat() {
        acked = false;
        if (send("{\"op\":1,\"d\":" + (seq >= 0 ? Long.toString(seq) : "null") + "}")) {
            sched.cancel(hbTask);
            sched.postDelayed(hbTask, interval);
        }
    }

    // ------------------------------------------------------------------ presence

    private void flushPresence() {
        if (state != ONLINE || ws == null || pending == null || pending.equals(sent)) return;
        long wait = lastSend + tune.presenceGap - sched.now();
        if (wait > 0) {
            if (!flushScheduled) {
                flushScheduled = true;
                sched.postDelayed(flushTask, wait);
            }
            return;
        }
        if (send("{\"op\":3,\"d\":" + pending + "}")) {
            sent = pending;
            lastSend = sched.now();
        }
    }

    // ------------------------------------------------------------------ util

    private boolean send(String s) {
        Ws w = ws;
        if (w == null) return false;
        try {
            w.sendText(s);
            return true;
        } catch (IOException e) {
            ls.log("gagal kirim: " + e);
            dropSocket();
            scheduleReconnect(-1);
            return false;
        }
    }

    private void dropSocket() {
        gen++;
        busy = false;
        sched.cancel(hbTask);
        Ws w = ws;
        ws = null;
        if (w != null) w.close();
    }

    private void clearSession() {
        sessionId = null;
        resumeUrl = null;
        seq = -1;
        sent = null;
    }

    private void scheduleReconnect(long fixedDelay) {
        if (!wantRun || state == FATAL) return;
        sched.cancel(connectTask);
        if (!netUp) {
            setState(NO_NET, "");
            return;
        }
        long d = fixedDelay >= 0 ? fixedDelay : backoff(attempts++);
        setState(WAITING, (d / 1000) + " dtk");
        sched.postDelayed(connectTask, d);
    }

    private long backoff(int n) {
        long d = tune.backoffBase << Math.min(n, 10);
        if (d > tune.backoffMax || d <= 0) d = tune.backoffMax;
        return d + (long) (rnd.nextDouble() * d * 0.25);
    }

    private void setState(int s, String info) {
        if (s == state && info.equals(stateInfo)) return;
        state = s;
        stateInfo = info;
        ls.onState(s, info);
    }

    /** resume_gateway_url hanya diterima bila wss:// ke *.discord.gg (token tidak akan dikirim ke host lain). */
    static String normalizeResume(String u) {
        if (u == null) return null;
        try {
            URI x = new URI(u);
            String h = x.getHost();
            if (h == null || !"wss".equalsIgnoreCase(x.getScheme())) return null;
            if (!(h.equals("discord.gg") || h.endsWith(".discord.gg"))) return null;
            return "wss://" + h + "/?v=10&encoding=json";
        } catch (Exception e) {
            return null;
        }
    }
}
