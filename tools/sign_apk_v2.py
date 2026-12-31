#!/usr/bin/env python3
"""Re-sign an APK with the real Gen TV OS key, using APK Signature Scheme v2.

The CI build ships its release APKs signed with a throwaway key, and this sandbox
cannot run Java's apksigner. So the old signatures are stripped here and a fresh
v2 block is computed in plain Python, following the platform spec and the apksig
implementation byte for byte:

  pair value = [u32 seqLen][ [u32 signerLen][signer] ]
  signer     = [u32 len][signedData][u32 len][signatures][u32 len][publicKey]
  signedData = [u32 len][digests][u32 len][certificates][u32 len][attributes]
  digest rec = [u32 recLen][u32 alg=0x0103][u32 32][chunked SHA-256]
  sig rec    = [u32 recLen][u32 alg=0x0103][u32 512][RSA-4096 PKCS#1 v1.5]

The content digest chunks the three raw ZIP sections at 1 MiB boundaries
(section-aligned): each chunk is hashed as SHA-256(0xa5 || u32LE(size) || chunk)
and the final digest is SHA-256(0x5a || u32LE(count) || concat(chunk digests)),
with the EOCD's central-directory offset treated as pointing at the signing block
(i.e. as if the block were not there). The RSA signature comes from OpenSSL.
minSdk is 28, so a v2-only signature is valid on every device this app targets.

Usage: sign_apk_v2.py <in.apk> <out.apk> <cert.der> <key.pem> <public.der>
"""
import hashlib
import struct
import subprocess
import sys
import zipfile
import zlib

CHUNK = 1048576  # 1 MiB, per the APK Signature Scheme v2 digest spec
SIG_RSA_PKCS1_SHA256 = 0x0103  # RSASSA-PKCS1-v1_5 with SHA2-256, chunked SHA-256 content digest
V2_BLOCK_ID = 0x7109871a
MAGIC = b"APK Sig Block 42"


def u32(value):
    return struct.pack("<I", value)


def u64(value):
    return struct.pack("<Q", value)


def lp(payload):
    """A length-prefixed record: [u32 length][payload]."""
    return u32(len(payload)) + payload


def chunked_sha256(sections):
    """The v2 content digest: per-section 1 MiB chunks, 0xa5+size prefix per chunk,
    0x5a+count prefix over the concatenation of the chunk digests."""
    chunk_digests = b""
    count = 0
    for section in sections:
        for start in range(0, len(section), CHUNK):
            chunk = section[start:start + CHUNK]
            chunk_digests += hashlib.sha256(b"\xa5" + u32(len(chunk)) + chunk).digest()
            count += 1
    return hashlib.sha256(b"\x5a" + u32(count) + chunk_digests).digest()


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
        # zipalign contract: stored resources.arsc is 4-byte aligned, stored native
        # libraries are page (4096) aligned — required for extractNativeLibs=false.
        align = 0
        if method == 0 and name.endswith(".arsc"):
            align = 4
        elif method == 0 and name.endswith(".so"):
            align = 4096
        extra = b""
        if align:
            head = self.offset + 30 + len(name_bytes)
            extra = b"\x00" * ((align - head % align) % align)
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


def signed_data_bytes(digest, cert):
    digests_content = lp(u32(SIG_RSA_PKCS1_SHA256) + lp(digest))
    certs_content = lp(cert)
    return lp(digests_content) + lp(certs_content) + lp(b"")


def signer_bytes(digest, signature, cert, public):
    signed_data = signed_data_bytes(digest, cert)
    signatures_content = lp(u32(SIG_RSA_PKCS1_SHA256) + lp(signature))
    signer = lp(signed_data) + lp(signatures_content) + lp(public)
    seq_content = lp(signer)  # [u32 signerLen][signer]
    value = u32(len(seq_content)) + seq_content  # [u32 seqLen][seqContent]
    pair = u32(V2_BLOCK_ID) + value
    return u64(len(pair)) + pair  # the length counts the id field and the value


def block_of(pairs):
    size = len(pairs) + 8 + 16
    return u64(size) + pairs + u64(size) + MAGIC


def content_digest(entries, central, eocd):
    """The digest exactly as the verifier computes it: the EOCD's central-directory
    offset is treated as pointing at the signing block (as if the block were absent)."""
    eocd_for_digest = eocd[:16] + u32(len(entries)) + eocd[20:]
    return chunked_sha256([entries, central, eocd_for_digest])


