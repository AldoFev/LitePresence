package dev.litepresence;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Memulai service otomatis setelah perangkat menyala atau aplikasi diperbarui (bila diaktifkan pengguna). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (Cfg.enabled() && Cfg.boot()) PresenceService.start(c);
    }
}
