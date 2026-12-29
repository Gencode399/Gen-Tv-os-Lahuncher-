# Gen TV OS

A tvOS 27-style home screen for Android TV (Android 9 and above): Liquid Glass interface, fluid animations, Control Center, folders, app switcher, profiles, phone-based setup, and **Gen Cinema**.

## Promo film

[![Frames from the Gen TV OS promo film](design/film/preview.webp)](https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/releases/tag/film-1)

60 seconds, 4K, 60 frames per second. **[Watch and download](https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/releases/tag/film-1)**

Every frame on screen was captured frame by frame from the running app. The models were made with Sculta, the light and glass with our own renderer (`film/render`), and the music with Python. The films on screen are Blender Foundation's open movies (CC BY); the list is on the release page.

## Structure

| Part | Language | Location |
| --- | --- | --- |
| Interface, settings, setup, cinema | Kotlin | `app/src/main/java/tv/gen/os` |
| Accessibility service, pairing server, PIN and account encryption | Java | `.../os/system` |
| QR code, color extraction, typo-tolerant search | Rust | `native/rust` |
| Glass rendering (below) | C++, Kotlin, AGSL | `native/cpp`, `.../os/glass` |
| Sealed JavaScript room for Nuvio resource addons | C++ (QuickJS-ng) | `native/cpp/script.cpp` |
| Icon, sound, and language generation | Python | `tools` |

The interface doesn't use Compose or a ready-made glass library. AndroidX supplies lists and Media3 video playback; OkHttp is used only for the strict F-Droid HTTPS transport, and Gson streams the large signed index without loading it into one object.

## Liquid Glass engine

Quality only determines the appearance, and all four can be selected on every TV. Who computes the glass is a separate decision:

| Engine | How | Where |
| --- | --- | --- |
| Shader | Every pixel, every frame (AGSL) | Android 13 and above, if the GPU can keep up |
| Mesh | Warped points on a small image | Android 10 and above, weak chips |
| CPU | Same optics, C++ | Android 9 |

If frames keep lagging, it first switches to a lighter engine; your chosen appearance doesn't change. Only in **Auto** quality, if that's still not enough, the appearance is simplified by one step.

## Permissions in one go

The TV's own **Settings > Permissions** flow connects to the TV's ADB service over `127.0.0.1:5555`. The phone companion can apply the same protected settings by connecting to the TV's network ADB service with its own client; the TV only approves the phone's key request. Protected settings, default home screen, accessibility service, keyboard, Do Not Disturb, Gen Dream, and installing updates are configured through these paths. On TVs that only offer debugging via cable or TLS pairing, the phone's network ADB path can't be used; the manual steps on the TV can be used. TLS wireless pairing is not supported.

## Phone companion

The same Gen OS Core, Gen Cinema sources, Media3 player, and Liquid Glass engines exist in both APKs: `app-tv-*.apk` for the TV, `app-phone-*.apk` for the phone. The companion is rebuilt around Apple TV iPhone-style **Home**, **Gen TV**, **Library**, and **Search** tabs, with poster rows, title/episode details, and touch player controls. **Library** and **Search** use the same Stremio, Nuvio, Jellyfin, Emby, and Plex account synchronization as the TV. All four destinations, including Search, live in one floating Liquid dock; the phone has no Store or APK installation destination. Large lists are created only for the visible window, and frame pacing adapts glass cost while scrolling or animating without keeping the renderer awake at idle. While the phone and TV are on the same local network, select **Find TV** on the phone; accept the Glass confirmation window on the TV. Discovery and commands stay on the local network; account passwords are never sent to the companion.

The phone can open Gen Cinema, play a direct HLS/DASH or movie address, use the TV remote, and do the ADB setup through its own connection. The confirmation window on the TV also opens over other apps via the accessibility service; if the service is off, it falls back to Gen TV OS's own window. Network ADB and the TV's key approval are required; TLS wireless pairing is not supported in this beta.

## Gen Store

