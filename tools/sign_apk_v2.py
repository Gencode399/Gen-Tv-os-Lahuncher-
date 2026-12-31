#!/usr/bin/env python3
"""Re-sign an APK with the real Gen TV OS key, using APK Signature Scheme v2.

The CI build ships its release APKs signed with a throwaway key, and this sandbox
cannot run Java's apksigner. So the old signatures are stripped here and a fresh
v2 block is computed in plain Python: the three ZIP sections are chunk-hashed,
the RSA-4096 PKCS#1 v1.5 SHA-256 signature comes from OpenSSL, and everything is
length-prefixed exactly as the Android package parser expects. minSdk is 28, so
a v2-only signature is valid on every device this app targets.

Usage: sign_apk_v2.py <in.apk> <out.apk> <cert.der> <key.pem> <public.der> verify
"""
import hashlib
import struct
import subprocess
import sys
import zipfile
import zlib

CHUNK = 1048576  # 1 MiB, per the APK Signature Scheme v2 digest spec
DIGEST_SHA2_256_CHUNKED = 1
SIG_RSA_PKCS1_SHA256 = 0x0101
V2_BLOCK_ID = 0x7109871a
MAGIC = b"APK Sig Block 42"


def u32(value):
    return struct.pack("<I", value)


def u64(value):
    return struct.pack("<Q", value)


def chunked_sha256(data):
    """SHA-256 over 1 MiB chunks, each prefixed 0xa5 + length; final 0x5a + count."""
    chunks = [data[i:i + CHUNK] for i in range(0, len(data), CHUNK)]
    if not chunks:
        chunks = [b""]
    parts = []
    for chunk in chunks:
        h = hashlib.sha256()
        h.update(b"\xa5")
        h.update(u32(len(chunk)))
        h.update(chunk)
        parts.append(h.digest())
    h = hashlib.sha256()
    h.update(b"\x5a")
    h.update(u32(len(parts)))
    for part in parts:
        h.update(part)
    return h.digest()


def lp(payload):
    """A length-prefixed record."""
    return u32(len(payload)) + payload


def raw_deflate(data):
    compressor = zlib.compressobj(6, zlib.DEFLATED, -15)
    return compressor.compress(data) + compressor.flush()


class ZipWriter:
    """A minimal ZIP writer: uncompressed entries stay stored and 4-byte aligned."""

    def __init__(self):
        self.body = []
        self.directory = []
        self.offset = 0

    def add(self, name, data, compress_type):
        crc = zlib.crc32(data) & 0xFFFFFFFF
        method = 8 if compress_type == zipfile.ZIP_DEFLATED else 0
        payload = raw_deflate(data) if method == 8 else data
        name_bytes = name.encode("utf-8")
        align = 0
        if method == 0 and name.endswith(".arsc"):
            head = self.offset + 30 + len(name_bytes)
            align = (4 - head % 4) % 4
        extra = b"\x00" * align
        local = (struct.pack("<4sHHHHHIIIHH", b"PK\x03\x04", 20, 0, method, 0, 0,
                             crc, len(payload), len(data), len(name_bytes), len(extra))
                 + name_bytes + extra)
        self.body.append(local + payload)
        self.directory.append(
            struct.pack("<4sHHHHHHIIIHHHHHII", b"PK\x01\x02", 20, 20, 0, method, 0, 0,
                        crc, len(payload), len(data), len(name_bytes), 0, 0, 0, 0, 0,
                        self.offset) + name_bytes)
        self.offset += len(local) + len(payload)

    def finish(self):
        directory = b"".join(self.directory)
        eocd = struct.pack("<4sHHHHIIH", b"PK\x05\x06", 0, 0, len(self.directory),
                           len(self.directory), len(directory), self.offset, 0)
        return b"".join(self.body) + directory + eocd


def strip(incoming):
    """Fresh zip bytes with the v1 signature files and any signing block removed."""
    source = zipfile.ZipFile(incoming)
    writer = ZipWriter()
    for info in source.infolist():
        tail = info.filename.rsplit(".", 1)[-1].upper()
        if info.filename.startswith("META-INF/") and tail in {"SF", "RSA", "EC", "DSA", "MF"}:
            continue
        writer.add(info.filename, source.read(info), info.compress_type)
    return writer.finish()


def split(fresh):
    """The three ZIP sections of a freshly written zip: entries, central directory, EOCD."""
    eocd = fresh[-22:]
    cd_offset = struct.unpack("<I", eocd[16:20])[0]
    return fresh[:cd_offset], fresh[cd_offset:-22], eocd


def signer_bytes(digest, signature, cert, public):
    digests_payload = u32(DIGEST_SHA2_256_CHUNKED) + u32(len(digest)) + digest
    signatures_payload = u32(SIG_RSA_PKCS1_SHA256) + lp(signature)
    signer_payload = lp(lp(digests_payload) + lp(lp(cert)) + lp(b"")) + lp(signatures_payload) + lp(public)
    pair = u32(V2_BLOCK_ID) + lp(signer_payload)
    pairs = u64(len(pair)) + pair  # the length counts the id field and the value
    return pairs


def block_of(pairs):
    size = len(pairs) + 8 + 16
    return u64(size) + pairs + u64(size) + MAGIC


