package dev.litepresence.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Pemindai JSON streaming khusus untuk pesan gateway Discord.
 *
 * Payload READY akun user bisa berukuran beberapa MB (semua server + channel).
 * Parser ini TIDAK pernah menampung seluruh pesan: ia hanya mengambil beberapa field
 * (op, s, t, heartbeat_interval, session_id, resume_gateway_url, user.username/id) dan
 * melompati sisanya dengan buffer tetap 4 KB. Pemakaian RAM konstan berapa pun ukuran pesan.
 */
public final class MiniJson {

    public static final class Msg {
        public int op = -1;
        public long s = -1;
        public String t;
        public long interval;
        public String sessionId, resumeUrl, userName, userId;
        /** Isi "d" bila berupa boolean (INVALID_SESSION): -1 bukan boolean, 0 false, 1 true. */
        public int dBool = -1;
    }

    private final InputStream in;
    private final byte[] buf = new byte[4096];
    private int pos, lim;

    private MiniJson(InputStream in) {
        this.in = in;
    }

    public static void parseGateway(InputStream in, Msg out) throws IOException {
        new MiniJson(in).top(out);
    }

    /** Mengubah string Java menjadi literal string JSON (lengkap dengan tanda kutip). */
    public static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }

    // ---------------------------------------------------------------- struktur pesan

    private void top(Msg m) throws IOException {
        expect('{');
        if (ws() == '}') {
            pos++;
            return;
        }
        while (true) {
            String k = str(32);
            expect(':');
            int c = ws();
            if (k.equals("op") && isNum(c)) {
                m.op = (int) num();
            } else if (k.equals("s") && isNum(c)) {
                m.s = num();
            } else if (k.equals("t") && c == '"') {
                m.t = str(64);
            } else if (k.equals("d")) {
                dval(m);
            } else {
                skipValue();
            }
            c = ws();
            if (c == ',') {
                pos++;
            } else if (c == '}') {
                pos++;
                return;
            } else {
                throw new IOException("json: objek rusak");
            }
        }
    }

    private void dval(Msg m) throws IOException {
        int c = ws();
        if (c == '{') {
            dobj(m);
        } else if (c == 't') {
            lit("true");
            m.dBool = 1;
        } else if (c == 'f') {
            lit("false");
            m.dBool = 0;
        } else {
            skipValue();
        }
    }

    private void dobj(Msg m) throws IOException {
        expect('{');
        if (ws() == '}') {
            pos++;
            return;
        }
        while (true) {
            String k = str(32);
            expect(':');
            int c = ws();
            if (k.equals("heartbeat_interval") && isNum(c)) {
                m.interval = num();
            } else if (k.equals("session_id") && c == '"') {
                m.sessionId = str(128);
            } else if (k.equals("resume_gateway_url") && c == '"') {
                m.resumeUrl = str(256);
            } else if (k.equals("user") && c == '{') {
                user(m);
            } else {
                skipValue();
            }
            c = ws();
            if (c == ',') {
                pos++;
            } else if (c == '}') {
                pos++;
                return;
            } else {
                throw new IOException("json: objek d rusak");
            }
        }
    }

    private void user(Msg m) throws IOException {
        expect('{');
        if (ws() == '}') {
            pos++;
            return;
        }
        while (true) {
            String k = str(32);
            expect(':');
            int c = ws();
            if (k.equals("username") && c == '"') {
                m.userName = str(64);
            } else if (k.equals("id") && c == '"') {
                m.userId = str(32);
            } else {
                skipValue();
            }
            c = ws();
            if (c == ',') {
                pos++;
            } else if (c == '}') {
                pos++;
                return;
            } else {
                throw new IOException("json: objek user rusak");
            }
        }
    }

    // ---------------------------------------------------------------- primitif

    private int peek() throws IOException {
        if (pos >= lim) {
            int n = in.read(buf, 0, buf.length);
            if (n <= 0) {
                pos = lim = 0;
                return -1;
            }
            lim = n;
            pos = 0;
        }
        return buf[pos] & 0xff;
    }

    private int next() throws IOException {
        int c = peek();
        if (c >= 0) pos++;
        return c;
    }

    private int ws() throws IOException {
        int c;
        while ((c = peek()) == ' ' || c == '\n' || c == '\r' || c == '\t') pos++;
        return c;
    }

    private void expect(int ch) throws IOException {
        int c = ws();
        if (c != ch) throw new IOException("json: diharapkan '" + (char) ch + "' tapi dapat " + c);
        pos++;
    }

    private void lit(String word) throws IOException {
        for (int i = 0; i < word.length(); i++) {
            if (next() != word.charAt(i)) throw new IOException("json: literal rusak");
        }
    }

    private static boolean isNum(int c) {
        return c == '-' || (c >= '0' && c <= '9');
    }

    private long num() throws IOException {
        ws();
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = peek();
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                sb.append((char) c);
                pos++;
                if (sb.length() > 32) throw new IOException("json: angka terlalu panjang");
            } else {
                break;
            }
        }
        if (sb.length() == 0) throw new IOException("json: angka diharapkan");
        String t = sb.toString();
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            try {
                return (long) Double.parseDouble(t);
            } catch (NumberFormatException e2) {
                throw new IOException("json: angka rusak");
            }
        }
    }

    /** Membaca string, memotong hasil di {@code max} karakter. */
    private String str(int max) throws IOException {
        expect('"');
        StringBuilder sb = new StringBuilder();
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        while (true) {
            int c = next();
            if (c < 0) throw new EOFException();
            if (c == '"') break;
            if (c == '\\') {
                flush(raw, sb);
                int e = next();
                char out;
                switch (e) {
                    case 'n': out = '\n'; break;
                    case 'r': out = '\r'; break;
                    case 't': out = '\t'; break;
                    case 'b': out = '\b'; break;
                    case 'f': out = '\f'; break;
                    case '"': case '\\': case '/': out = (char) e; break;
                    case 'u': {
                        int v = 0;
                        for (int i = 0; i < 4; i++) {
                            int h = Character.digit(next(), 16);
                            if (h < 0) throw new IOException("json: escape \\u rusak");
                            v = (v << 4) | h;
                        }
                        out = (char) v;
                        break;
                    }
                    default:
                        throw new IOException("json: escape rusak");
                }
                if (sb.length() < 2 * max) sb.append(out);
            } else if (raw.size() < 4 * max) {
                raw.write(c);
            }
        }
        flush(raw, sb);
        if (sb.length() > max) sb.setLength(max);
        return sb.toString();
    }

    private static void flush(ByteArrayOutputStream raw, StringBuilder sb) {
        if (raw.size() > 0) {
            sb.append(new String(raw.toByteArray(), StandardCharsets.UTF_8));
            raw.reset();
        }
    }

    // ---------------------------------------------------------------- lompat nilai

    private void skipValue() throws IOException {
        int c = ws();
        if (c < 0) throw new EOFException();
        if (c == '"') {
            pos++;
            skipStrBody();
        } else if (c == '{' || c == '[') {
            skipNested();
        } else {
            while (true) {
                c = peek();
                if (c < 0 || c == ',' || c == '}' || c == ']' || c == ' ' || c == '\n' || c == '\r' || c == '\t') return;
                pos++;
            }
        }
    }

    private void skipStrBody() throws IOException {
        boolean esc = false;
        while (true) {
            int c = next();
            if (c < 0) throw new EOFException();
            if (esc) esc = false;
            else if (c == '\\') esc = true;
            else if (c == '"') return;
        }
    }

    /** Melompati objek/array (belum dikonsumsi) beserta seluruh isinya. Loop ketat langsung di buffer. */
    private void skipNested() throws IOException {
        int depth = 0;
        boolean inStr = false, esc = false;
        while (true) {
            if (pos >= lim && peek() < 0) throw new EOFException();
            final byte[] b = buf;
            final int l = lim;
            int p = pos;
            while (p < l) {
                int c = b[p++];
                if (inStr) {
                    if (esc) esc = false;
                    else if (c == '\\') esc = true;
                    else if (c == '"') inStr = false;
                } else if (c == '"') {
                    inStr = true;
                } else if (c == '{' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ']') {
                    if (--depth == 0) {
                        pos = p;
                        return;
                    }
                }
            }
            pos = p;
        }
    }
}
