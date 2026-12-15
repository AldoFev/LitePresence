package dev.litepresence;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Handler;

/**
 * Detektor cadangan tanpa aksesibilitas: membaca riwayat aplikasi lewat UsageStatsManager.
 * Hanya berjalan saat layar menyala, dan hanya melihat peristiwa baru sejak polling terakhir.
 */
final class UsagePoller implements Runnable {
    private static final int EVENT_RESUMED = 1; // UsageEvents.Event.ACTIVITY_RESUMED / MOVE_TO_FOREGROUND

    private final Handler h;
    private final Engine eng;
    private final UsageStatsManager usm;
    private long interval = 3000;
    private boolean running, active;
    private long lastTs;
    private String lastPkg;

    UsagePoller(Context c, Handler h, Engine eng) {
        this.h = h;
        this.eng = eng;
        this.usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
    }

    void start(long intervalMs, boolean screenOn) {
        interval = Math.max(1000, intervalMs);
        running = true;
        setActive(screenOn);
    }

    void stop() {
        running = false;
        setActive(false);
    }

    /** Dipanggil saat layar menyala/mati. */
    void setActive(boolean on) {
        boolean want = on && running;
        if (want == active) return;
        active = want;
        h.removeCallbacks(this);
        if (active) {
            lastTs = 0; // polling pertama menengok 6 jam ke belakang untuk menemukan aplikasi saat ini
            h.post(this);
        }
    }

    @Override
    public void run() {
        if (!active) return;
        try {
            poll();
        } catch (RuntimeException e) {
            Logx.i("usage stats gagal: " + e);
        }
        h.postDelayed(this, interval);
    }

    private void poll() {
        if (usm == null) return;
        long now = System.currentTimeMillis();
        long begin = lastTs == 0 ? now - 6L * 3600000L : Math.max(lastTs + 1, now - 30000L);
        UsageEvents ev = usm.queryEvents(begin, now);
        if (ev == null) return;
        UsageEvents.Event e = new UsageEvents.Event();
        String cur = null;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == EVENT_RESUMED) cur = e.getPackageName();
            if (e.getTimeStamp() > lastTs) lastTs = e.getTimeStamp();
        }
        if (lastTs == 0) lastTs = now;
        if (cur != null && !cur.equals(lastPkg)) {
            lastPkg = cur;
            eng.onForegroundRaw(cur);
        }
    }
}
