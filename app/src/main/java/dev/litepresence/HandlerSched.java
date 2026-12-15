package dev.litepresence;

import android.os.Handler;
import android.os.SystemClock;

import dev.litepresence.core.Sched;

/** Penjadwal inti berbasis Handler (satu HandlerThread untuk seluruh logika presence). */
final class HandlerSched implements Sched {
    private final Handler h;

    HandlerSched(Handler h) {
        this.h = h;
    }

    @Override
    public void post(Runnable r) {
        h.post(r);
    }

    @Override
    public void postDelayed(Runnable r, long delayMs) {
        h.postDelayed(r, delayMs);
    }

    @Override
    public void cancel(Runnable r) {
        h.removeCallbacks(r);
    }

    @Override
    public long now() {
        return SystemClock.elapsedRealtime();
    }
}
