#!/usr/bin/env bash
# The release build's store must work on a real TV, not only the debug walk. This runs the
# release APK itself on the same emulator after the tour, opens the store exactly as the
# Control Center does, and requires a non-empty verified catalog — fatal otherwise.
set -u
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
APK="${1:-app-tv-release.apk}"
LOG="${2:-release-smoke.log}"
{
  echo "== install $APK (update over the debug walk keeps setupDone and the profile) =="
  "$ADB" install -r "$APK" || { echo "MISSING: release APK did not install"; exit 1; }
  "$ADB" shell am force-stop tv.gen.os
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
