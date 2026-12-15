package dev.litepresence;

import android.os.Handler;
import android.os.Looper;

import dev.litepresence.core.Gateway;

/** Status runtime yang dibaca UI. Ditulis dari thread kontrol, dibaca dari thread utama. */
final class State {
    static volatile int conn = Gateway.OFF;
    static volatile String info = "";
    /** Alasan tidak terhubung (Dijeda, Layar mati, ...). */
    static volatile String idle = "";
    /** Label aplikasi yang sedang ditampilkan sebagai presence ("" bila tidak ada). */
    static volatile String app = "";
    static volatile boolean running;

    private static volatile Runnable listener;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private State() {
    }

    static void listen(Runnable r) {
        listener = r;
    }

    static void changed() {
        Runnable r = listener;
        if (r != null) MAIN.post(r);
    }
}
