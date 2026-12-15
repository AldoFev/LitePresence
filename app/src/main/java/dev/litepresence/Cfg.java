package dev.litepresence;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.regex.Pattern;

/**
 * Akses pengaturan. Kunci dan nilai bawaan di sini HARUS sama dengan res/xml/settings.xml
 * (ada skrip pemeriksa di README bagian "Pengembangan").
 */
final class Cfg {
    static final String FILE = "cfg";

    static final String ENABLED = "enabled", BOOT = "boot", STATUS = "status", AFK = "afk", PLATFORM = "platform",
            APPID = "appid", DETECT = "detect", POLL = "poll", DEBOUNCE = "debounce", HOME = "home", IGNORE = "ignore",
            APPMODE = "appmode", PTYPE = "ptype", PNAME = "pname", PDETAILS = "pdetails", PSTATE = "pstate",
            TIMER = "timer", IMGMODE = "imgmode", BIGURL = "bigurl", BIGTEXT = "bigtext", SMALLURL = "smallurl",
            SMALLTEXT = "smalltext", B1L = "b1l", B1U = "b1u", B2L = "b2l", B2U = "b2u", STREAMURL = "streamurl",
            SCREENOFF = "screenoff", OFFDELAY = "offdelay", WAKELOCK = "wakelock", WIFIONLY = "wifionly",
            MINBAT = "minbat", REFRESH = "refresh", RULES = "rules", TOKEN = "tok", TOKNAME = "tokname";

    private static final Pattern TOKEN_RE = Pattern.compile("^(mfa\\.[\\w-]{20,}|[\\w-]{18,}\\.[\\w-]{5,}\\.[\\w-]{20,})$");

    private static SharedPreferences sp;

    private Cfg() {
    }

    static synchronized void init(Context c) {
        if (sp == null) sp = c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static SharedPreferences sp() {
        return sp;
    }

    // ------------------------------------------------------------------ primitif

    private static String s(String k, String d) {
        String v = sp.getString(k, d);
        return v == null ? d : v;
    }

    private static boolean b(String k, boolean d) {
        return sp.getBoolean(k, d);
    }

    private static int n(String k, int d) {
        try {
            return Integer.parseInt(s(k, String.valueOf(d)).trim());
        } catch (NumberFormatException e) {
            return d;
        }
    }

    static String raw(String k, String d) {
        return s(k, d);
    }

    static void putRaw(String k, String v) {
        sp.edit().putString(k, v).apply();
    }

    // ------------------------------------------------------------------ umum

    static boolean enabled() { return b(ENABLED, false); }

    static void setEnabled(boolean v) { sp.edit().putBoolean(ENABLED, v).apply(); }

    static boolean boot() { return b(BOOT, true); }

    // ------------------------------------------------------------------ akun & koneksi

    static String status() { return s(STATUS, "online"); }

    static boolean afk() { return b(AFK, true); }

    static String platform() { return s(PLATFORM, "desktop"); }

    static String appId() { return s(APPID, "").trim(); }

    // ------------------------------------------------------------------ deteksi

    static String detect() { return s(DETECT, "a11y"); }

    static int poll() { return n(POLL, 3); }

    static int debounce() { return n(DEBOUNCE, 2); }

    static String home() { return s(HOME, "clear"); }

    static String ignore() { return s(IGNORE, ""); }

    static String appMode() { return s(APPMODE, "all"); }

    // ------------------------------------------------------------------ tampilan presence

    static int ptype() { return n(PTYPE, 0); }

    static String pname() { return s(PNAME, "{app}"); }

    static String pdetails() { return s(PDETAILS, "Menggunakan {app}"); }

    static String pstate() { return s(PSTATE, ""); }

    static String timer() { return s(TIMER, "app"); }

    static String imgMode() { return s(IMGMODE, "fixed"); }

    static String bigUrl() { return s(BIGURL, "").trim(); }

    static String bigText() { return s(BIGTEXT, "{app}"); }

    static String smallUrl() { return s(SMALLURL, "").trim(); }

    static String smallText() { return s(SMALLTEXT, ""); }

    static String b1l() { return s(B1L, ""); }

    static String b1u() { return s(B1U, "").trim(); }

    static String b2l() { return s(B2L, ""); }

    static String b2u() { return s(B2U, "").trim(); }

    static String streamUrl() { return s(STREAMURL, "").trim(); }

    // ------------------------------------------------------------------ hemat daya & 24 jam

    static String screenOff() { return s(SCREENOFF, "disconnect"); }

    static int offDelay() { return n(OFFDELAY, 60); }

    static boolean wakeLock() { return b(WAKELOCK, false); }

    static boolean wifiOnly() { return b(WIFIONLY, false); }

    static int minBat() { return n(MINBAT, 0); }

    static int refresh() { return n(REFRESH, 0); }

    // ------------------------------------------------------------------ token (dienkripsi dengan Android Keystore)

    static boolean looksLikeToken(String t) {
        return t != null && TOKEN_RE.matcher(t).matches();
    }

    static boolean hasToken() {
        return !s(TOKEN, "").isEmpty();
    }

    static String tokenName() {
        return s(TOKNAME, "");
    }

    static String token() {
        String v = s(TOKEN, "");
        if (v.isEmpty()) return "";
        if (v.startsWith("p:")) return v.substring(2);
        try {
            return Vault.decrypt(v);
        } catch (Exception e) {
            Logx.i("token tidak bisa dibuka (" + e.getClass().getSimpleName() + "), silakan login ulang");
            return "";
        }
    }

    static void setToken(String token, String name) {
        String stored = "";
        if (!token.isEmpty()) {
            try {
                stored = Vault.encrypt(token);
            } catch (Exception e) {
                Logx.i("Keystore gagal (" + e.getClass().getSimpleName() + "), token disimpan di penyimpanan privat aplikasi");
                stored = "p:" + token;
            }
        }
        sp.edit().putString(TOKEN, stored).putString(TOKNAME, name).apply();
    }
}
