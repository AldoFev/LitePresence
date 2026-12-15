# Kode sendiri tidak memakai refleksi/serialisasi, jadi aturan bawaan R8 cukup (satu pengecualian di bawah).
# Pertahankan nomor baris agar laporan crash tetap terbaca.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Fragment framework dibuat ulang lewat refleksi saat Activity dibuat ulang (rotasi, tema gelap, dll.).
-keep public class * extends android.app.Fragment {
    public <init>();
}
