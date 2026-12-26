#!/bin/bash
# Smoke-test the phone companion on an Android phone emulator: tools/phone.sh <debug apk> <folder>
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
    'cinema': ('Gen Sinema', 'Gen Cinema'),
    'back': ('Geri', 'Back'),
}[mode]
for node in X.parse(sys.argv[1]).iter('node'):
    values = (node.get('text'), node.get('content-desc'))
    if any(value in names for value in values):
        a, b, c, d = map(int, re.findall(r'-?\d+', node.get('bounds')))
        print((a + c) // 2, (b + d) // 2)
        break
PY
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

# Open Cinema, then return home; this catches missing shared navigation and resources early.
coord=$(find_coord cinema)
if [ -z "$coord" ]; then
  echo 'MISSING: Gen Cinema button'
  exit 1
fi
adb shell input tap $coord || exit 1
sleep 4
adb exec-out screencap -p > "$OUT/cinema.png" || exit 1
dump || { echo 'MISSING: Cinema hierarchy'; exit 1; }
coord=$(find_coord back)
[ -n "$coord" ] || { echo 'MISSING: Cinema back button'; exit 1; }
adb shell input tap $coord || exit 1
sleep 3
dump || { echo 'MISSING: phone home hierarchy'; exit 1; }
grep -q 'Gen TV OS' "$OUT/phone.xml" || { echo 'MISSING: return to phone home'; exit 1; }
crash_check
exit 0
