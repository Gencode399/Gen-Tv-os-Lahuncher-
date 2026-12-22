#!/bin/bash
# Walks through the launcher on a running emulator and saves screenshots: tools/tour.sh <apk> <folder>
APK=$1 OUT=$2 P=tv.gen.os
mkdir -p "$OUT"
set -x
# A stuck device command must not stop the whole tour.
adb() { timeout "${T:-15}" "$(type -P adb)" "$@" < /dev/null; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.5; done; }
go() { adb shell am start -n $P/.HomeActivity --es $P.GO "$1" >/dev/null; }
U=19 D=20 L=21 R=22 OK=23 BACK=4

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
adb shell cmd package set-home-activity $P/.HomeActivity
adb shell am start -n $P/.HomeActivity
shot 01-hello 2
shot 02-hello-done 5
key $OK; shot 03-language
key $OK; shot 04-phone
key $OK; shot 05-keyboard
key $OK $OK; adb shell input text Gen; shot 06-typed 1
key 66; shot 07-network
key $OK; shot 08-homeapp
key $OK; shot 09-control
# The first run is covered; continue from a finished setup whatever happened above.
adb shell am force-stop $P
adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo \"<?xml version=\\\"1.0\\\" encoding=\\\"utf-8\\\" standalone=\\\"yes\\\"?><map><boolean name=\\\"setup.done\\\" value=\\\"true\\\" /></map>\" > shared_prefs/gen.xml'"
adb shell am start -n $P/.HomeActivity
shot 10-home 5
key $R $R; shot 11-home-focus
key $D; shot 12-home-row2
key $U $U; shot 13-pill
go control; shot 14-control 3
key $R; shot 15-control-focus 1
key $D $OK; shot 16-control-detail 2
key $BACK $BACK
go settings; shot 17-settings 3
key $D $D $D; shot 18-settings-focus 1
key $OK; shot 19-glass
key $OK; shot 20-quality
go settings/general; shot 21-general 3
go settings/accessibility; shot 22-access 3
go search; shot 23-search 3
go profiles; shot 24-profiles 3
key $BACK
go cinema; shot 25-cinema 12
key $R $R; shot 26-cinema-focus 4
key $D; shot 27-cinema-row2 4
key $OK; shot 28-detail 7
key $BACK
go "play:https://storage.googleapis.com/exoplayer-test-media-0/play.mp4"; shot 29-player 6
key $D; shot 30-tracks 2
# Control Center over another app, through the accessibility service.
adb shell settings put secure enabled_accessibility_services $P/$P.system.GenAccessibilityService
adb shell settings put secure accessibility_enabled 1
adb shell am start -a android.settings.SETTINGS >/dev/null
sleep 5
adb shell input keyevent --longpress 3; shot 31-global 3
adb shell dumpsys accessibility | grep -i gen > "$OUT/accessibility.txt"
adb shell dumpsys gfxinfo $P | head -30 > "$OUT/gfxinfo.txt"
adb shell dumpsys meminfo $P | head -40 > "$OUT/meminfo.txt"
adb logcat -d > "$OUT/logcat-full.txt"
grep -E "AndroidRuntime|FATAL|tv\.gen\.os|DEBUG  |GenGlass|gencore" "$OUT/logcat-full.txt" | tail -400 > "$OUT/logcat.txt"
rm "$OUT/logcat-full.txt"
! grep -q "FATAL EXCEPTION\|Fatal signal" "$OUT/logcat.txt"
