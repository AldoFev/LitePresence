package dev.litepresence.core;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Klien WebSocket (RFC 6455) minimal di atas SSLSocket: tanpa OkHttp/Ktor.
 *
 * - Pesan masuk dibaca sebagai InputStream (streaming), tidak pernah dikumpulkan utuh di memori.
 * - Satu thread pembaca (blocking) + penulisan ter-sinkron (Pong dari pembaca, data dari pengirim).
 * - Hanya wss:// yang diizinkan, kecuali ws:// ke loopback (dipakai untuk test lokal).
 */
public final class Ws {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final SecureRandom RND = new SecureRandom();

    private final Socket raw;
    private final Socket sock;
    private final InputStream in;
    private final OutputStream out;
    private final Object wlock = new Object();

    public volatile int closeCode = -1;
    public volatile String closeReason = "";

    // keadaan pembacaan (hanya diakses dari thread pembaca)
    private Msg cur;
    private long frameLeft;
    private boolean frameFin;
    private boolean closed;

    private Ws(Socket raw, Socket sock) throws IOException {
        this.raw = raw;
        this.sock = sock;
        this.in = new BufferedInputStream(sock.getInputStream(), 8192);
        this.out = sock.getOutputStream();
    }

    // ------------------------------------------------------------------ koneksi

