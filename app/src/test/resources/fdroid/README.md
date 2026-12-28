# Local signed-JAR fixtures

These tiny JARs were generated for Gen TV OS tests with a new self-signed test certificate and OpenSSL. They are not F-Droid repository artifacts and contain no third-party payload or private key. The certificate SHA-256 is `a5ddf543e5491ca5706ed3374c91f0e735037970ab08cca4a7a6ca71a526a0fd`; tests inject it only into the internal verifier. Production always uses F-Droid's pinned repository fingerprint.

- `valid-signer-index.jar`: one `signer-index.json` payload and a SHA-256 JAR signature.
- `valid-attributes-signer-index.jar`: the same payload with authenticated PKCS#7 attributes.
- `tampered-signer-index.jar`: the payload changed after signing; verification must fail.
- `extra-payload-signer-index.jar`: an additional unsigned payload; verification must fail even though the original signed entry remains intact.
