#!/bin/bash
# Smoke-test the phone companion on an Android phone emulator: tools/phone.sh <debug apk> <folder>
set -u
APK=$1 OUT=$2 P=tv.gen.os.phone
mkdir -p "$OUT"
adb() { timeout "${T:-25}" "$(type -P adb)" "$@" < /dev/null; }
T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
adb shell am start -n "$P/.PhoneActivity" || exit 1
sleep 15
adb exec-out screencap -p > "$OUT/phone.png" || exit 1
ok=1
for i in 1 2 3 4 5; do
  adb shell uiautomator dump /sdcard/phone.xml >/dev/null 2>&1 || true
  if adb exec-out cat /sdcard/phone.xml > "$OUT/phone.xml" 2>/dev/null && grep -q 'Gen TV OS' "$OUT/phone.xml"; then ok=0; break; fi
  sleep 3
done
adb logcat -d > "$OUT/logcat.txt"
if grep -qE 'FATAL EXCEPTION.*tv\.gen\.os\.phone|Process: tv\.gen\.os\.phone' "$OUT/logcat.txt"; then
  echo 'MISSING: phone process crashed'
  exit 1
fi
if [ "$ok" -ne 0 ]; then
  echo 'MISSING: Gen TV OS phone screen'
  exit 1
fi
# Open Cinema and return; this catches missing shared resources and player dependencies early.
coord=$(python3 - "$OUT/phone.xml" <<'PY'
import sys, xml.etree.ElementTree as X
for n in X.parse(sys.argv[1]).iter('node'):
    if n.get('text') == 'Gen Sinema' or n.get('content-desc') == 'Gen Sinema':
        a,b,c,d=map(int,__import__('re').findall(r'-?\d+',n.get('bounds')))
        print((a+c)//2,(b+d)//2)
        break
PY
)
if [ -n "$coord" ]; then
  adb shell input tap $coord || exit 1
  sleep 4
  adb exec-out screencap -p > "$OUT/cinema.png" || exit 1
fi
adb logcat -d > "$OUT/logcat.txt"
if grep -qE 'FATAL EXCEPTION.*tv\.gen\.os\.phone|Process: tv\.gen\.os\.phone' "$OUT/logcat.txt"; then exit 1; fi
exit 0
