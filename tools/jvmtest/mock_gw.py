#!/usr/bin/env python3
"""Server gateway Discord tiruan (implementasi RFC 6455 independen dari klien Java) untuk menguji Gateway.java."""
import base64, hashlib, json, random, socket, struct, sys, time

GUID = b"258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
MODE, PORT = sys.argv[1], int(sys.argv[2])


class Conn:
    def __init__(self, s):
        self.s, self.buf, self.pongs, self.eof = s, b"", 0, False

    def read_exact(self, n):
        while len(self.buf) < n:
            d = self.s.recv(65536)
            if not d:
                raise EOFError("klien menutup koneksi")
            self.buf += d
        r, self.buf = self.buf[:n], self.buf[n:]
        return r

    def handshake(self):
        data = b""
        while b"\r\n\r\n" not in data:
            d = self.s.recv(4096)
            if not d:
                raise EOFError("handshake terputus")
            data += d
        head, self.buf = data.split(b"\r\n\r\n", 1)
        lines = head.split(b"\r\n")
        assert lines[0].startswith(b"GET /?v=10&encoding=json HTTP/1.1"), lines[0]
        h = {}
        for l in lines[1:]:
            k, v = l.split(b":", 1)
            h[k.strip().lower()] = v.strip()
        assert h[b"upgrade"].lower() == b"websocket" and h[b"sec-websocket-version"] == b"13"
        acc = base64.b64encode(hashlib.sha1(h[b"sec-websocket-key"] + GUID).digest())
        self.s.sendall(b"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + acc + b"\r\n\r\n")

    def send_frame(self, op, payload=b"", fin=True):
        b0 = (0x80 if fin else 0) | op
        n = len(payload)
        if n < 126:
            h = struct.pack("!BB", b0, n)
        elif n < 65536:
            h = struct.pack("!BBH", b0, 126, n)
        else:
            h = struct.pack("!BBQ", b0, 127, n)
        self.s.sendall(h + payload)

    def send_json(self, obj):
        self.send_frame(1, json.dumps(obj).encode())

    def send_fragmented(self, text, parts=7):
        b = text.encode()
        step = (len(b) + parts - 1) // parts
        chunks = [b[i:i + step] for i in range(0, len(b), step)]
        for i, c in enumerate(chunks):
            self.send_frame(1 if i == 0 else 0, c, fin=(i == len(chunks) - 1))
            if i < len(chunks) - 1:
                self.send_frame(9, b"hi")  # ping di tengah pesan

    def recv_frame(self):
        b0, b1 = self.read_exact(2)
        assert b1 & 0x80, "frame klien harus bermasker"
        n = b1 & 0x7F
        if n == 126:
            n = struct.unpack("!H", self.read_exact(2))[0]
        elif n == 127:
            n = struct.unpack("!Q", self.read_exact(8))[0]
        mask = self.read_exact(4)
        data = bytearray(self.read_exact(n))
        for i in range(n):
            data[i] ^= mask[i % 4]
        return b0 & 0x80, b0 & 0xF, bytes(data)

    def recv_json(self, timeout=10):
        """Mengembalikan dict pesan, atau {"_close": kode} bila klien mengirim Close."""
        self.s.settimeout(timeout)
        while True:
            fin, op, d = self.recv_frame()
            if op == 1:
                assert fin
                return json.loads(d.decode())
            if op == 8:
                code = struct.unpack("!H", d[:2])[0] if len(d) >= 2 else 1005
                self.send_frame(8, d[:2])
                return {"_close": code}
            if op == 9:
                self.send_frame(10, d)
            elif op == 10:
                self.pongs += 1

    def abort(self):
        try:
            self.s.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.s.close()


def make_ready(session, mb, seq=1):
    guilds = []
    target = mb * 1024 * 1024
    size = 0
    i = 0
    while size < target:
        g = {"id": str(i), "name": "Server \"%d\" ] } [ {" % i, "features": ["A", "B"], "emojis": [{"n": "😀", "x": "\\"}] * 20,
             "channels": [{"id": j, "topic": "ünïcode ]]]}}}\" \\\\ "} for j in range(30)]}
        size += len(json.dumps(g))
        guilds.append(g)
        i += 1
    d = {"v": 10, "guilds": guilds, "user": {"id": "42", "username": "Cüt😀e", "avatar": None, "flags": 0},
         "session_id": session, "resume_gateway_url": "ws://127.0.0.1:%d" % PORT, "relationships": [], "extra": {"a": [1, 2, {"b": "}"}]}}
    return json.dumps({"t": "READY", "s": seq, "op": 0, "d": d}, ensure_ascii=(seq % 2 == 0))


srv = socket.socket()
srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(("127.0.0.1", PORT))
srv.listen(5)


def accept(interval, timeout=15):
    srv.settimeout(timeout)
    s, _ = srv.accept()
    c = Conn(s)
    c.handshake()
    c.send_json({"op": 10, "d": {"heartbeat_interval": interval}})
    return c


def expect_op(c, op, timeout=10):
    m = c.recv_json(timeout)
    assert m.get("op") == op, "diharapkan op %s, dapat %r" % (op, m)
    return m


def pump_until(c, pred, seconds, ack=True):
    """Layani heartbeat sampai pred(msg) bernilai True atau waktu habis."""
    end = time.time() + seconds
    out = []
    while time.time() < end:
        try:
            m = c.recv_json(max(0.05, end - time.time()))
        except socket.timeout:
            break
        except EOFError:
            c.eof = True
            break
        out.append(m)
        if m.get("op") == 1 and ack:
            c.send_json({"op": 11})
        if pred(m):
            break
    return out


def run_A():
    c = accept(400)
    m = expect_op(c, 2)
    d = m["d"]
    assert d["token"] == "TESTTOKEN.abc.def" and d["capabilities"] == 65 and d["compress"] is False, d
    assert d["properties"]["browser"] == "Discord Client", d
    c.send_fragmented(make_ready("sess-1", 3, seq=1))
    got = {"presence": 0, "hb": 0}

    def pred(m):
        if m.get("op") == 3:
            got["presence"] += 1
            assert m["d"]["activities"][0]["name"] == "Tés😀t", m
        if m.get("op") == 1:
            got["hb"] += 1
            assert m["d"] in (None, 1), m
        return got["presence"] >= 1 and got["hb"] >= 2

    pump_until(c, pred, 8)
    assert got["presence"] == 1 and got["hb"] >= 2, got
    assert c.pongs >= 1, "klien tidak membalas Ping di tengah pesan"
    c.send_json({"op": 0, "t": "MESSAGE_CREATE", "s": 2, "d": {"x": 1}})
    c.send_json({"op": 0, "t": "TYPING_START", "s": 3, "d": {"y": [1, 2]}})
    time.sleep(0.3)
    c.abort()  # putus mendadak tanpa frame Close

    c = accept(400)
    m = expect_op(c, 6)
    assert m["d"] == {"token": "TESTTOKEN.abc.def", "session_id": "sess-1", "seq": 3}, m
    c.send_json({"op": 0, "t": "RESUMED", "s": 4, "d": {}})
    time.sleep(0.3)
    c.send_json({"op": 9, "d": False})  # sesi tidak valid -> harus IDENTIFY baru

    c = accept(400, 15)
    expect_op(c, 2)
    c.send_fragmented(make_ready("sess-2", 0, seq=1))
    got = {"presence": 0}
    pump_until(c, lambda m: m.get("op") == 3 and not got.update(presence=1), 5)
    assert got["presence"] == 1, "presence harus dikirim ulang setelah READY baru"
    c.send_json({"op": 7, "d": None})  # minta reconnect

    c = accept(400)
    m = expect_op(c, 6)
    assert m["d"]["session_id"] == "sess-2" and m["d"]["seq"] == 1, m
    c.send_json({"op": 0, "t": "RESUMED", "s": 2, "d": {}})
    time.sleep(0.3)
    c.send_frame(8, struct.pack("!H", 4004) + b"Authentication failed")  # fatal
    try:
        c.recv_json(2)
    except Exception:
        pass
    srv.settimeout(3)
    try:
        srv.accept()
        raise AssertionError("klien menyambung lagi setelah kode 4004")
    except socket.timeout:
        pass
    print("PASS A")


def run_B():  # zombie: server tidak pernah membalas heartbeat; KLIEN yang harus memutus lalu RESUME
    c = accept(300)
    expect_op(c, 2)
    c.send_fragmented(make_ready("sess-z", 0, seq=1))
    out = pump_until(c, lambda m: False, 4.0, ack=False)
    hbs = [m for m in out if m.get("op") == 1]
    assert c.eof, "klien tidak memutus koneksi zombie"
    assert 1 <= len(hbs) <= 3, "jumlah heartbeat sebelum klien memutus: %d" % len(hbs)
    c = accept(300, 10)
    m = expect_op(c, 6)
    assert m["d"]["session_id"] == "sess-z" and m["d"]["seq"] == 1, m
    c.send_json({"op": 0, "t": "RESUMED", "s": 2, "d": {}})
    out = pump_until(c, lambda m: False, 1.5)
    assert not c.eof and any(m.get("op") == 1 for m in out), "heartbeat harus lanjut normal setelah resume"
    print("PASS B")


def run_C():  # coalescing presence + stop() mengirim Close 1000
    c = accept(5000)
    expect_op(c, 2)
    c.send_fragmented(make_ready("sess-c", 0, seq=1))
    out = pump_until(c, lambda m: False, 2.0)
    presences = [m["d"]["activities"][0]["name"] for m in out if m.get("op") == 3]
    assert presences == ["P1", "P6"], presences
    closed = None
    try:
        m = c.recv_json(5)
        closed = m.get("_close")
    except Exception as e:
        closed = "err %r" % e
    assert closed == 1000, "stop() harus mengirim Close 1000, dapat %r" % (closed,)
    print("PASS C")


try:
    {"A": run_A, "B": run_B, "C": run_C}[MODE]()
except Exception as e:
    import traceback
    traceback.print_exc()
    print("FAIL", MODE, e)
    sys.exit(1)
