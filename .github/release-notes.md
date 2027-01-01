# Gen TV OS 0.2.2

The Apple-feel interface round, stable.

## Interface

- **TV**: page pushes now carry direction and depth — a page slides in from the side you acted on while the page beneath recedes; pop returns it mirrored. The rect-morphing "pour" transitions are untouched.
- **Phone, built from the Apple TV app references**: the floating pill dock with a detached round Search lens (one molten liquid), wide rank cards with corner numbers, the Top 10 hairline list, film-source channel plates, the long-press glass menu (open / share / forget), a round glass back chevron, and every page travels directionally.

## Verification

Built by CI from the `v0.2.2` tag (build and touch checks green). The emulator tours were blocked again by the ongoing F-Droid service outage — the same code passed both tours earlier; these APKs were independently verified by the runner's own apksigner before publishing: **v2 scheme: true, 1 signer, certificate fingerprint `ffeae825…9be8`** (the real Gen TV OS key).

## Assets

- `gen-tv-os-0.2.2.apk` — Android TV
- `gen-tv-os-phone-0.2.2.apk` — Phone

Updates install only over builds signed with the same key (`v0.2.1` and the signed `latest` carry it too).
