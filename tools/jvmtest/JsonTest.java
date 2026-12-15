import dev.litepresence.core.MiniJson;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;

public class JsonTest {
    /** Stream yang hanya mengembalikan paling banyak n byte per read: menguji batas buffer. */
    static class Chunky extends InputStream {
        final byte[] d;
        final int n;
        int p;

        Chunky(byte[] d, int n) {
            this.d = d;
            this.n = n;
        }

        public int read() {
            return p < d.length ? (d[p++] & 0xff) : -1;
        }

        public int read(byte[] b, int off, int len) {
            if (p >= d.length) return -1;
            int k = Math.min(Math.min(len, n), d.length - p);
            System.arraycopy(d, p, b, off, k);
            p += k;
            return k;
        }
    }

    static String dec(String v) {
        if (v.isEmpty()) return null;
        if (v.startsWith("s:")) return new String(Base64.getDecoder().decode(v.substring(2)), StandardCharsets.UTF_8);
        return v.substring(2);
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        Arrays.sort(files);
        int ok = 0, bad = 0;
        for (File f : files) {
            byte[] doc = Files.readAllBytes(f.toPath());
            String base = f.getPath().substring(0, f.getPath().length() - 5);
            java.util.Map<String, String> exp = new java.util.HashMap<>();
            for (String line : Files.readAllLines(new File(base + ".exp").toPath(), StandardCharsets.UTF_8)) {
                int i = line.indexOf('=');
                exp.put(line.substring(0, i), line.substring(i + 1));
            }
            for (int mode = 0; mode < 4; mode++) {
                InputStream in = mode == 0 ? new ByteArrayInputStream(doc) : new Chunky(doc, mode == 1 ? 1 : (mode == 2 ? 7 : 4093));
                MiniJson.Msg m = new MiniJson.Msg();
                String err = null;
                try {
                    MiniJson.parseGateway(in, m);
                    check("op", String.valueOf(m.op), dec(exp.get("op")));
                    check("s", String.valueOf(m.s), dec(exp.get("s")));
                    check("t", m.t, dec(exp.get("t")));
                    check("interval", String.valueOf(m.interval), dec(exp.get("interval")));
                    check("sessionId", m.sessionId, dec(exp.get("sessionId")));
                    check("resumeUrl", m.resumeUrl, dec(exp.get("resumeUrl")));
                    check("userName", m.userName, dec(exp.get("userName")));
                    check("userId", m.userId, dec(exp.get("userId")));
                    check("dBool", String.valueOf(m.dBool), dec(exp.get("dBool")));
                } catch (Throwable e) {
                    err = e.toString();
                }
                if (err == null) {
                    ok++;
                } else {
                    bad++;
                    if (bad <= 10) System.out.println("GAGAL " + f.getName() + " mode=" + mode + ": " + err);
                }
            }
        }
        // kutip: round-trip lewat parser JSON milik JDK tidak ada, jadi cek manual beberapa kasus
        String q = MiniJson.quote("a\"b\\c\nd\te\u0001é😀");
        if (!q.equals("\"a\\\"b\\\\c\\nd\\te\\u0001é😀\"")) {
            bad++;
            System.out.println("GAGAL quote: " + q);
        }
        // input rusak harus melempar, bukan menggantung/crash aneh
        String[] broken = {"", "{", "{\"op\":", "{\"op\":1,\"d\":{\"a\":[1,2}", "[1,2]", "{\"op\":1 \"s\":2}", "{\"d\":{\"session_id\":\"abc"};
        for (String bs : broken) {
            try {
                MiniJson.parseGateway(new ByteArrayInputStream(bs.getBytes(StandardCharsets.UTF_8)), new MiniJson.Msg());
                bad++;
                System.out.println("GAGAL: input rusak tidak melempar: " + bs);
            } catch (IOException e) {
                ok++;
            }
        }
        System.out.println("JSON TEST: ok=" + ok + " gagal=" + bad);
        System.exit(bad == 0 ? 0 : 1);
    }

    static void check(String name, String got, String want) {
        if (want == null ? got != null && !(name.equals("op") || name.equals("s") || name.equals("interval") || name.equals("dBool")) : !want.equals(got)) {
            throw new RuntimeException(name + ": dapat [" + got + "] seharusnya [" + want + "]");
        }
    }
}
