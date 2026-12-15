#!/usr/bin/env python3
"""
Pemeriksa konsistensi statis (tanpa Android SDK). Menangkap kesalahan yang biasanya baru ketahuan saat build/jalan:

  1. semua XML di app/src/main well-formed
  2. kunci + nilai bawaan di res/xml/settings.xml  ==  Cfg.java (nama, tipe, default)
  3. setiap ListPreference: entries/entryValues ada, sama panjang, tanpa duplikat, default termasuk pilihan
  4. literal yang dibandingkan di kode Java (Cfg.xxx().equals("..")) ada di pilihan ListPreference
  5. semua referensi @tipe/nama di XML dan R.tipe.nama di Java menunjuk ke resource yang ada
  6. semua kelas yang disebut di AndroidManifest.xml ada filenya

Pemakaian: python3 tools/check_consistency.py      (exit 0 = bersih, 1 = ada masalah)
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main")
RES = os.path.join(MAIN, "res")
JAVA = os.path.join(MAIN, "java")
A = "{http://schemas.android.com/apk/res/android}"

problems = []


def bad(msg):
    problems.append(msg)


def rel(p):
    return os.path.relpath(p, ROOT)


def files(base, ext):
    for d, _, fs in os.walk(base):
        for f in sorted(fs):
            if f.endswith(ext):
                yield os.path.join(d, f)


# ------------------------------------------------------------------ 1. XML well-formed
trees = {}
for p in list(files(MAIN, ".xml")):
    try:
        trees[p] = ET.parse(p).getroot()
    except ET.ParseError as e:
        bad("XML rusak: %s: %s" % (rel(p), e))
print("1. XML: %d berkas diperiksa" % len(trees))

# ------------------------------------------------------------------ resource yang didefinisikan
defined = {}  # tipe -> set(nama)


def define(t, n):
    defined.setdefault(t, set()).add(n.replace(".", "_"))  # R.style.Theme_X == @style/Theme.X


for p, root in trees.items():
    parts = os.path.relpath(p, RES).split(os.sep) if p.startswith(RES) else []
    if not parts:
        continue
    folder, fname = parts[0], os.path.splitext(parts[-1])[0]
    base = folder.split("-")[0]
    if base == "values":
        for el in root:
            n = el.get("name")
            if n:
                t = {"string-array": "array", "integer-array": "array", "plurals": "plurals"}.get(el.tag, el.tag)
                define(t, n)
    else:
        define(base, fname)
        if base == "layout":
            for el in root.iter():
                i = el.get(A + "id")
                if i and i.startswith("@+id/"):
                    define("id", i[5:])

# ------------------------------------------------------------------ 3. settings.xml
settings_path = os.path.join(RES, "xml", "settings.xml")
arrays = {}
arr_path = os.path.join(RES, "values", "arrays.xml")
if arr_path in trees:
    for el in trees[arr_path]:
        if el.tag == "string-array":
            arrays[el.get("name")] = [(i.text or "") for i in el.findall("item")]

prefs = {}  # key -> dict
if settings_path in trees:
    for el in trees[settings_path].iter():
        k = el.get(A + "key")
        if k is None:
            continue
        if k in prefs:
            bad("settings.xml: kunci ganda '%s'" % k)
        info = {"tag": el.tag, "default": el.get(A + "defaultValue")}
        if el.tag == "ListPreference":
            ent, val = el.get(A + "entries", ""), el.get(A + "entryValues", "")
            mm = re.fullmatch(r"@array/(\w+)", ent), re.fullmatch(r"@array/(\w+)", val)
            if not (mm[0] and mm[1]):
                bad("settings.xml: '%s' entries/entryValues bukan @array/..." % k)
            else:
                e_, v_ = arrays.get(mm[0].group(1)), arrays.get(mm[1].group(1))
                if e_ is None or v_ is None:
                    bad("settings.xml: '%s' merujuk array yang tidak ada" % k)
                else:
                    if len(e_) != len(v_):
                        bad("'%s': jumlah entries (%d) != entryValues (%d)" % (k, len(e_), len(v_)))
                    if len(set(v_)) != len(v_):
                        bad("'%s': entryValues ada yang ganda" % k)
                    if info["default"] not in v_:
                        bad("'%s': default %r bukan salah satu nilai %r" % (k, info["default"], v_))
                    info["values"] = v_
        prefs[k] = info
print("3. settings.xml: %d kunci, %d array" % (len(prefs), len(arrays)))

# ------------------------------------------------------------------ 2. Cfg.java == settings.xml
cfg_src = open(os.path.join(JAVA, "dev", "litepresence", "Cfg.java"), encoding="utf-8").read()
consts = dict(re.findall(r'\b([A-Z0-9]+)\s*=\s*"([^"]+)"', cfg_src))
accessors = {}  # nama method -> (key, tipe, default)
for m in re.finditer(r'static\s+\w+\s+(\w+)\(\)\s*\{\s*return\s+(s|b|n)\((\w+),\s*("(?:[^"\\]|\\.)*"|true|false|-?\d+)\)', cfg_src):
    name, kind, const, dflt = m.groups()
    if const not in consts:
        bad("Cfg.%s memakai konstanta %s yang tidak didefinisikan" % (name, const))
        continue
    if dflt in ("true", "false"):
        d = dflt
    elif dflt.startswith('"'):
        d = dflt[1:-1]
    else:
        d = dflt
    accessors[name] = (consts[const], kind, d)

NOT_IN_SCREEN = {"enabled", "rules", "tok", "tokname"}  # diatur lewat sakelar utama / layar lain / penyimpanan khusus
ACTION_ONLY = {"export", "import", "reset"}
for name, (key, kind, d) in sorted(accessors.items()):
    if key in NOT_IN_SCREEN:
        continue
    p = prefs.get(key)
    if p is None:
        bad("Cfg.%s() (kunci '%s') tidak ada di settings.xml" % (name, key))
        continue
    if p["default"] != d:
        bad("default tidak sama untuk '%s': Cfg=%r, settings.xml=%r" % (key, d, p["default"]))
    if kind == "b" and p["tag"] != "SwitchPreference":
        bad("'%s' bertipe boolean di Cfg tetapi %s di settings.xml" % (key, p["tag"]))
    if kind != "b" and p["tag"] == "SwitchPreference":
        bad("'%s' bertipe teks/angka di Cfg tetapi SwitchPreference di settings.xml" % key)
    if kind == "n":
        vals = p.get("values")
        if vals is None and p["tag"] != "EditTextPreference":
            bad("'%s' angka tetapi bukan ListPreference/EditTextPreference" % key)
        if vals is not None and not all(re.fullmatch(r"-?\d+", v) for v in vals):
            bad("'%s' dibaca sebagai angka tetapi ada pilihan non-angka: %r" % (key, vals))
accessor_keys = {k for k, _, _ in accessors.values()}
for key in prefs:
    if key not in accessor_keys and key not in ACTION_ONLY:
        bad("settings.xml memuat '%s' yang tidak dibaca oleh Cfg.java" % key)
for a in sorted(ACTION_ONLY):
    if a not in prefs:
        bad("settings.xml tidak punya preferensi aksi '%s' (dipakai SettingsActivity)" % a)
print("2. Cfg.java: %d pembaca pengaturan dibandingkan dengan settings.xml" % len(accessors))

# ------------------------------------------------------------------ 4. literal di kode vs pilihan list
java_files = list(files(JAVA, ".java"))
java_src = {p: open(p, encoding="utf-8").read() for p in java_files}
key_by_method = {n: k for n, (k, _, _) in accessors.items()}
checked = 0
for p, src in java_src.items():
    for m in re.finditer(r'Cfg\.(\w+)\(\)\.equals\("([^"]*)"\)', src):
        meth, lit = m.groups()
        key = key_by_method.get(meth)
        vals = prefs.get(key, {}).get("values") if key else None
        if vals is not None:
            checked += 1
            if lit not in vals:
                bad("%s: Cfg.%s().equals(\"%s\") tetapi pilihan yang ada: %r" % (rel(p), meth, lit, vals))
print("4. literal pembanding di Java: %d diperiksa" % checked)

# ------------------------------------------------------------------ 5. referensi resource
ref_re = re.compile(r"@(?!android:)(?:\+)?(\w+)/([\w.]+)")
nref = 0
for p, root in trees.items():
    txt = open(p, encoding="utf-8").read()
    for m in ref_re.finditer(txt):
        t, n = m.groups()
        if t == "id":
            continue
        nref += 1
        if n.replace(".", "_") not in defined.get(t, set()):
            bad("%s: @%s/%s tidak ada" % (rel(p), t, n))
r_re = re.compile(r"(?<![\w.])R\.(\w+)\.(\w+)")
for p, src in java_src.items():
    code = re.sub(r"/\*.*?\*/|//[^\n]*", "", src, flags=re.S)
    for m in r_re.finditer(code):
        t, n = m.groups()
        if t == "id":
            continue
        nref += 1
        if n not in defined.get(t, set()):
            bad("%s: R.%s.%s tidak ada" % (rel(p), t, n))
print("5. referensi resource: %d diperiksa" % nref)

# ------------------------------------------------------------------ 6. kelas di manifest
man = trees.get(os.path.join(MAIN, "AndroidManifest.xml"))
n_cls = 0
if man is not None:
    pkg_dir = os.path.join(JAVA, "dev", "litepresence")
    for el in man.iter():
        nm = el.get(A + "name")
        if nm and el.tag in ("activity", "service", "receiver", "application"):
            n_cls += 1
            cls = nm[1:] if nm.startswith(".") else nm.replace("dev.litepresence.", "")
            if not os.path.exists(os.path.join(pkg_dir, cls + ".java")):
                bad("AndroidManifest.xml: kelas %s tidak ditemukan" % nm)
print("6. manifest: %d kelas diperiksa" % n_cls)

# ------------------------------------------------------------------ hasil
if problems:
    print("\nDITEMUKAN %d MASALAH:" % len(problems))
    for x in problems:
        print(" -", x)
    sys.exit(1)
print("\nBERSIH: tidak ada masalah konsistensi.")
