#!/bin/bash
# Uses the launcher with fingers only on a running phone emulator and saves screenshots: tools/touch.sh <debug apk> <folder>
# Fails when something that should be on screen cannot be tapped, or when the app crashes.
APK=$1 OUT=$2 P=tv.gen.os MISSING=0
mkdir -p "$OUT"
set -x
adb() { timeout "${T:-20}" "$(type -P adb)" "$@" < /dev/null; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
go() { adb shell am start -n $P/.HomeActivity --es $P.GO "$1" >/dev/null; }
# Centre of the element with this description or text; empty when it is not on screen.
find_() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null
  adb exec-out cat /sdcard/u.xml | python3 -c '
import re, sys
import xml.etree.ElementTree as X
want = sys.argv[1]
for n in X.fromstring(sys.stdin.buffer.read()).iter("node"):
    if want in (n.get("content-desc"), n.get("text")) or n.get("content-desc", "").startswith(want + ","):
        a, b, c, d = map(int, re.findall(r"-?\d+", n.get("bounds")))
        if c > a and d > b:
            print((a + c) // 2, (b + d) // 2)
            break' "$1"
}
seen() { [ -n "$(find_ "$1")" ] || { echo "MISSING: $1"; MISSING=1; }; }
tapon() {
  local A=$(find_ "$1")
  [ -n "$A" ] || { echo "MISSING: $1"; MISSING=1; return; }
  adb shell input tap $A
}
# Taps something that must lead to a place where $2 is on screen. A busy emulator sometimes loses a tap.
tapto() { tapon "$1"; sleep 2; [ -n "$(find_ "$2")" ] || { echo "RETRY: $1"; tapon "$1"; sleep 2; }; seen "$2"; }
# Back until there is nowhere left to go; how deep the cinema went depends on the title that was there.
leave() { for i in 1 2 3 4 5 6; do local A=$(find_ Back); [ -n "$A" ] || return; adb shell input tap $A; sleep 2; done; }
hold() { local A=$(find_ "$1"); [ -n "$A" ] && adb shell input swipe $A $A 1000 || { echo "MISSING: $1"; MISSING=1; }; }
# Points in the launcher's 1920 x 1080 units, mapped like Ui.measure does.
shape() {
  adb shell wm size "$1"; adb shell wm density "$2"
  read -r W H <<< "$(echo "$1" | awk -Fx '{ if ($1 > $2) print $1, $2; else print $2, $1 }')"
}
px() { awk -v w=$W -v h=$H -v x=$1 -v y=$2 'BEGIN { s = w / 1920; if (h / 1080 < s) s = h / 1080; printf "%d %d", (x + (w / s - 1920) / 2) * s, y * s }'; }
tap() { adb shell input tap $(px $1 $2); }
swipe() { adb shell input swipe $(px $1 $2) $(px $3 $4) ${5:-250}; }
prefs() {
  local X=$(echo "<?xml version='1.0' encoding='utf-8' standalone='yes'?><map>$1</map>" | base64 -w0)
  adb shell "run-as $P sh -c 'mkdir -p shared_prefs; echo $X | base64 -d > shared_prefs/gen.xml'"
  adb shell am force-stop $P
  sleep 1
  adb shell am start -n $P/.HomeActivity
}

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
# Android explains full screen once, on top of whatever is there.
adb shell settings put secure immersive_mode_confirmations confirmed
shape 1080x2400 420
prefs "<string name=\"glass.engine\">$V</string>"
shot t01-hello 8
tap 960 500; shot t02-language
tapon English; shot t03-name
tapon "Continue on this screen"; shot t04-keyboard
for k in G E N; do tapon $k; done; shot t05-typed 1
tapon Done; shot t06-network
tapon Continue; shot t07-access
tapon "Do it by hand"; shot t07b-homeapp
tapon Continue; shot t08-finish
tapon Start; shot t09-home 5
seen Settings
swipe 1060 900 1060 400; shot t10-scrolled
swipe 960 300 960 1000; shot t10b-top 1
swipe 960 10 960 500; shot t11-control 3
seen Audio
tapon Appearance; shot t11b-control-look 2
swipe 1500 480 1800 480; shot t11c-control-glass 1
tapon Profiles; shot t11d-control-profiles 2
seen "Add profile"
tap 400 600; sleep 1
for i in 1 2 3 4 5 6 7 8; do echo "ROUND $i"; swipe 960 10 960 500; sleep 3; seen Audio; tap 400 600; sleep 2; done
adb shell "run-as $P cat shared_prefs/gen.xml" | grep -E "weak|engine|auto"
adb logcat -d | grep -E "Process: tv|Fatal signal"
exit $MISSING
hold Settings; shot t12-menu 1
tapon Move; sleep 1
A=$(find_ Settings); adb shell input swipe $A $(px 215 906) 900; shot t13-moved 3
tap 960 300; sleep 1
# Settings now comes first.
[ "$(find_ Settings | cut -d' ' -f1)" -lt 600 ] || { echo "MISSING: Settings in first place"; MISSING=1; }
tapon Settings; shot t14-settings
tapon General; shot t15-general
# New system colours must not send anybody back to the Home Screen.
adb shell "settings put secure theme_customization_overlay_packages '{\"android.theme.customization.system_palette\":\"B02040\",\"android.theme.customization.accent_color\":\"B02040\",\"android.theme.customization.color_source\":\"preset\"}'"
sleep 6; shot t15b-new-colours; seen Back
swipe 1400 900 1400 400; shot t16-general-scrolled 1
adb shell input swipe 6 540 600 540 250; sleep 1
seen Accessibility
tapon Back; shot t17-back-home
seen Search
tapto Search S; shot t18-search
tapon S; tapon E; shot t19-found 1
tapon Back; sleep 1
tapon "Gen Cinema"; shot t20-cinema 14
tapon Sidebar; shot t20b-cinema-sidebar 2
seen Settings
tap 1500 700; sleep 1
swipe 1400 700 500 700; shot t21-cinema-across
swipe 960 900 960 480; shot t22-cinema-down 3
tap 900 700; shot t23-detail 8
tap 1400 250; sleep 5
tapon "Add an add-on"; shot t24-link
leave
seen Search
go "play:https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8"
sleep 14
tap 300 300; shot t25-player 1
# The controls hide after four seconds; screenshots can take longer than that.
sleep 5; tap 300 300; sleep 1
swipe 400 946 900 946 600; shot t26-player-scrubbed 1
for i in 1 2 3; do
  sleep 5; tap 300 300; sleep 1; tap 1770 878; shot t27-tracks 1
  [ -n "$(find_ "Subtitles: Off")" ] && break
done
seen "Subtitles: Off"
tap 100 500; sleep 1
adb shell input swipe 6 540 600 540 250; shot t28-after-player
seen Settings

# Gen Keyboard in somebody else's app.
adb shell ime enable $P/.keyboard.GenKeyboard
adb shell ime set $P/.keyboard.GenKeyboard
adb shell settings put secure enabled_accessibility_services $P/$P.system.GenAccessibilityService
adb shell settings put secure accessibility_enabled 1
adb shell am start -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact
sleep 6; shot t40-contact 2
adb shell dumpsys input_method | grep -E "mCurMethodId|mInputShown|mCurId"
A=$(find_ "First name"); [ -n "$A" ] && adb shell input tap $A
shot t41-contact-keyboard 4
# The keyboard is a window of its own, which uiautomator does not look into: H, I, and E held down.
adb shell input tap 501 1906; sleep 1; adb shell input tap 657 1791; shot t41b-contact-typed 1; seen Hi
adb shell input swipe 267 1791 267 1791 900; shot t41c-variants 1
adb shell input keyevent 4; sleep 1; adb shell input keyevent 3; sleep 3
go settings/keyboard; shot t42-keyboard-settings 4
tapon "Try the keyboard"; shot t43-try 5
adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1

shape 1600x2560 320
prefs '<boolean name="setup.done" value="true" />'
shot t30-tablet-home 6
swipe 700 900 700 300 600; shot t31-tablet-scrolled
swipe 960 300 960 1000; sleep 1
swipe 960 900 960 400; shot t31b-tablet-flung
swipe 960 300 960 1000; sleep 1
swipe 960 10 960 500; shot t32-tablet-control 3
tap 300 600; sleep 1
go settings/general; shot t33-tablet-settings 3
go search; shot t34-tablet-search 3
go cinema; shot t35-tablet-cinema 12
prefs '<boolean name="setup.done" value="true" /><string name="language">ar</string>'
shot t36-tablet-arabic 6
go settings; shot t37-tablet-arabic-settings 3
prefs ''
shot t38-tablet-hello 8
adb shell wm size reset; adb shell wm density reset
adb logcat -d > "$OUT/full.txt"
adb logcat -d -b events | grep -E "wm_relaunch.*$P" # With the mask of what changed.
grep -q . "$OUT/full.txt" || { echo "MISSING: the emulator"; exit 1; }
grep -E "SyncGroup|BLASTSync|TransitionController|Transition|rotation|InputMethod" "$OUT/full.txt" | tail -1500 > "$OUT/windows.txt"
grep -E "AndroidRuntime|FATAL|tv\.gen\.os|DEBUG  |GenGlass|gencore" "$OUT/full.txt" | grep -v AccessibilityNodeInfo | tail -1500 > "$OUT/logcat.txt"
rm "$OUT/full.txt"
grep -qE "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat.txt" && exit 1
exit $MISSING
