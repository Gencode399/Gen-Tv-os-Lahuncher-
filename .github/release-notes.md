# Gen TV OS 0.2.5

The repair round: Gen Cast gets its own place, the companion link joins the core, and the
phone carries the TV's settings — with the design the emulator screenshots demanded.

## Gen Cast has a place now

Cast used to hide in a long-press menu. The dock has a **Gen Cast** tab: the paired TV, what
it is playing right now (Now Playing, straight from the ecosystem core), play/pause and stop
for the cast, cast by address, cast from Continue Watching, and the recent casts to send
again. The detail page grew a visible Gen Cast button too. The TV answers with a new
`/gen/cast/stop` — casting stops in the same second on both screens.

## The system, repaired

The phone link (discovery, pairing, cast) is a **Gen OS Core service** now: a failed bind is
restarted by Core instead of staying silently dead until reboot. The phone no longer gives
up into a dead error screen while the core starts — it says "Starting…" and lands home by
itself. The updater picks the APK of its own flavor, so a phone is never offered the TV's
package. The remote gained play/pause and volume.

## The TV's settings, on the phone

Profiles (switch, PIN gate, create), Appearance (theme, text size, motion, reduce motion),
the full language menu, and software updates — all reading and writing the same shared
preferences the TV uses, because both devices run the same core.

## The design, as drawn

The emulator told the truth: rows shrank to their labels and the tab pill was a crowded
corner. Holder rows own the full width now, and every dock tab carries its slot — Home,
Gen Cast, TV, Library spread evenly, Search its round lens beside them.

## Assets

- `gen-tv-os-0.2.5.apk` — Android TV, signed with the Gen release key (SHA-256 certificate
  `ffeae825f0134bee7eff4cda3c8df6b579b4cb3968cde459b5d267b516829be8`)
- `gen-tv-os-phone-0.2.5.apk` — the phone companion
