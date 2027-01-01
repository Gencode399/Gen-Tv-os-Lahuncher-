# Gen TV OS 0.2.3

The Apple-ecosystem round: motion, continuity, and the face that starts it.

## Motion — Apple's springs, ported 1:1

The three SwiftUI springs (WWDC 2023 "Animate with springs") now run everywhere by their
published numbers: `.smooth` (0.5 s, no bounce) for pages returning home, `.snappy`
(0.5 s, 0.15) for pushes and touch feedback, `.bouncy` (0.5 s, 0.3) only where things
appear. Stage pushes carry direction and depth on them; every phone transition travels
the way you moved.

## Face scan that actually scans

The phone's camera pages were built but never told to begin — fixed. The avatar camera
now prefers the front lens, the platform face detector crops the region around the eyes
(confidence-thresholded), and a band of light sweeps the frame while it reads. The same
face still yields the same avatar.

## Continuity

- **Gen Cast**: the TV control in the phone player and the menu item hand the film to the
  television over the paired token channel; the TV's own cinema plays it.
- **Picture in Picture**: leaving the app while playing keeps the film in a corner.

## Key hygiene

No key is generated anywhere in the pipeline any more — the CI keytool step is gone;
release builds fall back to the platform's debug signature for the tours, and only the
release job's secrets sign with the real key.

## Assets

- `gen-tv-os-0.2.3.apk` — Android TV
- `gen-tv-os-phone-0.2.3.apk` — Phone

Verified by the runner's own apksigner before publishing (v2: true, 1 signer, certificate
fingerprint `ffeae825…9be8`), `versionName='0.2.3'` asserted with aapt2.