The TV includes an original **Gen Store** backed only by the official F-Droid repository. Monthly picks are deterministic local ordering over the verified catalog, using month/category affinity, update freshness, and metadata quality; there is no recommendation server, GitHub repository search, or hand-picked offline substitute. Search and category filters run locally against the same snapshot.

The store downloads the signed `entry.jar`, pins F-Droid's repository certificate, and checks the full `index-v2.json` size and SHA-256 before parsing it as a bounded stream. A previous verified snapshot can be used for offline browsing/search, but an unverified or malformed download never replaces it. Artwork and every redirect stay on the canonical F-Droid HTTPS origin; the transport connects only to public DNS answers while retaining normal TLS host verification.

Installation requires a compatible stable APK without F-Droid's exact `KnownVuln` marker and respects `preferredSigner`. The index reader makes two bounded streaming passes (metadata, then versions), so signer selection is independent of JSON order and does not retain a capped signer map; a null preference means no signer restriction. Every install freshly re-reads the signed entry and `signer-index.jar`; a search/result object or stale signer cache is never an installation trust anchor. When the non-exhaustive legacy signer map publishes the package, its signer must agree with the package index; an absent entry does not override the authenticated index-v2 signer. Modern `entry.jar` verification rejects SHA1/MD5 digests. F-Droid's fdroidserver deliberately uses the legacy SHA1withRSA format for `signer-index.jar`, so that separate format permits only SHA1/SHA-256 JAR digests and still requires signature verification through EOF, one pinned certificate, exactly one payload, and no MD5, unknown digest, unsigned entry or extra payload. Downloaded bytes are checked again for exact file name, size, and SHA-256, then Android reads the APK to recheck its package, version, and signing certificate before a package-installer session is created. Android always asks for the user's approval. The phone companion does not include Gen Store or APK installation.

## Procedural profile avatars

**Settings > Profiles > current profile > 3D avatar** opens an original procedural avatar studio. Hairstyle, colors, outfit, glasses, and background are built from Gen's own mesh and Canvas drawing code; no Snoopy, Memoji, camera, photo, face scan, or other biometric input is used. Only seven anonymous style indices are saved in the profile JSON. The hardware preview renders only while visible and respects Reduce motion; profile badges use a lightweight Canvas thumbnail.

## Keyboard

Gen Keyboard is a Liquid Glass on-screen keyboard usable in all apps (**Settings > General > Keyboard**). It doesn't store what you type.

## Building

