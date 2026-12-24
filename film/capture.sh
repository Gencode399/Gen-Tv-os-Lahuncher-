#!/bin/bash
# Films scenes of the running app, picture by picture: film/capture.sh <debug apk> <folder> <scene> [scene ...]
# The scenes are in shots.txt; the camera itself is app/src/debug/java/tv/gen/os/FilmCamera.kt.
APK=$1 OUT=$2 P=tv.gen.os; shift 2
HERE=$(dirname "$0")
mkdir -p "$OUT"; set -x
adb() { timeout "${T:-30}" "$(type -P adb)" "$@" < /dev/null; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.8; done; }
back() { adb shell am start -n $P/.HomeActivity > /dev/null; sleep 6; }
U=19 D=20 L=21 R=22 OK=23 BACK=4
go() { adb shell am start -n $P/.HomeActivity --es $P.GO "$1" > /dev/null; }
T=200 adb install -r -g "$APK" || exit 1
# Free software only on the Home Screen of the film.
for a in "$HERE"/../apps/*.apk; do T=200 adb install -g "$a" || echo "NOTE: $a does not fit this machine"; done
adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER | grep -oE '^ +[a-z][A-Za-z0-9_.]+/' | tr -d ' /' | sort -u |
  grep -E '^com\.(google|android)' | while read -r p; do adb shell pm disable-user --user 0 "$p"; done
adb shell settings put global auto_time 0
adb shell settings put global window_animation_scale 0
adb shell cmd alarm set-time 1798146060000
M='<string name="main/'
PEOPLE='[{&quot;id&quot;:&quot;main&quot;,&quot;name&quot;:&quot;Mia&quot;,&quot;color&quot;:-14698807,&quot;cinema&quot;:true},{&quot;id&quot;:&quot;p2&quot;,&quot;name&quot;:&quot;Leo&quot;,&quot;color&quot;:-1023342,&quot;cinema&quot;:true},{&quot;id&quot;:&quot;p3&quot;,&quot;name&quot;:&quot;Ada&quot;,&quot;color&quot;:-8630785,&quot;cinema&quot;:true},{&quot;id&quot;:&quot;p4&quot;,&quot;name&quot;:&quot;Kids&quot;,&quot;color&quot;:-10044566,&quot;cinema&quot;:false}]'
ADDON=$(curl -s http://127.0.0.1:8098/manifest.json | tr -d '\n' | sed 's/&/\&amp;/g; s/"/\&quot;/g')
prefs() {
  local W=alpine MORE="" N='<string name="profiles">'$PEOPLE'</string><boolean name="profiles.ask" value="false" />'
  for s in $1; do case $s in
    wall=*) W=${s#*=};;
    ask) N='<string name="profiles">'$PEOPLE'</string>';;
    line) MORE="$MORE<string name=\"keyboard.layout\">line</string>";;
  esac; done
  [ -n "$ADDON" ] && MORE="$MORE${M}cinema.addons\">[{&quot;url&quot;:&quot;http://10.0.2.2:8098/manifest.json&quot;,&quot;from&quot;:&quot;&quot;,&quot;manifest&quot;:$ADDON}]</string>"
  echo "<?xml version='1.0' encoding='utf-8' standalone='yes'?><map><boolean name=\"setup.done\" value=\"true\" /><string name=\"film.zoom\">2</string><string name=\"glass.quality\">ultra</string><string name=\"glass.engine\">shader</string><boolean name=\"boost.auto\" value=\"false\" /><boolean name=\"update.auto\" value=\"false\" /><int name=\"main/saver.after\" value=\"0\" /><boolean name=\"main/sounds\" value=\"false\" />${M}home.recent\">gen:cinema&#10;com.nuvio.tv&#10;org.jellyfin.androidtv&#10;org.videolan.vlc&#10;com.limelight&#10;gen:search</string>${M}home.wallpaper\">$W</string>$N$MORE</map>" > /tmp/gen.xml
  adb push /tmp/gen.xml /data/local/tmp/gen.xml
  adb shell chmod 644 /data/local/tmp/gen.xml
  adb shell "run-as $P sh -c 'mkdir -p shared_prefs; cat /data/local/tmp/gen.xml > shared_prefs/gen.xml'"
  adb shell am force-stop $P; sleep 1
  adb shell am start -n $P/.HomeActivity; sleep 9
}
# Lets Gen in once, as a person does in the setup, and leaves some apps waiting in the background.
trust() {
  go settings/boost; sleep 4; key $D $OK; sleep 3; key $OK; sleep 4
  adb shell dumpsys window | grep mCurrentFocus | grep -qi usb && { key $OK $D $L; sleep 1; key $OK; }
  sleep 14; adb exec-out screencap -p > "$OUT/trust-start.png"
  adb shell run-as $P cat shared_prefs/gen.xml | grep -c access.trusted
  for a in com.nuvio.tv org.jellyfin.androidtv org.videolan.vlc com.limelight; do adb shell monkey -p $a -c android.intent.category.LEANBACK_LAUNCHER 1 > /dev/null; sleep 9; done
  back
}
trim() { echo "$1" | sed 's/^ *//; s/ *$//'; }
for want in "$@"; do
  while IFS='|' read -r name set walk frames keys play; do
    name=$(trim "$name"); [ "$name" = "$want" ] || continue
    prefs "$(trim "$set")"
    eval "$(trim "$walk")"
    adb exec-out screencap -p > "$OUT/$name-start.png"
    adb logcat -c
    B=$(date +%s)
    adb shell am broadcast -n $P/.FilmCamera --es name "$name" --ei frames "$(trim "$frames")" --es keys "'$(trim "$keys")'" $([ -n "$(trim "$play")" ] && echo --ei play "$(trim "$play")")
    LAST="" SAME=0
    for i in $(seq 1 2400); do
      NOW=$(adb logcat -d -s GenFilm | tail -1); [ "$NOW" = "$LAST" ] && SAME=$((SAME + 1)) || SAME=0; LAST=$NOW
      [ $SAME -gt 90 ] && { echo "MISSING: $name stands still at: $NOW"; adb logcat -d | grep -iE "codec|exo|GenFilm|avc" | tail -80; adb exec-out screencap -p > "$OUT/$name-stuck-start.png"; break; }
      sleep 4; adb logcat -d -s GenFilm | grep -q "FILMED $name" && break
      adb shell pidof $P > /dev/null || { echo "MISSING: $name, the app is gone"; adb logcat -d | grep -E "AndroidRuntime|DEBUG  " | tail -40; break; }
    done
    echo "TOOK $name $(($(date +%s) - B)) s"
    adb logcat -d -s GenFilm | tail -6
    T=900 adb pull "/sdcard/Android/data/$P/files/film/$name" "$OUT/$name"
    adb shell rm -rf "/sdcard/Android/data/$P/files/film/$name"
    [ -n "$(trim "$play")" ] && python3 "$HERE/library.py" under library "$OUT/$name" "$(trim "$play")"
  done < <(grep -v '^#' "$HERE/shots.txt")
done
adb logcat -d | grep -E "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" | head -5
exit 0
