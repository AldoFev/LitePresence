package dev.litepresence;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Daftar aplikasi terpasang untuk mengatur aturan per-aplikasi (sembunyikan / paksa tampil / teks & gambar khusus). */
public class AppsActivity extends Activity {
    private static final class Item {
        final String label, pkg;

        Item(String label, String pkg) {
            this.label = label;
            this.pkg = pkg;
        }
    }

    private final ArrayList<Item> all = new ArrayList<>();
    private final ArrayList<Item> shown = new ArrayList<>();
    private ArrayAdapter<Item> adapter;
    private EditText search;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Aturan per-aplikasi");
        int pad = Ui.dp(this, 12);
        LinearLayout root = Ui.col(this);
        root.setPadding(pad, pad, pad, 0);

        TextView hint = Ui.text(this,
                "Ketuk aplikasi untuk menyembunyikannya, memaksa tampil (berguna di mode daftar), atau memberi teks dan gambar khusus.", 12, false);
        search = new EditText(this);
        search.setHint("Cari aplikasi…");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {
                // tidak dipakai
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int c, int d) {
                filter();
            }

            @Override
            public void afterTextChanged(Editable s) {
                // tidak dipakai
            }
        });

        ListView list = new ListView(this);
        adapter = new ArrayAdapter<Item>(this, android.R.layout.simple_list_item_2, android.R.id.text1, shown) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                View v = super.getView(pos, cv, parent);
                Item it = getItem(pos);
                ((TextView) v.findViewById(android.R.id.text1)).setText(it.label + badge(it.pkg));
                ((TextView) v.findViewById(android.R.id.text2)).setText(it.pkg);
                return v;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> edit(shown.get(pos)));

        root.addView(hint);
        root.addView(search);
        root.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        new Thread(this::loadApps, "lp-apps").start();
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent li = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        @SuppressWarnings("deprecation")
        List<ResolveInfo> l = pm.queryIntentActivities(li, 0);
        HashSet<String> seen = new HashSet<>();
        final ArrayList<Item> out = new ArrayList<>();
        for (ResolveInfo ri : l) {
            String p = ri.activityInfo.packageName;
            if (p.equals(getPackageName()) || !seen.add(p)) continue;
            out.add(new Item(String.valueOf(ri.loadLabel(pm)), p));
        }
        Collections.sort(out, (a, c) -> a.label.compareToIgnoreCase(c.label));
        runOnUiThread(() -> {
            all.clear();
            all.addAll(out);
            filter();
        });
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Item it : all) {
            if (q.isEmpty() || it.label.toLowerCase(Locale.ROOT).contains(q) || it.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                shown.add(it);
            }
        }
        adapter.notifyDataSetChanged();
    }

    private static String badge(String pkg) {
        Rules.Rule r = Rules.get(pkg);
        if (r == null) return "";
        if (r.mode == Rules.HIDE) return "   [disembunyikan]";
        if (r.mode == Rules.SHOW) return "   [tampil]";
        return "   [kustom]";
    }

    private EditText field(LinearLayout box, String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        box.addView(e);
        return e;
    }

    private void edit(final Item it) {
        Rules.Rule cur = Rules.get(it.pkg);
        final Rules.Rule r = cur != null ? cur : new Rules.Rule();
        int pad = Ui.dp(this, 16);
        LinearLayout box = Ui.col(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(Ui.text(this, "Variabel: {app} {pkg} {battery} {charging} {net} {model} {time}\nKolom kosong = ikut pengaturan global.", 12, false));

        final RadioGroup g = new RadioGroup(this);
        String[] labels = {"Ikuti pengaturan global", "Sembunyikan (jangan tampilkan)", "Tampilkan"};
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(100 + i);
            rb.setText(labels[i]);
            g.addView(rb);
        }
        g.check(100 + r.mode);
        box.addView(g);
        final EditText name = field(box, "Nama aktivitas", r.name);
        final EditText details = field(box, "Details (baris 1)", r.details);
        final EditText state = field(box, "State (baris 2)", r.state);
        final EditText image = field(box, "URL gambar besar / kunci aset", r.image);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(it.label)
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    int checked = g.getCheckedRadioButtonId() - 100;
                    r.mode = checked >= Rules.DEFAULT && checked <= Rules.SHOW ? checked : Rules.DEFAULT;
                    r.name = name.getText().toString().trim();
                    r.details = details.getText().toString().trim();
                    r.state = state.getText().toString().trim();
                    r.image = image.getText().toString().trim();
                    Rules.put(it.pkg, r);
                    applied();
                })
                .setNeutralButton("Reset", (d, w) -> {
                    Rules.put(it.pkg, null);
                    applied();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void applied() {
        adapter.notifyDataSetChanged();
        Engine e = PresenceService.engine;
        if (e != null) e.configChanged();
    }
}
