#!/usr/bin/env python3
"""Membuat kasus uji diferensial untuk MiniJson: dokumen JSON acak + nilai yang diharapkan."""
import base64, json, os, random, sys

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
random.seed(1234)
ALPHA = list("abcXYZ019 _-.,:;/") + ['"', "\\", "]", "[", "}", "{", "\n", "\t", "ü", "ñ", "日本", "😀", " ", "\x01"]


def rs(maxlen=24):
    return "".join(random.choice(ALPHA) for _ in range(random.randint(0, maxlen)))


def rv(depth=0):
    r = random.random()
    if depth > 3 or r < 0.35:
        return random.choice([rs(), random.randint(-10**9, 10**9), random.random() * 1e6, True, False, None, 0, -1, 1.5e10])
    if r < 0.65:
        return [rv(depth + 1) for _ in range(random.randint(0, 5))]
    return {rs(8) or "k": rv(depth + 1) for _ in range(random.randint(0, 5))}


def shuffle_dict(d):
    items = list(d.items())
    random.shuffle(items)
    return dict(items)


def case(i):
    exp = dict(op=-1, s=-1, t=None, interval=0, sessionId=None, resumeUrl=None, userName=None, userId=None, dBool=-1)
    kind = random.choice(["hello", "ready", "invalid", "dispatch", "hb", "ack", "weird"])
    top = {}
    d = None
    if kind == "hello":
        exp["op"] = 10
        iv = random.choice([41250, 300, 41250.0])
        exp["interval"] = int(iv)
        d = {"heartbeat_interval": iv, "_trace": rv()}
    elif kind == "ready":
        exp["op"] = 0
        exp["t"] = "READY"
        exp["s"] = random.randint(1, 10**6)
        exp["sessionId"] = rs(60) or "x"
        exp["resumeUrl"] = "wss://gateway-%s.discord.gg" % random.randint(1, 99)
        exp["userName"] = rs(30)
        exp["userId"] = str(random.randint(10**16, 10**18))
        guilds = [{"id": str(k), "session_id": "DECOY", "user": {"username": "DECOY", "id": "DECOY"}, "stuff": rv()} for k in range(random.randint(0, 40))]
        d = {"v": 10, "guilds": guilds, "session_id": exp["sessionId"], "resume_gateway_url": exp["resumeUrl"],
             "user": shuffle_dict({"id": exp["userId"], "username": exp["userName"], "avatar": None, "x": rv()}),
             "heartbeat_interval": None, "more": rv()}
        d = shuffle_dict(d)
    elif kind == "invalid":
        exp["op"] = 9
        exp["dBool"] = random.choice([0, 1])
        d = bool(exp["dBool"])
    elif kind == "dispatch":
        exp["op"] = 0
        exp["t"] = random.choice(["MESSAGE_CREATE", "RESUMED", "PRESENCE_UPDATE"])
        exp["s"] = random.randint(1, 10**9)
        d = {"user": None, "session_id": None, "data": rv()} if random.random() < 0.5 else rv()
        if not isinstance(d, dict):
            d = {"wrapped": d}
        if random.random() < 0.3:
            d["user"] = {"id": 5, "username": 6}  # tipe salah -> tidak boleh ditangkap
    elif kind == "hb":
        exp["op"] = 1
        d = random.choice([None, 12345])
        exp["s"] = -1
    elif kind == "ack":
        exp["op"] = 11
    else:
        exp["op"] = 0
        exp["t"] = None
        d = rv()
        if isinstance(d, bool):
            exp["dBool"] = int(d)
    top["op"] = exp["op"]
    if exp["s"] >= 0:
        top["s"] = exp["s"]
    elif random.random() < 0.5:
        top["s"] = None
    top["t"] = exp["t"]
    if kind != "ack" or random.random() < 0.5:
        top["d"] = d
    top["session_id"] = "TOPLEVEL-DECOY"
    top["junk"] = rv()
    top = shuffle_dict(top)
    doc = json.dumps(top, ensure_ascii=random.random() < 0.5,
                     separators=random.choice([(",", ":"), (", ", ": ")]), indent=random.choice([None, None, 2]))
    return doc, exp


n = 600
for i in range(n):
    doc, exp = case(i)
    open("%s/%04d.json" % (out, i), "wb").write(doc.encode("utf-8"))
    with open("%s/%04d.exp" % (out, i), "w") as f:
        for k, v in exp.items():
            if v is None:
                f.write("%s=\n" % k)  # kosong = null
            elif isinstance(v, str):
                f.write("%s=s:%s\n" % (k, base64.b64encode(v.encode("utf-8")).decode()))
            else:
                f.write("%s=i:%d\n" % (k, v))

# kasus besar: READY ~6 MB
big = {"t": "READY", "s": 1, "op": 0, "d": {"guilds": [{"id": str(i), "name": "g\"]}" * 5, "c": list(range(40))} for i in range(40000)],
                                            "session_id": "BIG", "resume_gateway_url": "wss://gateway-x.discord.gg", "user": {"id": "1", "username": "Big"}}}
open("%s/big.json" % out, "wb").write(json.dumps(big).encode())
open("%s/big.exp" % out, "w").write("op=i:0\ns=i:1\nt=s:%s\ninterval=i:0\nsessionId=s:%s\nresumeUrl=s:%s\nuserName=s:%s\nuserId=s:%s\ndBool=i:-1\n" % tuple(
    [base64.b64encode(x.encode()).decode() for x in ["READY", "BIG", "wss://gateway-x.discord.gg", "Big", "1"]]))
print("kasus:", n + 1, "ukuran big:", os.path.getsize("%s/big.json" % out))