Requirements: JDK 21, Android SDK 36, NDK 29.0.14206865, CMake, and Rust.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
./gradlew :app:assembleTvDebug :app:assemblePhoneDebug
adb install app/build/outputs/apk/tv/debug/app-tv-debug.apk
adb install app/build/outputs/apk/phone/debug/app-phone-debug.apk
```

On every push, GitHub Actions runs tests, builds the TV and phone APKs; navigates the screens with a remote on Android TV 9 and 14 emulators, with a finger on an Android 14 phone emulator, and with a phone companion smoke test, recording screenshots. The APKs are in the run's **Artifacts** section (`gen-tv-os-debug`, `gen-tv-os-phone-debug`).

## Customization

| Area | Options |
| --- | --- |
| Appearance | Light, dark, or auto theme; font size; motion style (calm, fluid, playful) |
| Liquid Glass | Opacity, fog, refraction, edge light, quality |
| Subtitles | Four preset styles; font, size, color, background |
| Icons | Colored, dark, translucent, monochrome; corner radius, names, focus effect and size |
| Wallpaper | 12 scenes; hourly, daily, or daylight-based changes; blur, dimming |
| Home Screen | Folders, column count, Dock glass, clock, hidden apps |
| Gen Dream | Scene selection, original dog animation, mixed order, clock and place name |

The most used ones are in Control Center's **Appearance** tab. Pressing the Home key twice opens the app switcher. Since Android doesn't give home screens apps' screenshots, cards use the app's own artwork.

## Wallpapers

The images were generated with AI for this project, then upscaled to 7680 x 4320 with Real-ESRGAN (`tools/upscale.py`, `wallpapers.yml`). The home screen uses the 4K copy. On devices that render the interface at 4K, Gen Dream flies into the 8K image. Sources are in `design/wallpapers`, results in `app/src/main/assets/wallpapers`.

## Gen Dream and Projectivy plugins

**Gen Dream** is the project's own fullscreen Android screen saver, available from **Settings > Gen Dream**. It can use Gen's scenes or an installed Projectivy Launcher **Wallpaper Provider** (API v1). **Screensaver style** also offers an original golden-dog animation drawn entirely with Android Canvas primitives: it works offline, uses no third-party character or media assets, and respects Reduce motion. Provider lists are read through the official AIDL contract, and a provider's own settings activity opens in its package. Image, drawable, color, and the first frame of an animated drawable are supported; video and Lottie renderers are not included yet. A failed or empty provider response falls back to Gen's scenes.

While Gen Dream is active it also accepts the Projectivy update action for the selected provider, with a provider-ID check and a short refresh limit. A provider that addresses that broadcast only to Projectivy does not deliver it to Gen; in that case the provider's `itemsCacheDurationMillis` remains the refresh mechanism. Cache refreshes and failure retries use monotonic time with a one-minute minimum; update broadcasts have a separate throttle. Returning from a provider's settings activity requests a fresh list. Saved provider and icon-pack choices are validated off the UI thread when their screens or Gen Dream resume. Package changes invalidate cached artwork and refresh provider metadata; removing a provider or icon pack clears its saved selection.

Installed Android/Projectivy **icon packs** can be selected under **Settings > Icons > Icon pack**. Gen reads the pack's `appfilter.xml` and drawables on the device; it does not bundle third-party artwork. Apps without a matching mapping keep their own icons.

## Touch screen

Remote and finger are supported at the same time; the focus highlight appears or hides depending on which was used last.

| Gesture | Function |
| --- | --- |
| Tap | Open |
| Long press | App menu (move, hide, info) |
| Swipe up or sideways | Apps, settings, posters |
| Swipe down from the top edge | Control Center |
| Swipe in from the side edge or glass back button | Back |
| Single tap in the player | Controls; seek by tapping the bar |
| Double tap right, left, or center in the player | 10 seconds forward, back, or pause |

The TV interface is always landscape and centered on screens other than 16:9. The phone companion, on the other hand, uses separate, larger buttons and scrollable cards for touch; installing the TV APK on a phone doesn't replace the companion.

## Releasing

In-app updates require every release to be signed with the same key. The key is generated once and **never** committed to the repository:

```sh
keytool -genkeypair -keystore gen.jks -alias gentv -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 gen.jks
```

1. In GitHub, under **Settings > Secrets and variables > Actions**, add `GEN_KEYSTORE_BASE64` (the output above) and `GEN_KEYSTORE_PASSWORD`.
2. Back up the `gen.jks` file. If it's lost, installed apps can never be updated again.
3. `git tag v0.1.0 && git push origin v0.1.0` publishes the signed TV and phone APKs.

Tags containing `-` (`v0.1.0-beta.1`) publish a **pre-release** signed with a temporary key, without requiring the key. In-app updates don't see pre-releases; the old one must be removed before installing a new one. Pre-releases include separate files for TV and phone. Re-running an existing beta tag replaces its same-named APK assets only after build, TV tours, and phone smoke tests pass.

## Languages

81 languages can be selected. English and Turkish are complete; both languages are also complete in the phone companion. In German, Arabic, Chinese, French, Spanish, Italian, Japanese, Korean, Portuguese, and Russian, the menus are translated and some long descriptions are in English. In other languages, only terms taken from Android's own translations exist; the rest, including the new companion texts, appears in English. To add one, edit `tools/strings.<dil>.tsv` and run `tools/i18n.py`.

In Arabic, Persian, Hebrew, and Urdu the layout is mirrored right-to-left. The on-screen keyboard includes Latin, Cyrillic, Greek, Arabic, and Hebrew letters; for other scripts, use a phone or a real keyboard.

## Android's limits

- Opening Control Center over other apps requires the accessibility permission. Some TVs don't forward the Home key to apps; in that case, the Back key can be selected from settings.
- Wi-Fi, display, and Bluetooth settings open the TV's own screens. Android closes these to normal apps.
- On most TVs the factory home screen has higher priority, and the Home key opens it even if Gen TV OS is selected. Gen TV OS detects this; if the accessibility permission is granted, it redirects the key to itself (**Settings > General**).

## Gen Cinema

It's a player for your own accounts and addons; it contains no video sources. A Stremio account is connected via QR from Stremio's own page. Addons that speak the Stremio protocol are added by address. Only direct links are played; torrents are not supported.

`cinema/Stream.kt` looks at what's behind the address before playing (HLS, DASH, file), because many servers put their playlists behind extension-less addresses. The headers, user agent, and server cookies provided by the addon are passed to the player. If a source doesn't start, the next one is tried from the same place. The player (`PlayerPage.kt`, `PlayerParts.kt`) follows tvOS 27's layout; the glass over the film looks at small copies of the image.

A **Nuvio** account is connected via QR from Nuvio's own page; the official server's open protocol is used, no code was copied. When a profile in the account is selected, addons, resource addons, library, and resume points come along; what's watched here is written back to the account. Resource addons (JavaScript) run in a room with no file system or system access and can't reach addresses on the home network. CloudStream (`.cs3`) repositories are not supported.

**Plex, Jellyfin, and Emby** bring the movies, series, and resume points from your own server. Plex is approved on Plex's own page. Jellyfin is discovered automatically on the home network and connected with a Quick Connect code; Emby wants an address, name, and password. The form is served from the TV on the local network over unencrypted HTTP; the TV doesn't store the password, it only keeps the key the server gave it, encrypted. On a movie's page, servers, addons, and resource addons appear together.

## Gen OS Core

`core/Core.kt` recognizes all parts of the system (glass and motion, settings, profiles, sound, apps, permissions, network, visuals, accounts) as services. Rust determines the order (`native/rust/src/kernel.rs`); what's needed for the first frame starts immediately, the rest in the background. A stopped service is retried, and when memory runs low, it's asked back from all of them. **Settings > General > Gen OS Core** shows the status.

Rust runs the animations (`motion.rs`): Kotlin provides everything that moves, every frame, in a single call from shared memory. The lightweight glass engine's mesh is computed by C++ (`native/cpp/net.cpp`).

### Memory and optimization

`core/Boost.kt` is the core's memory and speed part, without a separate **Gen Boost** screen. Cleaning and device tuning run automatically inside the Gen OS Core; appearance and animations are shared on the Rust/C++ side.

- When memory runs low, Gen's cache is cleaned and unused background apps are stopped as far as Android allows. The app on screen, playing music, keyboards, VPNs, accessibility services, and the "Never close" list are protected.
- Automatic quality and optimization are applied according to the device's processor and memory class. On Android 14 and later, if there's no permission to close others, the core only cleans its own memory.
- There is no separate Boost menu; the status is monitored inside **Settings > General > Gen OS Core**.

## Restrictions

The first profile is the device owner. If it has a PIN, other profiles can block apps and a profile can be made a child profile: there, Gen Cinema doesn't exist and Settings asks for a PIN. Restrictions apply inside Gen TV OS; another app can still open the blocked app.

## Acknowledgements

Inter (SIL OFL 1.1), Phosphor Icons (MIT), QuickJS-ng (MIT), cheerio (MIT), crypto-js (MIT), Android Open Source Project translations, via LineageOS (Apache 2.0), AndroidX Media3, OkHttp and Gson (Apache 2.0). Real-ESRGAN (BSD 3-Clause) and ncnn (BSD 3-Clause) were used to upscale the wallpapers. License texts: `third_party`.

Not affiliated with Apple. tvOS is a trademark of Apple Inc.
