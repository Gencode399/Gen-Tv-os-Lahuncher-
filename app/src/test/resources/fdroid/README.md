# Local signed-JAR fixtures

These tiny JARs were generated for Gen TV OS tests with new self-signed test certificates and OpenSSL. They are not F-Droid repository artifacts and contain no third-party payload or private key. The modern test certificate SHA-256 is `0693f51aecd0af085778e36b96408ac9e358e1f8fb81ff416e0ffb914898b8ba`; the separate legacy test certificate SHA-256 is `878b2fbe8c4c6105e39658242371831836ec40ea1ebbea92c9088bb64bfe1490`. Tests inject them only into the internal verifier. Production always uses F-Droid's pinned repository fingerprint.

- `valid-signer-index.jar`: one `signer-index.json` payload and a SHA-256 JAR signature with authenticated PKCS#7 attributes.
- `valid-attributes-signer-index.jar`: the same signed payload in payload-first (apksigner-style) ZIP order.
- `legacy-signer-index.jar`: the same payload with the SHA1/SHA1withRSA format that fdroidserver deliberately uses for `signer-index.jar`. It has no trusted RFC3161 timestamp, so the local JDK 21 treats its SHA1 signature as unsigned; Android libcore accepts the legacy format. This fixture is accepted only by the legacy signer-index policy, never by the modern entry policy. Positive SHA1 verification is exercised by the Android TV tours; JVM tests cover the modern rejection and legacy negative cases.
- `tampered-signer-index.jar`: the payload changed after signing; verification must fail.
- `extra-payload-signer-index.jar`: an additional unsigned payload; verification must fail even though the original signed entry remains intact.

Modern `entry.jar` verification rejects SHA1 and MD5 digest attributes. The separate legacy signer-index format permits only SHA1 or SHA-256 digest attributes, and still requires Java signature verification through EOF, exactly one payload and signer, one pinned X.509 certificate, and no additional payload. MD5, unknown digests, wrong certificates, unsigned entries and tampering fail closed.
