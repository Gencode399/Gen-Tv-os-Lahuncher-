#!/usr/bin/env bash
# The release build's store must work on a real TV, not only the debug walk. This runs the
# release APK itself on the same emulator after the tour, opens the store exactly as the
# Control Center does, and requires a non-empty verified catalog — fatal otherwise.
set -u
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
APK="${1:-app-tv-release.apk}"
LOG="${2:-release-smoke.log}"
{
  # The walk installed the debug-signed APK; the release APK is test-signed, so the data
  # cannot survive the signature change. A clean install still opens the store during
  # setup: HomeActivity lets the store route through before setup is done.
  "$ADB" uninstall tv.gen.os > /dev/null 2>&1 || true
  echo "== install $APK (clean, fresh install) =="
  "$ADB" install "$APK" || { echo "MISSING: release APK did not install"; exit 1; }
  "$ADB" logcat -c
  "$ADB" shell am start -n tv.gen.os/.HomeActivity --es tv.gen.os.GO store
  seen=""
  for i in $(seq 1 60); do
    sleep 3
    seen=$("$ADB" logcat -d -s GenStore:I 2>/dev/null | grep -E 'catalog=|catalog failed' | tail -2)
    [ -n "$seen" ] && break
  done
  echo "== GenStore logcat =="
  echo "$seen"
  case "$seen" in
    *catalog=[1-9]*) echo "RELEASE STORE OK"; exit 0 ;;
    *) echo "MISSING: release store catalog"; exit 1 ;;
  esac
} > "$LOG" 2>&1
status=$?
cat "$LOG"
exit "$status"
