# Gen TV OS 0.2.4

The ecosystem round: the camera that starts itself, one core for everything the TV and the
phone share, and Color Balance — Apple's tvOS feature, ported whole.

## The phone camera, really working

The viewfinders never started: the pages built them but nobody opened the lens, and the
surface callback kept quiet about it. Now there is **one camera core** (`PhoneCameraCore`)
under the QR reader, the avatar camera and the color calibrator. The page and the preview
surface may start in either order — whichever is late brings the other up, so a black
viewfinder cannot happen again. Metering locks, frame delivery and still capture live there
once.

## Color Balance — the tvOS 14.5 feature, ported

Settings › Video and Audio › **Color Balance** on the TV. The TV shows a glowing area and
nine patches; the paired phone opens its measuring screen **by itself** (the ecosystem's
event push, the way Handoff arrives); the front lens is held to the screen and measures each
patch with the exposure and white-balance meters locked and a variance gate on every reading.
The TV computes the correction with least squares, shows the drawn beach scene with the
original and the balanced picture side by side, and **Use Balanced** applies it to Gen's own
output only — the television's settings are never touched.

## The ecosystem core

`Ecosystem` is the one place the TV and the phone meet: proximity announce (the UDP
broadcast, like Apple's BLE adverts), the owner-consented pair (already there), and the
missing move — **the instant push**. One long poll now carries every TV action to the phone
in the same second. New features join by posting one event and reading one state.

## A dock that pages

The TV dock is a window over every app: swipe it sideways or walk it with the arrows, and
the grid below follows. The phone's tab dock scrolls when the tabs overflow and glides the
chosen one to the middle. The empty states are honest now: no fake hero card, no try-page
demo removed beyond what the keyboard tool needs.

## Assets

- `gen-tv-os-0.2.4.apk` — Android TV, signed with the Gen release key (SHA-256 certificate
  `ffeae825f0134bee7eff4cda3c8df6b579b4cb3968cde459b5d267b516829be8`)
- `gen-tv-os-phone-0.2.4.apk` — the phone companion
