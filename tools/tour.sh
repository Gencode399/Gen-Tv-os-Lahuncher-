#!/bin/bash
# Walks through the launcher on a running emulator and saves screenshots: tools/tour.sh <debug apk> <folder> [release apk]
APK=$1 OUT=$2 P=tv.gen.os
mkdir -p "$OUT"
set -x
# A stuck device command must not stop the whole tour.
adb() { timeout "${T:-15}" "$(type -P adb)" "$@" < /dev/null; }
shot() { sleep "${2:-2}"; free -m | awk 'NR==2 { print "host memory free: " $7 " MB" }'; adb exec-out screencap -p > "$OUT/$1.png"; }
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
# Films the screen while the given keys are pressed; tools/frames.py turns it into one sheet.
film() {
  local N=$1; shift
  T=20 adb shell screenrecord --time-limit 6 --size 1280x720 /sdcard/$N.mp4 &
  sleep 1.5; for k in "$@"; do adb shell input keyevent $k; sleep 1.4; done; wait $!
  adb pull /sdcard/$N.mp4 "$OUT/$N.mp4"
}
# Frame times and, with a third argument, where the main thread spends its time while keys are pressed.
bench() {
  local N=$1 TR=$2; shift 2
  [ "$TR" = trace ] && adb shell am profile start --sampling 1000 $P /data/local/tmp/$N.trace
  adb shell dumpsys gfxinfo $P reset > /dev/null
  key "$@"; sleep 2
  adb shell dumpsys gfxinfo $P | head -24 > "$OUT/bench-$N.txt"
  [ "$TR" = trace ] && adb shell am profile stop $P && sleep 3 && adb pull /data/local/tmp/$N.trace "$OUT/$N.trace"
}
U=19 D=20 L=21 R=22 OK=23 BACK=4

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
if adb root | grep -qv "cannot run as root"; then
  sleep 4; T=60 adb wait-for-device
  DEV=$(adb shell getevent -lp | awk '/add device/{d=$4} /KEY_HOME /{print d; exit}' | tr -d '\r')
fi
adb shell cmd package set-home-activity $P/.HomeActivity
# The first run is covered; continue from a finished setup whatever happened above.
prefs() {
  local X=$(echo "<?xml version='1.0' encoding='utf-8' standalone='yes'?><map>$1</map>" | base64 -w0)
  adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo $X | base64 -d > shared_prefs/gen.xml'"
  adb shell am force-stop $P # After writing: Android restarts the home app at once.
  sleep 1
  adb shell am start -n $P/.HomeActivity
}

DONE='<boolean name="setup.done" value="true" /><string name="glass.quality">high</string>' M='<string name="main/'
F="${M}home.recent\">gen:cinema&#10;gen:settings&#10;gen:search</string>${M}home.folders\">folder:a&#9;Fun&#9;gen:cinema,gen:search</string>${M}home.order\">folder:a&#10;gen:settings</string>${M}home.wallpaper\">aurora</string>"
case $V in
ice0) F="$F<int name=\"main/glass.ice\" value=\"0\" />";;
medium) DONE=${DONE/high/medium};;
esac
alive() { adb shell echo ALIVE $V $1; }
prefs "$DONE$F"
shot 50 6; alive start
for n in 1 2 3; do
  if [ $V != noswitcher ]; then
    [ $V = switcher ] || { key $OK; shot 51-$n 2; key $BACK; }
    go switcher; shot 52-$n 2; alive switcher$n; key $L; shot 53-$n 1; alive left$n; key $BACK
  else key $OK; shot 51-$n 2; key $BACK; sleep 1; alive folder$n; fi
  go settings/icons; shot 54-$n 3; alive icons$n
  adb shell am start -n $P/.HomeActivity; sleep 3; alive home$n
done
adb logcat -d > "$OUT/logcat.txt"
