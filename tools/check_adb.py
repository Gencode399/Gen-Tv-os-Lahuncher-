"""Checks setup/Adb.kt against a debugging service played here, with the public key read the way Android does.
Start `java ... tv.gen.os.setup.AdbCheckKt <port>` (tools/AdbCheck.kt) while this listens."""
import base64, hashlib, socket, struct, subprocess, sys

CNXN, AUTH, OPEN, OKAY, CLSE, WRTE = (int.from_bytes(c, "little") for c in (b"CNXN", b"AUTH", b"OPEN", b"OKAY", b"CLSE", b"WRTE"))


def rd(s, n):
    b = b""
    while len(b) < n:
        p = s.recv(n - len(b))
        assert p, "closed early"
        b += p
    return b


def get(s):
    c, a, b, n, crc, magic = struct.unpack("<6I", rd(s, 24))
    d = rd(s, n)
    assert magic == c ^ 0xffffffff and crc == sum(d) & 0xffffffff
    return c, a, b, d


def put(s, c, a, b, d=b""):
    s.sendall(struct.pack("<6I", c, a, b, len(d), sum(d), c ^ 0xffffffff) + d)


def modulus(blob):
    raw = base64.b64decode(blob)
    assert len(raw) == 524
    words, n0 = struct.unpack("<Ii", raw[:8])
    n = int.from_bytes(raw[8:264], "little")
    rr = int.from_bytes(raw[264:520], "little")
    e = struct.unpack("<I", raw[520:])[0]
    assert words == 64 and (n * n0) % 2**32 == 2**32 - 1 and rr == pow(2, 4096, n) and e == 65537
    return n, e


l = socket.create_server(("127.0.0.1", 0))
p = subprocess.Popen(sys.argv[1:] + [str(l.getsockname()[1])])
s, _ = l.accept()
c, a, _, d = get(s)
assert c == CNXN and d == b"host::\0"
t1, t2 = b"\x07" * 20, bytes(range(1, 21))
put(s, AUTH, 1, 0, t1)
c, a, _, sig = get(s)
assert c == AUTH and a == 2
put(s, AUTH, 1, 0, t2)  # unknown key: ask the user
c, a, _, d = get(s)
assert c == AUTH and a == 3 and d.endswith(b" check\0")
n, e = modulus(d.split(b" ")[0])
want = b"\0\1" + b"\xff" * (256 - 3 - 35) + b"\0" + bytes.fromhex("3021300906052b0e03021a05000414") + t1
assert pow(int.from_bytes(sig, "big"), e, n).to_bytes(256, "big") == want, "signature"
put(s, CNXN, 0x01000001, 4096, b"device::\0")
for out in (b"hello\n#0\n", b"no such thing\n#1\n"):
    c, me, _, d = get(s)
    assert c == OPEN and d.startswith(b"shell:") and d.endswith(b"\0")
    put(s, OKAY, 9, me)
    for part in (out[:4], out[4:]):
        put(s, WRTE, 9, me, part)
        assert get(s)[0] == OKAY
    put(s, CLSE, 9, me)
    assert get(s)[0] == CLSE
assert p.wait(20) == 0
print("adb: ok")
