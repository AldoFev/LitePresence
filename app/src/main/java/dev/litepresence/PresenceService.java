package dev.litepresence;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.HandlerThread;
import android.os.IBinder;

/**
 * Foreground service yang menjaga koneksi presence tetap hidup. Hanya satu thread (lp-ctl) yang dipakai,
 * ditambah thread pembaca soket selama ada koneksi.
 */
public class PresenceService extends Service {
    private static final String CHANNEL = "presence";
    private static final int NID = 1;
    static final String ACT_PAUSE = "dev.litepresence.action.PAUSE";
    static final String ACT_STOP = "dev.litepresence.action.STOP";

    /** Engine yang sedang berjalan (null bila service mati). Dipakai A11yService dan UI. */
    static volatile Engine engine;

    private HandlerThread thread;
    private Engine eng;
    private volatile String text = "Memulai…";

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Engine e = eng;
            if (e == null || i == null) return;
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(a)) e.onScreen(true);
            else if (Intent.ACTION_SCREEN_OFF.equals(a)) e.onScreen(false);
        }
    };

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, PresenceService.class));
        } catch (RuntimeException e) { // mis. ForegroundServiceStartNotAllowedException di Android 12+
            Logx.i("service tidak bisa dimulai dari latar belakang: " + e.getClass().getSimpleName());
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, PresenceService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Status presence", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        goForeground(buildNotification());
        if (!Cfg.enabled()) {
            stopSelf();
            return;
        }
        thread = new HandlerThread("lp-ctl");
        thread.start();
        eng = new Engine(this, thread.getLooper());
        engine = eng;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(rx, f);
        State.running = true;
        eng.start();
        State.changed();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        goForeground(buildNotification());
        if (eng == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String a = i == null ? null : i.getAction();
        if (ACT_STOP.equals(a)) {
            Cfg.setEnabled(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACT_PAUSE.equals(a)) eng.togglePause();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        State.running = false;
        engine = null;
        Engine e = eng;
        eng = null;
        if (e != null) {
            try {
                unregisterReceiver(rx);
            } catch (RuntimeException ignore) {
                // belum terdaftar
            }
            final HandlerThread t = thread;
            e.stop(new Runnable() {
                @Override
                public void run() {
                    t.quitSafely();
                }
            });
        }
        State.app = "";
        State.idle = "";
        State.changed();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------ notifikasi

    /** Dipanggil Engine (thread kontrol) saat status berubah. */
    void updateNotification(String t) {
        text = t;
        getSystemService(NotificationManager.class).notify(NID, buildNotification());
    }

    /** Memperbarui tombol (mis. label Jeda/Lanjut). */
    void refreshActions() {
        getSystemService(NotificationManager.class).notify(NID, buildNotification());
    }

    private void goForeground(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NID, n);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Engine e = eng;
        boolean p = e != null && e.isPaused();
        Notification.Action pause = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat), p ? "Lanjut" : "Jeda", svc(ACT_PAUSE, 1)).build();
        Notification.Action stop = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat), "Berhenti", svc(ACT_STOP, 2)).build();
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("LitePresence")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(pause)
                .addAction(stop)
                .build();
    }

    private PendingIntent svc(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PresenceService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