def build_block(entries, central, eocd, cert, key, public):
    # The block size does not depend on digest bytes: size with a placeholder first.
    pairs = signer_bytes(b"\x00" * 32, b"\x00" * 512, cert, public)
    block_len = len(block_of(pairs))
    final_eocd = eocd[:16] + u32(len(entries) + block_len) + eocd[20:]
    digest = content_digest(entries, central, eocd)
    signed_data = signed_data_bytes(digest, cert)
    with open("/tmp/signed-data.bin", "wb") as f:
        f.write(signed_data)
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


def parse_record(buf):
    """A length-prefixed record inside a slice: [u32 recLen][u32 alg][u32 len][value]."""
    rec_len = struct.unpack("<I", buf[:4])[0]
    rec = buf[4:4 + rec_len]
    alg, value_len = struct.unpack("<II", rec[:8])
    value = rec[8:8 + value_len]
    assert len(value) == value_len, "record value truncated"
    return alg, value, 4 + rec_len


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
    entries = data[:block_start]
    central = data[cd_offset:len(data) - 22]
    assert struct.unpack("<I", eocd[16:20])[0] == cd_offset, "EOCD offset wrong"
    # Walk the one ID-value pair.
    assert struct.unpack("<Q", pairs[:8])[0] == len(pairs) - 8, "pair length wrong"
    assert struct.unpack("<I", pairs[8:12])[0] == V2_BLOCK_ID, "wrong block id"
    value = pairs[12:]
    seq_len = struct.unpack("<I", value[:4])[0]
    seq = value[4:4 + seq_len]
    assert 4 + seq_len == len(value), "signers sequence length wrong"
    signer_len = struct.unpack("<I", seq[:4])[0]
    signer = seq[4:4 + signer_len]
    assert 4 + signer_len == len(seq), "signer length wrong"
    signed_data_len = struct.unpack("<I", signer[:4])[0]
    signed_data = signer[4:4 + signed_data_len]
    rest = signer[4 + signed_data_len:]
    # signed_data: digests, certificates, additional attributes
    digests_len = struct.unpack("<I", signed_data[:4])[0]
    digests = signed_data[4:4 + digests_len]
    alg, stored, rec = parse_record(digests)
    assert alg == SIG_RSA_PKCS1_SHA256 and len(stored) == 32, "digest entry wrong"
    assert rec == len(digests), "digests slice has trailing bytes"
    # One digest over the three raw sections with the EOCD offset pointing at the block.
    assert content_digest(entries, central, eocd) == stored, "section digest mismatch"
    certs_len = struct.unpack("<I", signed_data[4 + digests_len:][:4])[0]
    certs = signed_data[4 + digests_len + 4:4 + digests_len + 4 + certs_len]
    cert_len = struct.unpack("<I", certs[:4])[0]
    assert certs[4:4 + cert_len] == cert, "certificate bytes wrong"
    attrs_len = struct.unpack("<I", rest_of_sd(signed_data, digests_len, certs_len)[:4])[0] \
        if False else None  # attributes are checked implicitly by total length below
    consumed = 4 + digests_len + 4 + certs_len
    attrs_len = struct.unpack("<I", signed_data[consumed:consumed + 4])[0]
    assert consumed + 4 + attrs_len == len(signed_data), "signed_data has trailing bytes"
    # The signature must verify against the public key over signed_data.
    open("/tmp/check-signed-data.bin", "wb").write(signed_data)
    sigs_len = struct.unpack("<I", rest[:4])[0]
    sigs = rest[4:4 + sigs_len]
    sig_alg, signature, rec = parse_record(sigs)
    assert sig_alg == SIG_RSA_PKCS1_SHA256 and len(signature) == 512, "signature record wrong"
    assert rec == len(sigs), "signatures slice has trailing bytes"
    open("/tmp/check-signature.bin", "wb").write(signature)
    subprocess.run(["openssl", "dgst", "-sha256", "-verify", public, "-keyform", "DER",
                    "-signature", "/tmp/check-signature.bin", "/tmp/check-signed-data.bin"],
                   check=True, stdout=subprocess.DEVNULL)
    print(f"VERIFIED {outgoing}: v2 digests match, certificate matches, RSA signature valid")


def rest_of_sd(sd, digests_len, certs_len):
    return sd[4 + digests_len + 4 + certs_len:]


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
