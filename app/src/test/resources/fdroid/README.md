# Local signed-JAR fixtures

These tiny JARs were generated for Gen TV OS tests with a new self-signed test certificate and OpenSSL. They are not F-Droid repository artifacts and contain no third-party payload or private key. The certificate SHA-256 is `0693f51aecd0af085778e36b96408ac9e358e1f8fb81ff416e0ffb914898b8ba`; tests inject it only into the internal verifier. Production always uses F-Droid's pinned repository fingerprint.

- `valid-signer-index.jar`: one `signer-index.json` payload and a SHA-256 JAR signature with authenticated PKCS#7 attributes.
- `valid-attributes-signer-index.jar`: the same signed payload in payload-first (apksigner-style) ZIP order.
- `tampered-signer-index.jar`: the payload changed after signing; verification must fail.
- `extra-payload-signer-index.jar`: an additional unsigned payload; verification must fail even though the original signed entry remains intact.
