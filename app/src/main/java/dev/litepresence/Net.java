package dev.litepresence;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.litepresence.core.MiniJson;

/**
 * HTTP minimal (HttpURLConnection). Token Discord HANYA dikirim ke https://discord.com/api (alamat tetap,
 * redirect dimatikan), tidak pernah ke host lain.
 */
final class Net {
    static final class HttpError extends IOException {
        final int code;

        HttpError(int code, String msg) {
            super("HTTP " + code + (msg.isEmpty() ? "" : ": " + msg));
            this.code = code;
        }
    }

    private static final String API = "https://discord.com/api/v9";
    private static final String UA = "LitePresence/1.0 (Android)";
    private static final String BROWSER_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private static final Pattern[] ICON_PATTERNS = {
            Pattern.compile("property=\"og:image\"[^>]*?content=\"([^\"]+)\""),
            Pattern.compile("content=\"([^\"]+)\"[^>]*?property=\"og:image\""),
            Pattern.compile("itemprop=\"image\"[^>]*?src=\"([^\"]+)\""),
            Pattern.compile("src=\"([^\"]+)\"[^>]*?itemprop=\"image\""),
            Pattern.compile("(https://play-lh\\.googleusercontent\\.com/[\\w\\-]+)")
    };

    private Net() {
    }

    private static HttpURLConnection open(String url, String method) throws IOException {
        URL u = new URL(url);
        if (!"https".equals(u.getProtocol())) throw new IOException("hanya https yang diizinkan");
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", UA);
        return c;
    }

    private static String read(InputStream in, int max) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while (bo.size() < max && (n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    /** Panggilan ke API Discord dengan token pengguna. Alamat dasar tetap, jadi token tidak bisa bocor ke host lain. */
    private static String discord(String method, String path, String token, String body) throws IOException {
        HttpURLConnection c = open(API + path, method);
        try {
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Authorization", token);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream o = c.getOutputStream();
                try {
                    o.write(b);
                } finally {
                    o.close();
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : read(in, 65536);
            if (code < 200 || code >= 300) {
                throw new HttpError(code, text.length() > 120 ? text.substring(0, 120) : text);
            }
            return text;
        } finally {
            c.disconnect();
        }
    }

    /** Memeriksa token dan mengembalikan nama tampilan akun. Melempar HttpError(401) bila token ditolak. */
    static String whoAmI(String token) throws IOException {
        String r = discord("GET", "/users/@me", token, null);
        try {
            JSONObject o = new JSONObject(r);
            String g = o.optString("global_name", "");
            if (g.isEmpty() || g.equals("null")) g = o.optString("username", "");
            return g.isEmpty() || g.equals("null") ? "?" : g;
        } catch (JSONException e) {
            throw new IOException("respons tidak dikenali");
        }
    }

    /** Mendaftarkan URL gambar ke media proxy Discord; hasilnya dipakai sebagai "mp:external/...". */
    static String externalAsset(String token, String appId, String url) throws IOException {
        if (!appId.matches("\\d{5,25}")) throw new IOException("Application ID tidak valid");
        String r = discord("POST", "/applications/" + appId + "/external-assets", token,
                "{\"urls\":[" + MiniJson.quote(url) + "]}");
        try {
            String p = new JSONArray(r).getJSONObject(0).optString("external_asset_path", "");
            if (p.isEmpty() || p.equals("null")) throw new IOException("respons tanpa external_asset_path");
            return "mp:" + p;
        } catch (JSONException e) {
            throw new IOException("respons tidak dikenali");
        }
    }

    /**
     * Mencari URL ikon aplikasi di halaman Google Play (eksperimental). Mengembalikan null bila aplikasi
     * tidak ada di Play atau ikon tidak ditemukan; melempar IOException untuk gangguan jaringan.
     */
    static String playIcon(String pkg) throws IOException {
        if (!pkg.matches("[A-Za-z0-9_.]{1,200}")) return null;
        HttpURLConnection c = open("https://play.google.com/store/apps/details?id=" + pkg + "&hl=en&gl=US", "GET");
        try {
            c.setRequestProperty("User-Agent", BROWSER_UA);
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            int code = c.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new HttpError(code, "");
            String html = read(c.getInputStream(), 300 * 1024);
            for (Pattern p : ICON_PATTERNS) {
                Matcher m = p.matcher(html);
                if (m.find()) {
                    String u = normalizeIcon(m.group(1));
                    if (u != null) return u;
                }
            }
            return null;
        } finally {
            c.disconnect();
        }
    }

    private static String normalizeIcon(String u) {
        u = u.replace("&amp;", "&");
        if (u.startsWith("https://play-lh.googleusercontent.com/")) {
            int i = u.indexOf('=');
            if (i > 0) u = u.substring(0, i);
            return u + "=s256";
        }
        return u.startsWith("https://") ? u : null;
    }
}