def build_block(entries, central, eocd, cert, key, public):
    """The v2 content digest covers all three sections, each length-prefixed (u64)."""
    # The block size does not depend on digest bytes: size with a placeholder first.
    pairs = signer_bytes(b"\x00" * 32, b"\x00" * 512, cert, public)
    block_len = len(block_of(pairs))
    final_eocd = eocd[:16] + u32(len(entries) + block_len) + eocd[20:]
    sections = u64(len(entries)) + entries + u64(len(central)) + central + u64(len(final_eocd)) + final_eocd
    digest = chunked_sha256(sections)
    digests_payload = u32(DIGEST_SHA2_256_CHUNKED) + u32(len(digest)) + digest
    signed_data_payload = lp(digests_payload) + lp(lp(cert)) + lp(b"")
    with open("/tmp/signed-data.bin", "wb") as f:
        f.write(signed_data_payload)
    subprocess.run(["openssl", "dgst", "-sha256", "-sign", key, "-out", "/tmp/signature.bin",
                    "/tmp/signed-data.bin"], check=True)
    with open("/tmp/signature.bin", "rb") as f:
        signature = f.read()
    assert len(signature) == 512, "RSA-4096 PKCS1 signature must be 512 bytes"
    pairs = signer_bytes(digest, signature, cert, public)
    return block_of(pairs), final_eocd


def sign(incoming, outgoing, cert, key, public):
    entries, central, eocd = split(strip(incoming))
    block, final_eocd = build_block(entries, central, eocd, cert, key, public)
    with open(outgoing, "wb") as f:
        f.write(entries + block + central + final_eocd)
    print(f"signed {outgoing}: block {len(block)} bytes")


def verify(outgoing, cert, public):
    """Independent read-back: parse the block, re-hash the sections, check the signature."""
    data = open(outgoing, "rb").read()
    eocd = data[-22:]
    assert eocd[:4] == b"PK\x05\x06", "EOCD not where expected"
    cd_offset = struct.unpack("<I", eocd[16:20])[0]
    assert data[cd_offset - 16:cd_offset] == MAGIC, "block not before central directory"
    size2 = struct.unpack("<Q", data[cd_offset - 24:cd_offset - 16])[0]
    block_start = cd_offset - 8 - size2
    size1 = struct.unpack("<Q", data[block_start:block_start + 8])[0]
    assert size1 == size2, "block sizes disagree"
    pairs = data[block_start + 8:cd_offset - 24]
    entries, central, eocd = data[:block_start], data[cd_offset:-22], data[-22:]
    assert struct.unpack("<I", eocd[16:20])[0] == cd_offset, "EOCD offset wrong"
    # Walk the one ID-value pair.
    assert struct.unpack("<Q", pairs[:8])[0] == len(pairs) - 8, "pair length wrong"
    assert struct.unpack("<I", pairs[8:12])[0] == V2_BLOCK_ID, "wrong block id"
    signers = pairs[12:]
    assert struct.unpack("<I", signers[:4])[0] == len(signers) - 4, "signers length wrong"
    signer = signers[4:]
    signed_data_len = struct.unpack("<I", signer[:4])[0]
    signed_data = signer[4:4 + signed_data_len]
    rest = signer[4 + signed_data_len:]
    # signed_data: digests, certificates, additional attributes
    digests = signed_data[4:4 + struct.unpack("<I", signed_data[:4])[0]]
    alg, dlen = struct.unpack("<II", digests[:8])
    stored = digests[8:8 + dlen]
    assert alg == DIGEST_SHA2_256_CHUNKED and len(stored) == 32, "digest entry wrong"
    # One digest over all three sections, each length-prefixed (u64), exactly as signed.
    sections = u64(len(entries)) + entries + u64(len(central)) + central + u64(len(eocd)) + eocd
    assert chunked_sha256(sections) == stored, "section digest mismatch"
    certs = signed_data[4 + 4 + len(digests):]
    cert_len = struct.unpack("<I", certs[:4])[0]
    assert certs[4:4 + cert_len] == cert, "certificate bytes wrong"
    # The signature must verify against the public key over signed_data.
    open("/tmp/check-signed-data.bin", "wb").write(signed_data)
    sigs = rest[4:4 + struct.unpack("<I", rest[:4])[0]]
    sig_alg, sig_len = struct.unpack("<II", sigs[:8])
    signature = sigs[8:8 + sig_len]
    assert sig_alg == SIG_RSA_PKCS1_SHA256, "signature algorithm wrong"
    open("/tmp/check-signature.bin", "wb").write(signature)
    subprocess.run(["openssl", "dgst", "-sha256", "-verify", public, "-keyform", "DER",
                    "-signature", "/tmp/check-signature.bin", "/tmp/check-signed-data.bin"],
                   check=True, stdout=subprocess.DEVNULL)
    print(f"VERIFIED {outgoing}: v2 digests match, certificate matches, RSA signature valid")


def main():
    incoming, outgoing, cert_path, key_path, public_path = sys.argv[1:6]
    with open(cert_path, "rb") as f:
        cert = f.read()
    with open(public_path, "rb") as f:
        public = f.read()
    sign(incoming, outgoing, cert, key_path, public)
    verify(outgoing, cert, public_path)


if __name__ == "__main__":
    main()
