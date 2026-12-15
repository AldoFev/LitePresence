package dev.litepresence;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashMap;

/**
 * Detektor aplikasi berbasis kejadian: sistem memanggil kita HANYA saat jendela berganti (nol polling,
 * nol CPU saat diam). Layanan ini tidak membaca isi layar (canRetrieveWindowContent=false); ia hanya
 * mengambil nama paket aplikasi yang tampil di depan.
 */
public class A11yService extends AccessibilityService {
    private final HashMap<String, Boolean> activityCache = new HashMap<>();

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        // Sekaligus menjadi pemulai otomatis setelah boot / setelah proses dimatikan sistem.
        if (Cfg.enabled() && PresenceService.engine == null) PresenceService.start(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        Engine en = PresenceService.engine;
        if (en == null || !Cfg.detect().equals("a11y")) return;
        CharSequence p = e.getPackageName();
        CharSequence c = e.getClassName();
        if (p == null || c == null) return;
        String pkg = p.toString();
        // Hanya jendela milik Activity sungguhan; dialog, popup, overlay, dan keyboard tidak dihitung.
        if (!isActivity(pkg, c.toString())) return;
        en.onForegroundRaw(pkg);
    }

    @Override
    public void onInterrupt() {
        // tidak ada yang perlu dihentikan
    }

    private boolean isActivity(String pkg, String cls) {
        String k = pkg + "/" + cls;
        Boolean b = activityCache.get(k);
        if (b == null) {
            try {
                getPackageManager().getActivityInfo(new ComponentName(pkg, cls), 0);
                b = Boolean.TRUE;
            } catch (PackageManager.NameNotFoundException ex) {
                b = Boolean.FALSE;
            }
            if (activityCache.size() > 500) activityCache.clear();
            activityCache.put(k, b);
        }
        return b;
    }
}
