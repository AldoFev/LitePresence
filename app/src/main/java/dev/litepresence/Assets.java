package dev.litepresence;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Menyelesaikan gambar untuk presence (URL -> "mp:external/..." lewat media proxy Discord, dan ikon Play Store).
 * Hasil di-cache di disk. Pekerjaan jaringan berjalan di thread yang otomatis hilang saat menganggur,
 * jadi tidak ada thread atau memori yang tertahan.
 */
final class Assets {
    private interface Job {
        String run() throws IOException;
    }

    private final SharedPreferences cache;
    private final Runnable onReady;
    private final ThreadPoolExecutor io = new ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
    private final HashSet<String> busy = new HashSet<>();
    private final HashMap<String, Long> failed = new HashMap<>();

    /** onReady dipanggil dari thread latar belakang setiap kali satu pekerjaan selesai (berhasil atau gagal). */
    Assets(Context c, Runnable onReady) {
        this.cache = c.getApplicationContext().getSharedPreferences("assets", Context.MODE_PRIVATE);
        this.onReady = onReady;
    }

    /**
     * Mengembalikan nilai gambar siap kirim, atau null bila belum tersedia (pemrosesan dimulai di latar belakang
     * dan onReady dipanggil setelah selesai).
     */
    String resolve(final String img, final String token, final String appId) {
        if (img == null || img.isEmpty()) return null;
        if (!img.startsWith("http")) return img; // kunci aset Discord, atau "mp:..." yang sudah jadi
        if (!appId.matches("\\d{5,25}") || img.length() > 256 || token.isEmpty()) return null;
        String key = "mp:" + img;
        String v = cache.getString(key, null);
        if (v != null) return v;
        launch(key, new Job() {
            @Override
            public String run() throws IOException {
                return Net.externalAsset(token, appId, img);
            }
        });
        return null;
    }

    /** URL ikon Play Store untuk paket ini, atau null (belum ada / tidak ada). */
    String playIcon(final String pkg) {
        String key = "pi:" + pkg;
        String v = cache.getString(key, null);
        if (v != null) return v.equals("-") ? null : v;
        launch(key, new Job() {
            @Override
            public String run() throws IOException {
                return Net.playIcon(pkg);
            }
        });
        return null;
    }

    void shutdown() {
        io.shutdownNow();
    }

    private synchronized void launch(final String key, final Job job) {
        Long t = failed.get(key);
        if (t != null && System.currentTimeMillis() - t < 600000L) return; // jangan menghujani server setelah gagal
        if (!busy.add(key)) return;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String v = job.run();
                    put(key, v == null ? "-" : v);
                } catch (IOException e) {
                    Logx.i("gambar gagal diproses: " + e.getMessage());
                    synchronized (Assets.this) {
                        failed.put(key, System.currentTimeMillis());
                    }
                } finally {
                    synchronized (Assets.this) {
                        busy.remove(key);
                    }
                    onReady.run();
                }
            }
        });
    }

    private void put(String k, String v) {
        if (cache.getAll().size() > 400) cache.edit().clear().apply();
        cache.edit().putString(k, v).apply();
    }
}
