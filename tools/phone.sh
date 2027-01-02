#!/bin/bash
# Smoke-test the rebuilt phone companion on an Android phone emulator: tools/phone.sh <debug apk> <folder>
set -u
APK=$1 OUT=$2 P=tv.gen.os.phone
mkdir -p "$OUT"
adb() { timeout "${T:-25}" "$(type -P adb)" "$@" < /dev/null; }

# Never accept a stale hierarchy when uiautomator could not write a fresh one.
dump() {
  adb shell rm -f /sdcard/phone.xml >/dev/null 2>&1 || true
  adb shell uiautomator dump /sdcard/phone.xml >/dev/null 2>&1 || return 1
  adb exec-out cat /sdcard/phone.xml > "$OUT/phone.xml"
}

find_coord() {
  python3 - "$OUT/phone.xml" "$1" <<'PY'
import re
import sys
import xml.etree.ElementTree as X
mode = sys.argv[2]
names = {
    'home': ('Home', 'Ana Sayfa'),
    'cast': ('Gen Cast',),
    'gen': ('Gen TV', 'TV', 'Televizyon'),
    'library': ('Library', 'Kütüphane'),
    'studio': ('AI Studio',),
    'search': ('Search', 'Ara'),
    'direct': ('Add a stream', 'Video ekle'),
    'back': ('Back', 'Geri'),
    'cinema': ('Gen Cinema', 'Gen Sinema'),
    'url': ('Film or HLS/DASH address', 'Film veya HLS/DASH adresi'),
    'play': ('Play', 'Oynat'),
    'rewind': ('Rewind 10 seconds', '10 saniye geri'),
    'person': ('Your account', 'Hesabın'),
    'scan': ('Scan TV code', 'TV kodunu tara'),
}[mode]
for node in X.parse(sys.argv[1]).iter('node'):
    values = (node.get('text'), node.get('content-desc'))
    if any(value in names for value in values):
        a, b, c, d = map(int, re.findall(r'-?\d+', node.get('bounds')))
        print((a + c) // 2, (b + d) // 2)
        break
PY
}

tap() {
  coord=$(find_coord "$1")
  if [ -z "$coord" ]; then
    echo "MISSING: $1 control"
    return 1
  fi
  adb shell input tap $coord
}

crash_check() {
  adb logcat -d > "$OUT/logcat.txt" || exit 1
  if grep -qE 'FATAL EXCEPTION.*tv\.gen\.os\.phone|Process: tv\.gen\.os\.phone' "$OUT/logcat.txt"; then
    echo 'MISSING: phone process crashed'
    exit 1
  fi
}

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
adb shell dumpsys package "$P" > "$OUT/package.txt"
if grep -qE 'tv\.gen\.os\.HomeActivity|tv\.gen\.os\.store\.StoreInstallReceiver|REQUEST_INSTALL_PACKAGES' "$OUT/package.txt"; then
  echo 'MISSING: TV Store activity/receiver/install permission leaked into the phone package'
  exit 1
fi
adb shell am start -n "$P/.PhoneActivity" || exit 1
sleep 15
adb exec-out screencap -p > "$OUT/phone.png" || exit 1
ok=1
for i in 1 2 3 4 5; do
  if dump && grep -q 'Gen TV OS' "$OUT/phone.xml"; then ok=0; break; fi
  sleep 3
done
crash_check
if [ "$ok" -ne 0 ]; then
  echo 'MISSING: Gen TV OS phone screen'
  exit 1
fi

# The dock stays visible while each page is opened. The TV tab is the calm one:
# status, three plain actions, and the scan button that opens the camera code reader.
tap gen || exit 1
sleep 3
dump || { echo 'MISSING: TV hierarchy'; exit 1; }
grep -q 'Scan TV code' "$OUT/phone.xml" || { echo 'MISSING: scan TV code action'; exit 1; }
adb exec-out screencap -p > "$OUT/gen.png"

# The person page: the Tapback avatar account with its own scan section.
tap person || exit 1
sleep 3
dump || { echo 'MISSING: person hierarchy'; exit 1; }
grep -q 'Your name' "$OUT/phone.xml" || { echo 'MISSING: person name field'; exit 1; }
grep -q 'Scan TV code' "$OUT/phone.xml" || { echo 'MISSING: person scan section'; exit 1; }
grep -q 'New avatar' "$OUT/phone.xml" || { echo 'MISSING: person avatar action'; exit 1; }
adb exec-out screencap -p > "$OUT/person.png"
tap back || exit 1
sleep 2
dump || { echo 'MISSING: return from person'; exit 1; }
grep -q 'Scan TV code' "$OUT/phone.xml" || { echo 'MISSING: return to TV tab'; exit 1; }

# Gen Cast has its own place in the dock: the paired TV (or the way to pair one), what is
# playing there, and the films this phone can send. Unpaired on the emulator, so the pairing
# actions are what must be on screen.
tap cast || exit 1
sleep 3
dump || { echo 'MISSING: Gen Cast hierarchy'; exit 1; }
grep -q 'Gen Cast' "$OUT/phone.xml" || { echo 'MISSING: Gen Cast place'; exit 1; }
grep -q 'Scan TV code' "$OUT/phone.xml" || { echo 'MISSING: Gen Cast pairing action'; exit 1; }
adb exec-out screencap -p > "$OUT/cast.png"

# AI Studio lives in the dock too: connect any AI provider (address, model, key) and make
# widgets from a sentence and a picture of your own. Unconfigured on the emulator, so the
# provider fields and the invitation to connect are what must be on screen.
tap studio || exit 1
sleep 3
dump || { echo 'MISSING: AI Studio hierarchy'; exit 1; }
grep -q 'AI provider' "$OUT/phone.xml" || { echo 'MISSING: AI provider section'; exit 1; }
grep -q 'API address' "$OUT/phone.xml" || { echo 'MISSING: AI provider fields'; exit 1; }
adb exec-out screencap -p > "$OUT/studio.png"

tap library || exit 1
sleep 3
dump || { echo 'MISSING: Library hierarchy'; exit 1; }
grep -q 'Add a stream' "$OUT/phone.xml" || { echo 'MISSING: Add a stream action'; exit 1; }
adb exec-out screencap -p > "$OUT/library.png"

tap direct || exit 1
sleep 3
dump || { echo 'MISSING: direct stream hierarchy'; exit 1; }
grep -q 'Film or HLS/DASH address' "$OUT/phone.xml" || { echo 'MISSING: direct stream form'; exit 1; }
adb exec-out screencap -p > "$OUT/direct.png"
tap back || exit 1
sleep 2
dump || { echo 'MISSING: return from direct stream'; exit 1; }
grep -q 'Add a stream' "$OUT/phone.xml" || { echo 'MISSING: return to Library'; exit 1; }

# Open a real HLS stream and exercise the custom player controls.
tap direct || exit 1
sleep 2
dump || { echo 'MISSING: player setup hierarchy'; exit 1; }
grep -q 'Film or HLS/DASH address' "$OUT/phone.xml" || { echo 'MISSING: player address field'; exit 1; }
tap url || exit 1
STREAM='https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8'
for ((offset = 0; offset < ${#STREAM}; offset += 12)); do
  T=60 adb shell input text "${STREAM:offset:12}" || exit 1
  sleep 0.2
done
dump || { echo 'MISSING: entered URL hierarchy'; exit 1; }
cp "$OUT/phone.xml" "$OUT/url.xml"
grep -q 'bipbop_16x9_variant.m3u8' "$OUT/url.xml" || { echo 'MISSING: URL text'; exit 1; }
tap play || exit 1
sleep 12
dump || { echo 'MISSING: player hierarchy'; exit 1; }
adb logcat -d > "$OUT/player-logcat.txt" || true
grep -q 'Rewind 10 seconds' "$OUT/phone.xml" || { echo 'MISSING: player controls'; exit 1; }
grep -q 'Could not open film' "$OUT/phone.xml" && { echo 'MISSING: HLS playback'; exit 1; }
adb exec-out screencap -p > "$OUT/player.png" || exit 1
tap rewind || exit 1
sleep 1
tap back || exit 1
sleep 3
dump || { echo 'MISSING: return from player'; exit 1; }
grep -q 'Film or HLS/DASH address' "$OUT/phone.xml" || { echo 'MISSING: direct stream after player'; exit 1; }
tap back || exit 1
sleep 2
dump || { echo 'MISSING: return from player setup'; exit 1; }
grep -q 'Add a stream' "$OUT/phone.xml" || { echo 'MISSING: Library after player'; exit 1; }
crash_check

tap search || exit 1
sleep 3
dump || { echo 'MISSING: Search hierarchy'; exit 1; }
grep -q 'Shows, movies, and more' "$OUT/phone.xml" || { echo 'MISSING: media search'; exit 1; }
adb exec-out screencap -p > "$OUT/search.png"

tap home || exit 1
sleep 2
dump || { echo 'MISSING: return home'; exit 1; }
grep -q 'Home' "$OUT/phone.xml" || { echo 'MISSING: phone home'; exit 1; }
crash_check
exit 0
