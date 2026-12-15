package dev.litepresence;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import dev.litepresence.core.Gateway;

/** Layar utama: saklar, status koneksi, dan daftar langkah persiapan (login, deteksi, baterai, notifikasi). */
public class MainActivity extends Activity {
    private TextView statusTv, subTv;
    private Switch master;
    private LinearLayout rows;
    private boolean updating;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("LitePresence");
        int pad = Ui.dp(this, 16);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = Ui.col(this);
        root.setPadding(pad, pad, pad, pad);

        statusTv = Ui.text(this, "", 24, true);
        subTv = Ui.text(this, "", 14, false);
        master = new Switch(this);
        master.setText("Aktifkan Rich Presence");
        master.setTextSize(18);
        master.setOnCheckedChangeListener((v, on) -> {
            if (!updating) onMaster(on);
        });
        rows = Ui.col(this);

        root.addView(statusTv);
        root.addView(subTv);
        root.addView(master);
        Ui.margin(master, 0, pad, 0, pad);
        root.addView(rows);

        root.addView(Ui.button(this, "Pengaturan tampilan & hemat daya",
                v -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(Ui.button(this, "Aturan per-aplikasi",
                v -> startActivity(new Intent(this, AppsActivity.class))));
        root.addView(Ui.button(this, "Lihat log", v -> showLog()));

        TextView foot = Ui.text(this,
                "Catatan: aplikasi ini memakai token akun Discord-mu untuk terhubung ke gateway seperti Kizzy. "
                        + "Hal ini tidak diizinkan secara resmi oleh Discord (risiko akun dibatasi, walau kecil). "
                        + "Token disimpan terenkripsi di perangkat ini dan hanya dikirim ke discord.com. "
                        + "Gunakan dengan risiko sendiri.", 12, false);
        root.addView(foot);
        Ui.margin(foot, 0, pad, 0, 0);

        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        State.listen(this::refresh);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        State.listen(null);
    }

    private void onMaster(boolean on) {
        if (on) {
            if (!Cfg.hasToken()) {
                Ui.toast(this, "Login Discord dulu.");
                refresh();
                return;
            }
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
            Cfg.setEnabled(true);
            PresenceService.start(this);
        } else {
            Cfg.setEnabled(false);
            PresenceService.stop(this);
        }
        refresh();
    }

    private void refresh() {
        boolean enabled = Cfg.enabled();
        updating = true;
        master.setChecked(enabled);
        updating = false;

        String s;
        if (!State.running) {
            s = enabled ? "Memulai…" : "Mati";
        } else {
            switch (State.conn) {
                case Gateway.ONLINE: s = "Online"; break;
                case Gateway.CONNECTING: s = "Menyambung…"; break;
                case Gateway.WAITING: s = "Mencoba lagi (" + State.info + ")"; break;
                case Gateway.NO_NET: s = "Menunggu jaringan"; break;
                case Gateway.FATAL: s = "Token ditolak: login ulang"; break;
                default: s = State.idle.isEmpty() ? "Siap" : State.idle;
            }
        }
        statusTv.setText(s);
        if (State.running && !State.app.isEmpty()) subTv.setText("Menampilkan: " + State.app);
        else subTv.setText(State.running && !State.idle.isEmpty() ? State.idle : "");

        rows.removeAllViews();
        boolean logged = Cfg.hasToken();
        String name = Cfg.tokenName();
        row("1. Akun Discord", logged ? "Terhubung" + (name.isEmpty() ? "" : " sebagai " + name) : "Belum login",
                logged ? "Ganti akun" : "Login", v -> startActivity(new Intent(this, LoginActivity.class)));
        if (logged) {
            row(null, null, "Keluar (hapus token)", v -> {
                Cfg.setToken("", "");
                Cfg.setEnabled(false);
                PresenceService.stop(this);
                refresh();
            });
        }

        if (Cfg.detect().equals("usage")) {
            boolean ok = Ui.usageAllowed(this);
            row("2. Deteksi aplikasi (Usage Stats)", ok ? "Izin akses penggunaan aktif" : "Izin belum diberikan",
                    ok ? null : "Beri izin",
                    v -> go(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        } else {
            boolean ok = Ui.a11yEnabled(this);
            row("2. Deteksi aplikasi (Aksesibilitas)", ok ? "Aktif" : "Belum aktif — nyalakan \"LitePresence\"",
                    ok ? null : "Buka pengaturan aksesibilitas",
                    v -> go(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            if (!ok) {
                row(null, "Android 13+: bila saklar abu-abu, buka Info aplikasi → menu ⋮ → \"Izinkan setelan terbatas\", lalu ulangi.",
                        "Buka info aplikasi", v -> go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName()))));
            }
        }

        boolean exempt = Ui.batteryExempt(this);
        row("3. Agar tahan 24 jam", exempt ? "Pengecualian baterai aktif" : "Disarankan: matikan pembatasan baterai",
                exempt ? null : "Atur baterai", v -> requestBatteryExemption());
        row(null, "Beberapa HP (Xiaomi, Oppo, Vivo, Samsung, dll.) punya pembatas tambahan seperti \"Autostart\".",
                "Panduan per-merek", v -> go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com"))));

        if (Build.VERSION.SDK_INT >= 33) {
            boolean ok = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            row("4. Notifikasi", ok ? "Diizinkan" : "Belum diizinkan (service tetap jalan, tapi status tidak terlihat)",
                    ok ? null : "Izinkan",
                    v -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1));
        }
    }

    /** Membuka layar sistem; tidak crash bila perangkat tidak punya layar tersebut (beberapa ROM menghapusnya). */
    private void go(Intent i) {
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            Ui.toast(this, "Layar itu tidak tersedia di perangkat ini.");
        }
    }

    private void requestBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            go(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    /** Satu baris daftar persiapan: judul (opsional), keterangan (opsional), tombol (opsional). */
    private void row(String title, String status, String btn, View.OnClickListener click) {
        LinearLayout r = Ui.col(this);
        r.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        if (title != null) r.addView(Ui.text(this, title, 16, true));
        if (status != null) r.addView(Ui.text(this, status, 13, false));
        if (btn != null) r.addView(Ui.button(this, btn, click));
        rows.addView(r);
    }

    private void showLog() {
        final String log = Logx.dump();
        new AlertDialog.Builder(this)
                .setTitle("Log")
                .setMessage(log)
                .setPositiveButton("Salin", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("LitePresence log", log));
                })
                .setNeutralButton("Hapus", (d, w) -> Logx.clear())
                .setNegativeButton("Tutup", null)
                .show();
    }
}
