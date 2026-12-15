package dev.litepresence;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/** Log ringan di memori (150 baris terakhir) yang bisa dilihat dari aplikasi. Token otomatis disamarkan. */
final class Logx {
    private static final int MAX = 150;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private static final Pattern TOKEN = Pattern.compile("[\\w-]{18,}\\.[\\w-]{5,}\\.[\\w-]{20,}|mfa\\.[\\w-]{20,}");

    private Logx() {
    }

    static synchronized void i(String msg) {
        String s = TOKEN.matcher(String.valueOf(msg)).replaceAll("***");
        Log.i("LitePresence", s);
        LINES.addLast(FMT.format(new Date()) + "  " + s);
        while (LINES.size() > MAX) LINES.removeFirst();
    }

    static synchronized String dump() {
        if (LINES.isEmpty()) return "(kosong)";
        StringBuilder sb = new StringBuilder();
        for (String s : LINES) sb.append(s).append('\n');
        return sb.toString();
    }

    static synchronized void clear() {
        LINES.clear();
    }
}
