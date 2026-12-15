package dev.litepresence;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/** Aturan per-aplikasi, disimpan sebagai satu string JSON di pengaturan. */
final class Rules {
    static final int DEFAULT = 0, HIDE = 1, SHOW = 2;

    static final class Rule {
        int mode = DEFAULT;
        String name = "", details = "", state = "", image = "";

        boolean isEmpty() {
            return mode == DEFAULT && name.isEmpty() && details.isEmpty() && state.isEmpty() && image.isEmpty();
        }
    }

    private static JSONObject cache;
    private static String cacheSrc;

    private Rules() {
    }

    private static JSONObject load() {
        String raw = Cfg.raw(Cfg.RULES, "{}");
        if (cache == null || !raw.equals(cacheSrc)) {
            try {
                cache = new JSONObject(raw);
            } catch (JSONException e) {
                cache = new JSONObject();
            }
            cacheSrc = raw;
        }
        return cache;
    }

    /** Aturan untuk paket ini, atau null bila tidak ada. */
    static synchronized Rule get(String pkg) {
        JSONObject j = load().optJSONObject(pkg);
        if (j == null) return null;
        Rule r = new Rule();
        r.mode = j.optInt("m", DEFAULT);
        r.name = j.optString("n", "");
        r.details = j.optString("d", "");
        r.state = j.optString("s", "");
        r.image = j.optString("i", "");
        return r;
    }

    static synchronized void put(String pkg, Rule r) {
        JSONObject all = load();
        if (r == null || r.isEmpty()) {
            all.remove(pkg);
        } else {
            try {
                JSONObject j = new JSONObject();
                j.put("m", r.mode);
                j.put("n", r.name);
                j.put("d", r.details);
                j.put("s", r.state);
                j.put("i", r.image);
                all.put(pkg, j);
            } catch (JSONException e) {
                return;
            }
        }
        String out = all.toString();
        cacheSrc = out;
        Cfg.putRaw(Cfg.RULES, out);
    }

    private static String clip(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300);
    }

    /**
     * Mengganti seluruh aturan dari JSON hasil ekspor. Hanya bidang yang dikenal yang diterima
     * (nilai dipangkas, jumlah dibatasi). Mengembalikan jumlah aturan, atau -1 bila bukan JSON objek.
     */
    static synchronized int replaceAll(String json) {
        JSONObject src;
        try {
            src = new JSONObject(json);
        } catch (JSONException e) {
            return -1;
        }
        JSONObject out = new JSONObject();
        int n = 0;
        for (Iterator<String> it = src.keys(); it.hasNext() && n < 500; ) {
            String pkg = it.next();
            JSONObject j = src.optJSONObject(pkg);
            if (j == null || !pkg.matches("[A-Za-z0-9_.]{1,200}")) continue;
            int m = j.optInt("m", DEFAULT);
            if (m < DEFAULT || m > SHOW) m = DEFAULT;
            try {
                JSONObject c = new JSONObject();
                c.put("m", m);
                c.put("n", clip(j.optString("n", "")));
                c.put("d", clip(j.optString("d", "")));
                c.put("s", clip(j.optString("s", "")));
                c.put("i", clip(j.optString("i", "")));
                out.put(pkg, c);
                n++;
            } catch (JSONException e) {
                // lewati aturan yang tidak bisa diserialisasi
            }
        }
        String s = out.toString();
        cache = out;
        cacheSrc = s;
        Cfg.putRaw(Cfg.RULES, s);
        return n;
    }
}
