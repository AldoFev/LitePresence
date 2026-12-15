package dev.litepresence;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.EditTextPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceGroup;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;

/**
 * Layar pengaturan memakai PreferenceFragment bawaan framework (tanpa AndroidX): seluruh tampilan
 * dideklarasikan di res/xml/settings.xml, jadi hampir tanpa kode dan sangat ringan.
 */
@SuppressWarnings("deprecation")
public class SettingsActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Pengaturan");
        if (b == null) {
            getFragmentManager().beginTransaction().replace(android.R.id.content, new Frag()).commit();
        }
    }

    public static class Frag extends PreferenceFragment implements SharedPreferences.OnSharedPreferenceChangeListener {
        @Override
        public void onCreate(Bundle b) {
            super.onCreate(b);
            getPreferenceManager().setSharedPreferencesName(Cfg.FILE);
            addPreferencesFromResource(R.xml.settings);
            click("export", this::doExport);
            click("import", this::doImport);
            click("reset", this::doReset);
        }

        @Override
        public void onResume() {
            super.onResume();
            summaries(getPreferenceScreen());
            Cfg.sp().registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onPause() {
            super.onPause();
            Cfg.sp().unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
            Preference p = findPreference(key);
            if (p != null) summary(p);
            Engine e = PresenceService.engine;
            if (e != null) e.configChanged();
        }

        private void click(String key, final Runnable r) {
            Preference p = findPreference(key);
            if (p == null) return;
            p.setOnPreferenceClickListener(x -> {
                r.run();
                return true;
            });
        }

        private void summaries(PreferenceGroup g) {
            for (int i = 0; i < g.getPreferenceCount(); i++) {
                Preference p = g.getPreference(i);
                if (p instanceof PreferenceGroup) summaries((PreferenceGroup) p);
                else summary(p);
            }
        }

        private void summary(Preference p) {
            if (p instanceof EditTextPreference) {
                String t = ((EditTextPreference) p).getText();
                p.setSummary(t == null || t.isEmpty() ? "(kosong)" : t);
            } else if (p instanceof ListPreference) {
                CharSequence e = ((ListPreference) p).getEntry();
                if (e != null) p.setSummary(e);
            }
        }

        // ------------------------------------------------------------------ ekspor / impor / reset

        private void doExport() {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, ?> e : Cfg.sp().getAll().entrySet()) {
                String k = e.getKey();
                if (k.equals(Cfg.TOKEN) || k.equals(Cfg.TOKNAME)) continue; // token tidak pernah diekspor
                try {
                    o.put(k, e.getValue());
                } catch (JSONException ignore) {
                    // lewati nilai yang tidak bisa diserialisasi
                }
            }
            ClipboardManager cm = (ClipboardManager) getActivity().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("LitePresence", o.toString()));
            Ui.toast(getActivity(), "Pengaturan disalin ke clipboard (tanpa token).");
        }

        private void doImport() {
            ClipboardManager cm = (ClipboardManager) getActivity().getSystemService(Context.CLIPBOARD_SERVICE);
            CharSequence txt = null;
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                txt = cm.getPrimaryClip().getItemAt(0).getText();
            }
            if (txt == null) {
                Ui.toast(getActivity(), "Clipboard kosong.");
                return;
            }
            try {
                JSONObject o = new JSONObject(txt.toString());
                SharedPreferences.Editor ed = Cfg.sp().edit();
                int n = 0;
                for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    Object v = o.get(k);
                    if (k.equals(Cfg.RULES) && v instanceof String) { // aturan per aplikasi
                        if (Rules.replaceAll((String) v) >= 0) n++;
                        continue;
                    }
                    // Daftar putih: hanya kunci yang ada di layar pengaturan (token, status aktif, dll. tidak ikut).
                    Preference p = findPreference(k);
                    if (p == null) continue;
                    if (p instanceof android.preference.SwitchPreference && v instanceof Boolean) {
                        ed.putBoolean(k, (Boolean) v);
                        n++;
                    } else if (p instanceof ListPreference && v instanceof String) {
                        if (((ListPreference) p).findIndexOfValue((String) v) < 0) continue; // nilai di luar pilihan
                        ed.putString(k, (String) v);
                        n++;
                    } else if (p instanceof EditTextPreference && v instanceof String && ((String) v).length() <= 600) {
                        ed.putString(k, (String) v);
                        n++;
                    }
                }
                ed.apply();
                Ui.toast(getActivity(), n + " pengaturan diterapkan.");
                getActivity().recreate();
            } catch (JSONException e) {
                Ui.toast(getActivity(), "Isi clipboard bukan pengaturan LitePresence.");
            }
        }

        private void doReset() {
            String tok = Cfg.raw(Cfg.TOKEN, "");
            String name = Cfg.raw(Cfg.TOKNAME, "");
            boolean on = Cfg.enabled();
            Cfg.sp().edit().clear().apply();
            android.preference.PreferenceManager.setDefaultValues(getActivity(), Cfg.FILE, Context.MODE_PRIVATE, R.xml.settings, true);
            Cfg.sp().edit().putString(Cfg.TOKEN, tok).putString(Cfg.TOKNAME, name).putBoolean(Cfg.ENABLED, on).apply();
            Ui.toast(getActivity(), "Pengaturan dikembalikan ke bawaan (login tetap).");
            getActivity().recreate();
        }
    }
}
