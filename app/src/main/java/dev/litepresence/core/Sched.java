package dev.litepresence.core;

/**
 * Penjadwal satu-thread. Seluruh logika Gateway dan Engine berjalan di satu thread ini,
 * jadi tidak butuh lock sama sekali (lebih ringan dan lebih sulit salah).
 * Di Android diimplementasikan dengan Handler, di test JVM dengan ScheduledExecutorService.
 */
public interface Sched {
    void post(Runnable r);

    void postDelayed(Runnable r, long delayMs);

    /** Membatalkan semua jadwal milik runnable ini. */
    void cancel(Runnable r);

    /** Waktu monotonik dalam milidetik. */
    long now();
}
