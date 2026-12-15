package dev.litepresence;

import android.app.Application;
import android.content.Context;
import android.preference.PreferenceManager;

@SuppressWarnings("deprecation")
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Cfg.init(this);
        // Menuliskan nilai bawaan dari settings.xml ke penyimpanan (sekali saja).
        PreferenceManager.setDefaultValues(this, Cfg.FILE, Context.MODE_PRIVATE, R.xml.settings, false);
    }
}
