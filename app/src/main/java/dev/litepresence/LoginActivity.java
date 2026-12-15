package dev.litepresence;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;

/**
 * Login ke Discord lewat WebView, lalu token diambil otomatis dari penyimpanan halaman (cara yang sama
 * dengan Kizzy). Tersedia juga tombol tempel token manual sebagai cadangan bila Discord mengubah halamannya.
 * Cookie dan data WebView dihapus setelah selesai.
 */
public class LoginActivity extends Activity {
    // Dua cara, dicoba berurutan; keduanya hanya membaca token milik akun yang baru saja login di halaman ini:
    // 1) localStorage.token lewat iframe sementara (window.localStorage disembunyikan oleh aplikasi web Discord);
    // 2) cadangan: modul webpack milik aplikasi web Discord (getToken).
    private static final String JS = "(function(){var t='';"
            + "try{var f=document.createElement('iframe');f.style.display='none';document.body.appendChild(f);"
            + "t=f.contentWindow.localStorage.getItem('token');f.parentNode.removeChild(f);}catch(e){t='';}"
            + "if(!t){try{var m=[];webpackChunkdiscord_app.push([[Symbol()],{},function(r){for(var c in r.c)m.push(r.c[c]);}]);"
            + "var x=m.find(function(q){return q&&q.exports&&q.exports.default&&q.exports.default.getToken!==void 0;});"
            + "if(x)t=x.exports.default.getToken();}catch(e){t='';}}"
            + "return t?String(t).replace(/^\"+|\"+$/g,''):'';})()";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean busy, done;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (done) return;
            if (!busy) web.evaluateJavascript(JS, LoginActivity.this::onJs);
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    @SuppressWarnings("SetJavaScriptEnabled")
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Login Discord");
        LinearLayout root = Ui.col(this);
        root.addView(Ui.button(this, "Tempel token secara manual", v -> manual()));
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUserAgentString(DESKTOP_UA);
        web.setWebViewClient(new WebViewClient());
        root.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        web.loadUrl("https://discord.com/login");
        ui.postDelayed(poll, 3000);
    }

    private void onJs(String v) {
        if (done || busy || v == null || v.equals("null")) return;
        try {
            String t = new JSONArray("[" + v + "]").optString(0, "");
            if (Cfg.looksLikeToken(t)) verify(t);
        } catch (JSONException ignore) {
            // nilai bukan string JSON: abaikan
        }
    }

    private void manual() {
        final EditText in = new EditText(this);
        in.setHint("Token Discord");
        in.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Tempel token")
                .setMessage("Token hanya disimpan terenkripsi di perangkat ini dan hanya dikirim ke discord.com.")
                .setView(in)
                .setPositiveButton("Masuk", (d, w) -> {
                    String t = in.getText().toString().trim().replaceAll("^\"+|\"+$", "");
                    if (Cfg.looksLikeToken(t)) verify(t);
                    else Ui.toast(this, "Format token tidak dikenali.");
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /** Memeriksa token ke Discord di thread latar belakang; bila sah, simpan dan tutup layar ini. */
    private void verify(final String token) {
        busy = true;
        new Thread(() -> {
            try {
                final String name = Net.whoAmI(token);
                runOnUiThread(() -> success(token, name));
            } catch (Net.HttpError e) {
                final String msg = e.code == 401 ? "Token ditolak oleh Discord." : "Discord menjawab: " + e.getMessage();
                runOnUiThread(() -> fail(msg));
            } catch (IOException e) {
                final String msg = "Gagal menghubungi Discord: " + e.getMessage();
                runOnUiThread(() -> fail(msg));
            }
        }, "lp-login").start();
    }

    private void success(String token, String name) {
        done = true;
        Cfg.setToken(token, name);
        Engine e = PresenceService.engine;
        if (e != null) e.loginChanged();
        Ui.toast(this, "Login berhasil sebagai " + name + ".");
        finish();
    }

    private void fail(String msg) {
        busy = false;
        Ui.toast(this, msg);
    }

    @Override
    protected void onDestroy() {
        done = true;
        ui.removeCallbacksAndMessages(null);
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();
        ViewGroup parent = (ViewGroup) web.getParent();
        if (parent != null) parent.removeView(web); // WebView harus dilepas dari tampilan sebelum destroy()
        web.destroy();
        super.onDestroy();
    }
}
