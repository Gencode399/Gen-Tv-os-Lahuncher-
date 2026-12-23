#!/bin/bash
# Walks through the launcher on a running emulator and saves screenshots: tools/tour.sh <debug apk> <folder> [release apk]
APK=$1 OUT=$2 P=tv.gen.os
mkdir -p "$OUT"
set -x
# A stuck device command must not stop the whole tour.
adb() { timeout "${T:-15}" "$(type -P adb)" "$@" < /dev/null; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.5; done; }
go() { adb shell am start -n $P/.HomeActivity --es $P.GO "$1" >/dev/null; }
# Injected keys skip accessibility services and long presses, so hold a key on a real input device:
# the emulator's keyboard where root allows it, otherwise a virtual one made with Android's uinput tool.
press() {
  if [ -n "$DEV" ]; then
    adb shell "sendevent $DEV 1 $1 1; sendevent $DEV 0 0 0; sleep $2; sendevent $DEV 1 $1 0; sendevent $DEV 0 0 0"
    return
  fi
  local J='{"id":1,"command":"register","name":"Tour remote","vid":6353,"pid":43981,"bus":"usb","configuration":[{"type":100,"data":[1]},{"type":101,"data":[28,172]}]}
{"id":1,"command":"delay","duration":2000}
{"id":1,"command":"inject","events":[1,'$1',1,0,0,0]}
{"id":1,"command":"delay","duration":'$(($2 * 1000 + 80))'}
{"id":1,"command":"inject","events":[1,'$1',0,0,0,0]}
{"id":1,"command":"delay","duration":1000}'
  adb shell "echo $(echo "$J" | base64 -w0) | base64 -d > /data/local/tmp/press.json; uinput /data/local/tmp/press.json"
}
U=19 D=20 L=21 R=22 OK=23 BACK=4

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
if adb root | grep -qv "cannot run as root"; then
  sleep 4; T=60 adb wait-for-device
  DEV=$(adb shell getevent -lp | awk '/add device/{d=$4} /KEY_HOME /{print d; exit}' | tr -d '\r')
fi
adb shell cmd package set-home-activity $P/.HomeActivity
adb shell am start -n $P/.HomeActivity
shot 01-hello 2
shot 02-hello-done 5
key $OK; shot 03-language
key $OK; shot 04-phone
key $OK; shot 05-keyboard
adb shell input text Gen; shot 06-typed 1
key $D $D $D $D $OK; shot 07-network
key $OK; shot 08-homeapp
key $OK; shot 08b-homeapp-choice
# Leave Android's own chooser if one opened, then continue.
adb shell dumpsys window | grep -E 'mCurrentFocus' | grep -q $P || key $BACK
sleep 1; key $D $OK; shot 09-control
# The first run is covered; continue from a finished setup whatever happened above.
prefs() {
  local X=$(echo "<?xml version='1.0' encoding='utf-8' standalone='yes'?><map>$1</map>" | base64 -w0)
  adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo $X | base64 -d > shared_prefs/gen.xml'"
  adb shell am force-stop $P # After writing: Android restarts the home app at once.
  sleep 1
  adb shell am start -n $P/.HomeActivity
}
prefs '<boolean name="setup.done" value="true" />'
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
key $BACK $BACK $BACK $BACK
press 28 2; shot 29-menu 2
key $BACK
go "play:https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8"; shot 30-player 8
key $D; shot 31-tracks 2
key $BACK $BACK
prefs '<boolean name="setup.done" value="true" /><string name="language">tr</string>'
shot 32-turkish 5
go settings/general; shot 33-turkish-settings 3
go control; shot 34-turkish-control 3
prefs '<boolean name="setup.done" value="true" /><string name="language">ar</string>'
sleep 4; go settings; shot 35-arabic 3
go control; shot 35b-arabic-control 3
go search; shot 35c-arabic-search 3
key $BACK; shot 35d-arabic-home 3
key $L; shot 35e-arabic-home-left 1
go cinema; shot 35f-arabic-cinema 8
key $BACK
# Control Center over another app, through the accessibility service, with a real key hold.
adb shell settings put secure enabled_accessibility_services $P/$P.system.GenAccessibilityService
adb shell settings put secure accessibility_enabled 1
adb shell am start -a android.settings.SETTINGS >/dev/null
sleep 5
HK=172; [ -n "$DEV" ] && HK=102 # The emulator keyboard has its Home key here.
press $HK 2; shot 36-global 4
key $BACK; shot 37-global-closed 2
press $HK 0; shot 38-home-key 4
adb shell dumpsys accessibility | grep -i gen > "$OUT/accessibility.txt"
adb shell dumpsys gfxinfo $P | head -30 > "$OUT/gfxinfo.txt"
adb shell dumpsys meminfo $P | head -40 > "$OUT/meminfo.txt"
# The optimised build people install, from a clean first run to the cinema catalogs.
if [ -n "$3" ]; then
  adb uninstall $P
  T=120 adb install -g "$3" || exit 1
  adb shell am start -n $P/.HomeActivity
  shot 40-release-hello 8
  key $OK; sleep 2; key $OK; sleep 2; key $OK; sleep 2
  adb shell input text Gen; sleep 1
  key $D $D $D $D $OK; sleep 2; key $OK; shot 41-release-homeapp
  key $D $OK; sleep 2; key $D $OK; shot 42-release-finish
  key $OK; shot 43-release-home 4
  go control; shot 44-release-control 3
  key $BACK; go settings/general; shot 45-release-settings 3
  go cinema; shot 46-release-cinema 12
  # It must still be the same running app, not one that quit and was restarted.
  adb shell pidof $P || exit 1
fi
adb logcat -d > "$OUT/logcat-full.txt"
grep -E "AndroidRuntime|FATAL|tv\.gen\.os|DEBUG  |GenGlass|gencore" "$OUT/logcat-full.txt" | tail -400 > "$OUT/logcat.txt"
rm "$OUT/logcat-full.txt"
# Only our own crashes count; emulator images ship apps that crash by themselves.
! grep -qE "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat.txt"