    public static Ws connect(String url, int timeoutMs) throws IOException {
        URI u;
        try {
            u = new URI(url);
        } catch (URISyntaxException e) {
            throw new IOException("url tidak valid");
        }
        String scheme = u.getScheme();
        String host = u.getHost();
        if (host == null || scheme == null) throw new IOException("url tidak valid");
        boolean tls = scheme.equalsIgnoreCase("wss");
        if (!tls) {
            boolean loop = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
            if (!scheme.equalsIgnoreCase("ws") || !loop) throw new IOException("hanya wss:// yang diizinkan");
        }
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        String path = u.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (u.getRawQuery() != null) path += "?" + u.getRawQuery();

        Socket raw = new Socket();
        try {
            raw.setTcpNoDelay(true);
            raw.setKeepAlive(true);
            raw.connect(new InetSocketAddress(host, port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            Socket s = raw;
            if (tls) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, host, port, true);
                ssl.startHandshake();
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                    throw new SSLPeerUnverifiedException("hostname tidak cocok: " + host);
                }
                s = ssl;
            }
            Ws w = new Ws(raw, s);
            w.handshake(host, port, path);
            return w;
        } catch (IOException | RuntimeException e) {
            try {
                raw.close();
            } catch (IOException ignore) {
                // abaikan
            }
            throw e;
        }
    }

    private void handshake(String host, int port, String path) throws IOException {
        byte[] k = new byte[16];
        RND.nextBytes(k);
        String key = Base64.getEncoder().encodeToString(k);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + ((port == 443 || port == 80) ? "" : ":" + port) + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: LitePresence/1.0\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        String status = readLine();
        if (status == null || !status.startsWith("HTTP/1.1 101")) throw new IOException("handshake gagal: " + status);
        String accept = null;
        String line;
        int n = 0;
        while ((line = readLine()) != null && !line.isEmpty()) {
            if (++n > 64) throw new IOException("handshake: header terlalu banyak");
            int i = line.indexOf(':');
            if (i > 0 && line.substring(0, i).trim().equalsIgnoreCase("Sec-WebSocket-Accept")) {
                accept = line.substring(i + 1).trim();
            }
        }
        String exp;
        try {
            exp = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 tidak tersedia");
        }
        if (!exp.equals(accept)) throw new IOException("handshake: Sec-WebSocket-Accept salah");
    }

    private String readLine() throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c < 0) return sb.length() == 0 ? null : sb.toString();
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("handshake: baris terlalu panjang");
        }
        return sb.toString();
    }

    public void setReadTimeout(int ms) {
        try {
            sock.setSoTimeout(ms);
        } catch (SocketException ignore) {
            // abaikan
        }
    }

    /** Menutup soket seketika; aman dipanggil dari thread mana pun, berulang kali. */
    public void close() {
        try {
            raw.close();
        } catch (IOException ignore) {
            // abaikan
        }
        if (sock != raw) {
            try {
                sock.close();
            } catch (IOException ignore) {
                // abaikan
            }
        }
    }

    // ------------------------------------------------------------------ menulis

    public void sendText(String s) throws IOException {
        writeFrame(1, s.getBytes(StandardCharsets.UTF_8));
    }

    public void sendClose(int code) throws IOException {
        writeFrame(8, new byte[]{(byte) (code >> 8), (byte) code});
    }

    private void writeFrame(int op, byte[] p) throws IOException {
        int n = p.length;
        int hl = n < 126 ? 2 : (n <= 0xffff ? 4 : 10);
        byte[] f = new byte[hl + 4 + n];
        f[0] = (byte) (0x80 | op);
        if (n < 126) {
            f[1] = (byte) (0x80 | n);
        } else if (n <= 0xffff) {
            f[1] = (byte) (0x80 | 126);
            f[2] = (byte) (n >> 8);
            f[3] = (byte) n;
        } else {
            f[1] = (byte) (0x80 | 127);
            f[6] = (byte) (n >>> 24);
            f[7] = (byte) (n >>> 16);
            f[8] = (byte) (n >>> 8);
            f[9] = (byte) n;
        }
        byte[] mk = new byte[4];
        RND.nextBytes(mk);
        System.arraycopy(mk, 0, f, hl, 4);
        for (int i = 0; i < n; i++) f[hl + 4 + i] = (byte) (p[i] ^ mk[i & 3]);
        synchronized (wlock) {
            out.write(f);
            out.flush();
        }
    }

    // ------------------------------------------------------------------ membaca

    /**
     * Menunggu pesan data berikutnya dan mengembalikannya sebagai stream.
     * Pesan sebelumnya yang belum habis dibaca otomatis dibuang.
     * Mengembalikan null bila server menutup koneksi (lihat closeCode / closeReason).
     */
    public InputStream nextMessage() throws IOException {
        if (cur != null) {
            drain(cur);
            cur = null;
        }
        if (closed) return null;
        int op = nextFrame();
        if (op < 0) {
            closed = true;
            return null;
        }
        if (op == 0) throw new IOException("ws: frame lanjutan tanpa awal");
        cur = new Msg();
        return cur;
    }

    private static void drain(Msg m) throws IOException {
        byte[] junk = new byte[2048];
        while (m.read(junk, 0, junk.length) >= 0) {
            // buang
        }
    }

    /**
     * Membaca header frame berikutnya. Frame kontrol ditangani di sini (Ping dibalas Pong).
     * Mengembalikan opcode frame data (0/1/2), atau -1 bila frame Close diterima.
     */
    private int nextFrame() throws IOException {
        while (true) {
            int b0 = rd();
            int b1 = rd();
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0f;
            if ((b0 & 0x70) != 0) throw new IOException("ws: bit RSV aktif (kompresi tidak didukung)");
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7f;
            if (len == 126) {
                len = (rd() << 8) | rd();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | rd();
                if (len < 0) throw new IOException("ws: panjang frame tidak valid");
            }
            byte[] mask = null;
            if (masked) {
                mask = new byte[4];
                readFully(mask, 0, 4);
            }
            if (op >= 8) {
                if (!fin || len > 125) throw new IOException("ws: frame kontrol tidak valid");
                byte[] p = new byte[(int) len];
                readFully(p, 0, p.length);
                if (mask != null) {
                    for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];
                }
                if (op == 8) {
                    closeCode = p.length >= 2 ? (((p[0] & 0xff) << 8) | (p[1] & 0xff)) : 1005;
                    closeReason = p.length > 2 ? new String(p, 2, p.length - 2, StandardCharsets.UTF_8) : "";
                    try {
                        writeFrame(8, p.length >= 2 ? Arrays.copyOf(p, 2) : new byte[0]);
                    } catch (IOException ignore) {
                        // abaikan
                    }
                    return -1;
                }
                if (op == 9) writeFrame(10, p);
                continue; // pong / opcode tak dikenal: abaikan
            }
            if (masked) throw new IOException("ws: frame data dari server tidak boleh bermasker");
            frameFin = fin;
            frameLeft = len;
            return op;
        }
    }

    private int rd() throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException();
        return c;
    }

    private void readFully(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(b, off, len);
            if (n < 0) throw new EOFException();
            off += n;
            len -= n;
        }
    }

    /** Isi satu pesan data (gabungan frame + lanjutan), dibaca langsung dari soket. */
    private final class Msg extends InputStream {
        private boolean done;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (!done && frameLeft == 0) {
                if (frameFin) {
                    done = true;
                    break;
                }
                int op = nextFrame();
                if (op < 0) {
                    closed = true;
                    done = true;
                    break;
                }
                if (op != 0) throw new IOException("ws: diharapkan frame lanjutan");
            }
            if (done) return -1;
            int n = in.read(b, off, (int) Math.min(len, frameLeft));
            if (n < 0) throw new EOFException();
            frameLeft -= n;
            return n;
        }
    }
}
