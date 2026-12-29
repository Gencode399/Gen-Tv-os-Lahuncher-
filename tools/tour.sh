#!/bin/bash
# Walks through the launcher on a running emulator and saves screenshots: tools/tour.sh <debug apk> <folder> [release apk]
APK=$1 OUT=$2 P=tv.gen.os
mkdir -p "$OUT"
set -x
# A stuck device command must not stop the whole tour.
adb() { timeout "${T:-15}" "$(type -P adb)" "$@" < /dev/null; }
shot() { sleep "${2:-2}"; free -m | awk 'NR==2 { print "host memory free: " $7 " MB" }'; adb exec-out screencap -p > "$OUT/$1.png"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.5; done; }
# Taps the first node whose text matches, wherever Android drew it: Android 9's classic installer
# never gives its buttons DPAD focus, so keys alone would sit on that dialog forever.
tap_text() {
  adb shell uiautomator dump /sdcard/tour-ui.xml >/dev/null 2>&1; sleep 1
  local N=$(adb exec-out cat /sdcard/tour-ui.xml 2>/dev/null | tr -d '\r' | tr '<' '\n<' | grep -i "text=\"$1" | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | sed 's/\]\[/,/g;s/[^0-9,]//g')
  local L=${N%%,*} R=$(echo "$N" | cut -d, -f3) T=$(echo "$N" | cut -d, -f2) B=$(echo "$N" | cut -d, -f4)
  case "$L$T$R$B" in ''|*[!0-9]*) return 1;; esac
  adb shell input tap $(( (L + R) / 2 )) $(( (T + B) / 2 ))
}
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
docker pause jellyfin emby # They must not disturb the measurements.
U=19 D=20 L=21 R=22 OK=23 BACK=4
# Out of a film: paused the controls stay, Back puts them away, Back again leaves.
quit() { key 127; sleep 1; key $BACK; sleep 1; key $BACK; }

T=120 adb install -r -g "$APK" || exit 1
adb logcat -c
adb root; sleep 4; T=60 adb wait-for-device
if adb shell id | grep -q "uid=0"; then
  for i in 1 2 3; do
    DEV=$(adb shell getevent -lp | awk '/add device/{d=$4} /KEY_HOME /{print d; exit}' | tr -d '\r')
    [ -n "$DEV" ] && break; sleep 3
  done
fi
adb shell am start -n $P/.HomeActivity
shot 01-hello 2
shot 02-hello-done 5
key $OK; shot 03-language
key $OK; shot 04-phone
key $OK; shot 05-keyboard
adb shell input text Gen; shot 06-typed 1
key $D $D $D $D $OK; shot 07-network
# Everything at once through the TV's own debugging, starting from nothing.
adb shell pm revoke $P android.permission.WRITE_SECURE_SETTINGS
key $OK; shot 08-access
# Android asks once whether this key may debug: "always", then "allow". The Android 9 emulator has no
# port for it, so there the walk shows what a TV without one says.
allow() { sleep 3; adb shell dumpsys window | grep mCurrentFocus | grep -qi usb && { shot 08b-access-asks 1; key $OK $D $L; shot 08b-access-allows 1; key $OK; }; sleep ${1:-8}; }
key $OK; shot 08b-access-working 1; allow; shot 08c-access-done
rights() {
  echo "ACCESS $1"
  adb shell dumpsys package $P | grep -m1 'WRITE_SECURE_SETTINGS: granted'
  adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1
  for S in enabled_accessibility_services default_input_method screensaver_components; do adb shell settings get secure $S; done
}
rights debug
# The key the TV just accepted, for the part about memory further down.
KEPT=$(adb shell run-as $P cat shared_prefs/gen.xml | grep 'name="access' | tr -d '\r')
key $D $OK; shot 09-after-access
adb shell cmd package set-home-activity $P/.HomeActivity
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
key $L $D $OK; sleep 0.1; shot 16-control-detail 1
key $BACK; key $U $U $U $R; shot 16b-control-look 2
key $R; shot 16c-control-profiles 2
key $BACK $BACK
go settings; shot 17-settings 3
key $D $D; shot 18-settings-focus 1
key $OK; shot 18b-look
go settings/glass; shot 19-glass 3
key $D $R $R $R $R; shot 20-glass-slider 1
go settings/general; shot 21-general 3
go settings/accessibility; shot 22-access 3
go search; shot 23-search 3
go profiles; shot 24-profiles 3
key $BACK
# Procedural avatar: change a style, save it, and verify that only style JSON reached the profile.
go settings/restrictions; shot 24a-profile 3
key $D $D $OK; shot 24b-avatar 5
key $OK; shot 24c-avatar-style 2
key $D $D $D $D $D $D $D $D $D; shot 24d-avatar-save 1; key $OK; shot 24e-avatar-saved 3
adb shell run-as $P cat shared_prefs/gen.xml | grep -q 'avatar' || { echo 'MISSING: saved avatar'; exit 1; }
# Real signed F-Droid catalog. A screenshot alone is not enough: require a non-empty result log.
go store
for i in $(seq 1 60); do adb logcat -d -s GenStore:I | grep -q 'catalog=[1-9]' && break; sleep 3; done
shot 24f-store 2
adb logcat -d -s GenStore:I | grep -q 'catalog=[1-9]' || { echo 'MISSING: verified F-Droid catalog'; adb logcat -d -s GenStore:I; exit 1; }
key $BACK
# A deterministic debug deep link opens one entry of the same signed catalog, whatever the month puts first.
# f-droid.org sometimes answers 502; the page reports the error and a user would open the entry again,
# so the walk retries the same way, up to three times.
STORE_TRY=0
while true; do
  STORE_TRY=$((STORE_TRY + 1))
  adb logcat -c
  go store/com.eddyizm.degoogled.tempus
  # Verifying the signed entry and its signer index downloads megabytes; poll, do not guess a wait.
  for i in $(seq 1 60); do adb logcat -d -s GenStore:I | grep -q 'resolved=' && break; sleep 3; done
  shot 24g-store-detail 2
  adb logcat -d -s GenStore:I | grep -q 'resolved=.*installable=true' && break
  [ $STORE_TRY -ge 3 ] && { echo 'MISSING: signed package/signer resolution'; adb logcat -d -s GenStore:I; exit 1; }
  echo "RETRY: store resolution did not finish (try $STORE_TRY)"
  adb logcat -d -s GenStore:I | tail -4
  # Back to Home, exactly as many pages as were pushed.
  if adb logcat -d -s GenStore:I | grep -q 'open='; then key $BACK $BACK; else key $BACK; fi
done
EXP=$(adb logcat -d -s GenStore:I | grep 'expected=' | tail -1 | sed 's/.*expected=//' | tr -d '\r')
for F in versionCode= version= apk= sha256= signer=; do echo "$EXP" | grep -q "$F" || { echo "MISSING: expected metadata $F from $EXP"; exit 1; }; done
PKG=${EXP%%;*}
SHA=$(echo "$EXP" | grep -o 'sha256=[0-9a-f]*' | cut -d= -f2 | tr 'A-F' 'a-f')
SIG=$(echo "$EXP" | grep -o 'signer=[0-9a-f]*' | cut -d= -f2 | tr 'A-F' 'a-f')
VER=$(echo "$EXP" | grep -o 'version=[^;]*' | cut -d= -f2)
echo "store expects: $PKG $VER apk ${SHA:0:16} signer ${SIG:0:16}"
[ ${#SHA} = 64 ] && [ ${#SIG} = 64 ] || { echo 'MISSING: complete APK and certificate hashes'; exit 1; }
# The tour stands in for the user who once approved installs from Gen Store.
adb shell appops set $P REQUEST_INSTALL_PACKAGES allow
adb shell appops get $P REQUEST_INSTALL_PACKAGES | grep -q allow || { echo 'MISSING: REQUEST_INSTALL_PACKAGES appop'; exit 1; }
# Confirm Gen's own dialog, then Android's; a transient repo failure is retried like a user would.
adb logcat -c
INSTALL_TRY=0
while true; do
  INSTALL_TRY=$((INSTALL_TRY + 1))
  key $U $U $U $D $OK; shot 24h-install-ask 2
  key $D $OK; shot 24i-install-download 5
  for i in $(seq 1 40); do
    adb shell dumpsys window | grep mCurrentFocus | grep -qi 'nstall' && break
    sleep 3
  done
  adb shell dumpsys window | grep mCurrentFocus | grep -qi 'nstall' && break
  [ $INSTALL_TRY -ge 3 ] && { echo 'MISSING: Android install confirmation'; adb logcat -d -s GenStore | tail -40; exit 1; }
  echo "RETRY: no install confirmation (try $INSTALL_TRY)"
  adb logcat -d -s GenStore | tail -4
done
shot 24j-android-install 1
# Android 14's dialog focuses Cancel (Install is one step left); Android 9's classic installer
# takes no DPAD focus at all. Tapping the Install control itself works on both.
tap_text install || key $L $OK
for i in $(seq 1 60); do adb shell pm path "$PKG" | grep -q . && break; sleep 3; done
if ! adb shell pm path "$PKG" | grep -q .; then
  shot 24k-install-failed 2
  adb shell dumpsys window | grep mCurrentFocus
  adb logcat -d | grep -iE "packageinstaller|packagemanager|defcontainer|installd|verification|com\.eddyizm" | tail -60
  adb logcat -d -s GenStore | tail -20
  echo "MISSING: $PKG did not install"; exit 1
fi
shot 24k-installed 3
adb shell dumpsys package "$PKG" | grep -m1 versionName | grep -q "versionName=$VER" || { echo "MISSING: installed version is not $VER"; adb shell dumpsys package "$PKG" | grep -m1 versionName; exit 1; }
adb shell run-as $P cat shared_prefs/gen_store_library.xml | grep -q "$PKG" || { echo 'MISSING: Library did not record the install'; exit 1; }
adb pull "$(adb shell pm path "$PKG" | sed 's/package://;s/\r//' | head -1)" "$OUT/installed-base.apk"
GOT=$(sha256sum "$OUT/installed-base.apk" | cut -d' ' -f1)
[ "$GOT" = "$SHA" ] || { echo "MISSING: installed APK hash $GOT"; exit 1; }
command -v apksigner >/dev/null || { echo 'MISSING: apksigner for the independent signer check'; exit 1; }
CERT=$(apksigner verify --print-certs "$OUT/installed-base.apk" 2>/dev/null | grep 'certificate SHA-256' | grep -o '[0-9a-fA-F]\{64\}' | head -1 | tr 'A-F' 'a-f')
[ "$CERT" = "$SIG" ] || { echo "MISSING: installed signer certificate $CERT"; apksigner verify --print-certs "$OUT/installed-base.apk" 2>&1 | head -8; exit 1; }
adb uninstall "$PKG" >/dev/null
adb shell pm path "$PKG" | grep -q . && { echo "MISSING: $PKG is still installed"; exit 1; }
key $BACK $BACK
go cinema; shot 25-cinema 12
key $R $R; shot 26-cinema-focus 4
key $D; shot 27-cinema-row2 4
key $OK; shot 28-detail 7
key $BACK $BACK $BACK; go cinema; sleep 8
key $L; shot 28b-cinema-sidebar 2
key $D $OK; shot 28c-cinema-movies 3
key $BACK $BACK $BACK; go settings/cinema; shot 28d-cinema-settings 3
key $OK; shot 28e-nuvio-link 8
key $BACK $BACK
key $BACK $BACK $BACK $BACK
press 28 2; shot 29-menu 2
key $BACK
go "play:https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8"; shot 30-player 8
key 127; sleep 1; key $D; shot 31-player-tabs 2
key $OK; shot 31b-player-info 2
key $BACK $U $OK; shot 31c-player-subtitles 2
key $D $D $OK; shot 31d-player-languages 2
key $BACK $BACK; sleep 1; key $R $OK; shot 31e-player-audio 2
key $BACK; sleep 1; key $D $R $R $R; shot 31f-player-search 3
key 85; sleep 2; quit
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
# The look: folders, the app switcher, every new settings screen, the saver, and other styles.
# Software emulators are slow enough to lower the glass quality, so it is fixed here.
DONE='<boolean name="setup.done" value="true" /><string name="glass.quality">high</string>' M='<string name="main/'
prefs "$DONE${M}home.recent\">gen:cinema&#10;gen:settings&#10;gen:search</string>${M}home.folders\">folder:a&#9;Fun&#9;gen:cinema,gen:search</string>${M}home.order\">folder:a&#10;gen:settings</string>${M}home.wallpaper\">aurora</string>"
shot 50-folder-home 6
go switcher; shot 52-switcher 2
key $L; shot 53-switcher-left 1
key $BACK; go settings/icons; shot 54-icons 3
go settings/wallpaper; shot 55-wallpaper 3
key $D $D $D $D; shot 55b-wallpaper-pick 2
go settings/home; shot 56-home-settings 3
go settings/accessibility; sleep 2; key $D $D $D $OK; shot 57-text-size 2
go settings/saver; shot 58-saver-settings 3
key $OK; shot 59-saver 7
shot 59b-saver-later 15
key $BACK
prefs "$DONE${M}theme\">light</string>${M}icon.style\">clear</string>${M}icon.names\">always</string>${M}home.wallpaper\">cappadocia</string>"
shot 60-light-home 6
key $D; shot 60b-light-grid 1
go settings; shot 61-light-settings 3
go settings/glass; shot 61b-light-glass 3
go control; shot 62-light-control 3
prefs "$DONE${M}icon.style\">tinted</string><int name=\"main/icon.tint\" value=\"3\" /><int name=\"main/icon.corner\" value=\"50\" />${M}focus.style\">ring</string>${M}home.wallpaper\">liquid</string>"
shot 63-tinted-home 6
prefs "${DONE/high/low}${M}home.wallpaper\">reef</string>"
shot 64-low-home 6
go settings/glass; shot 65-low-glass 3
go control; shot 66-low-control 3
# Ultra as a weak TV draws it: the same look, bent by a mesh (Android 10+) or the processor (9).
prefs "${DONE/high/ultra}<string name=\"glass.engine\">mesh</string>"
shot 67-mesh-home 7; bench home-mesh "" $R $R $L $D $U
go control; shot 68-mesh-control 5; bench control-mesh "" $D $D $U $R
go settings/glass; shot 69-mesh-glass 4
# Folders and Control Center in motion, and what a frame costs.
prefs "$DONE${M}home.folders\">folder:a&#9;Fun&#9;gen:cinema,gen:search</string>${M}home.order\">folder:a&#10;gen:settings</string>${M}home.wallpaper\">alpine</string>"
shot 70-folder-home 6
adb shell am start -n $P/.HomeActivity; sleep 2; key $U $U $U
film 74-film-control $OK $BACK
prefs "$DONE"
sleep 6; bench home - $R $R $R $D $U $L; bench control - $U $OK $D $R $D $BACK
bench home-trace trace $D $R $R $D $U $L; bench control-trace trace $U $OK $D $R $D $BACK
# The core, subtitles, and a profile with restrictions.
go settings/core; shot 71-core 3
key $D $D $D $D $D $D $D $D $D $D $D $D $D $D; shot 71b-core-diary 1
go settings/captions; shot 72-captions 3
prefs "$DONE${M}cinema.captions\">own</string>${M}captions.color\">yellow</string>${M}captions.back\">blue</string>"
sleep 4; go settings/captions; key $D $D $D $D $D; shot 72b-captions-own 2
prefs "$DONE<string name=\"profiles\">[{&quot;id&quot;:&quot;main&quot;,&quot;name&quot;:&quot;Gen&quot;,&quot;color&quot;:-14698807,&quot;cinema&quot;:true,&quot;blocked&quot;:[&quot;gen:search&quot;]}]</string>${M}home.order\">gen:search&#10;gen:cinema</string>"
sleep 5; key $OK; shot 73-blocked 2
key $OK; go control; shot 73b-restrictions-tile 3
key $BACK; go settings/restrictions; shot 73c-restrictions 3
# Accounts at home: a real Jellyfin by code, a real Emby by password, both through the phone's form.
said() { adb logcat -d -s GenPair:I | grep -o "$1 .*" | tail -1 | cut -d' ' -f2 | tr -d '\r'; }
form() { # <query>: what the phone sends
  local A=$(said form); A=${A#http://}
  adb shell "printf 'POST /${A#*/} HTTP/1.1\r\nHost: tv\r\nContent-Length: ${#1}\r\n\r\n%s' '$1' | nc -w 5 $(echo ${A%%/*} | tr ':' ' ')" | head -1
}
HERE=$(dirname "$0")
docker unpause jellyfin emby
# A green run must not hide a broken media server: refuse to walk on without both.
if [ -f servers.log ] && grep -q 'MISSING: could not set up' servers.log; then
  echo 'MISSING: media server setup failed (see servers.log)'; tail -5 servers.log; exit 1
fi
prefs "$DONE"
sleep 4; adb logcat -c; go link:JELLYFIN; shot 90-jellyfin-form 7
form "url=10.0.2.2&user=&word="; shot 91-jellyfin-code 4
T=30 python3 "$HERE/home_server.py" approve "$(said code)" || { echo 'MISSING: jellyfin Quick Connect approval'; exit 1; }
shot 92-jellyfin-in 7
adb shell run-as $P cat shared_prefs/gen.xml | grep -q 'cinema.jellyfin' || { echo 'MISSING: jellyfin account saved'; exit 1; }
adb logcat -c; go link:EMBY; sleep 7
form "url=http%3A%2F%2F10.0.2.2%3A8097&user=gen&word=gen"; shot 93-emby-in 5
adb shell run-as $P cat shared_prefs/gen.xml | grep -q 'cinema.emby' || { echo 'MISSING: emby account saved'; exit 1; }
go settings/cinema; shot 94-accounts 3
go cinema; shot 95-server-shelves 14
key $OK; shot 96-server-sources 14
key $OK; sleep 45; shot 97-server-plays 2
quit; sleep 3; key $D $D; shot 97b-second-server 1; key $OK; sleep 45; shot 97c-second-plays 2
quit; sleep 1; key $BACK; shot 98-server-continue 8
python3 "$HERE/home_server.py" resume jellyfin || { echo 'MISSING: jellyfin does not remember the film'; exit 1; }
python3 "$HERE/home_server.py" resume emby || { echo 'MISSING: emby does not remember the film'; exit 1; }
go settings/core; shot 99-core-accounts 4
go search; sleep 3; adb shell input text bunny; shot 99b-search-titles 8
# Gen Keyboard: in our own page, then in another app, typing with the remote only.
adb shell ime enable $P/.keyboard.GenKeyboard
adb shell ime set $P/.keyboard.GenKeyboard
go settings/keyboard; shot 80-keyboard-settings 3
key $D $D $OK; shot 81-keyboard-try 8
key $OK $R $OK $R $R; shot 82-keyboard-typed 1
key $D $D $D $L $OK; shot 83-keyboard-symbols 1
adb shell settings put secure enabled_accessibility_services $P/$P.system.GenAccessibilityService
adb shell settings put secure accessibility_enabled 1
key $BACK $BACK
other() {
  adb shell am start -W -n com.android.tv.settings/.connectivity.AddWifiNetworkActivity
  sleep 4; [ -n "$1" ] && key $1
  adb shell dumpsys input_method | grep -E "mCurMethodId|mInputShown|mCurId|mShowRequested"
}
other; shot 84-keyboard-other 4
key $OK $R $OK; shot 85-keyboard-other-typed 1
adb shell uiautomator dump /sdcard/u.xml; adb exec-out cat /sdcard/u.xml | grep -io 'text="qw"' || echo "MISSING: typed text"
key $R; press 28 1; shot 86-keyboard-variants 2
key $BACK $D $D $D $R $OK; shot 86b-keyboard-phone 3
key $BACK; adb shell am force-stop com.android.tv.settings
adb shell am force-stop $P; sleep 1
prefs "$DONE<string name=\"keyboard.layout\">line</string>"
adb shell ime set $P/.keyboard.GenKeyboard # Stopping an app by force also puts its keyboard away.
sleep 4; other; shot 87-keyboard-line 4
adb shell am force-stop com.android.tv.settings
prefs "$DONE"
sleep 4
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
# Memory and device tuning now live in Gen OS Core; the old Boost screen is intentionally gone.
prefs "$DONE$KEPT"
sleep 6; adb shell am start -a android.settings.SETTINGS > /dev/null; sleep 3; go settings/core; shot 60-core 3
go control; shot 64-control 3
adb logcat -d -s GenCore | tail -20
# Everything up to here must have worked. Folders come at the very end, see below.
FOLDER="$DONE${M}home.folders\">folder:a&#9;Fun&#9;gen:cinema,gen:search</string>${M}home.order\">folder:a&#10;gen:settings</string>${M}home.wallpaper\">alpine</string>"
# A plugin as in Nuvio: loaded, run in its sealed room, its film played.
python3 "$(dirname "$0")/plugin/serve.py" > "$OUT/plugin-host.txt" 2>&1 & WEB=$!
MANIFEST=$(tr -d '\n' < "$(dirname "$0")/plugin/manifest.json" | sed 's/"/\&quot;/g')
PLUGIN="${M}cinema.plugins\">[{&quot;url&quot;:&quot;http://10.0.2.2:8099/manifest.json&quot;,&quot;manifest&quot;:$MANIFEST}]</string>"
prefs "$DONE$PLUGIN"
sleep 4; go cinema; sleep 10; key $OK; shot 76-plugin 12
key $OK; shot 77a-plugin-next-source 5; sleep 14; key $R $R $R $R $R; shot 77-plugin-plays 6
key 127; sleep 1; key $D $R $OK; shot 77b-player-cast 5
key $R $OK; shot 77c-player-sources 2
key $BACK; sleep 1; quit; sleep 1; key $BACK; shot 78-continue 6
# A series: the first episode, its tabs, and from there straight into the second.
go cinema; sleep 9; key $D $D $OK; sleep 7; key $OK; sleep 12; key $OK; sleep 14
key 127; sleep 1; key $D $R $OK; shot 77d-player-series 5
key $R $OK; shot 77e-player-episodes 5
key $D $R $OK; shot 77f-player-next-episode 32
adb logcat -d -s Gen | grep -E "source|stream|player" | tail -12
go settings/cinema; key $U; shot 79-plugin-settings 2
adb logcat -d | grep "plugin Gen Check" | tail -3
adb shell dumpsys meminfo $P | grep -E "TOTAL|Native Heap|Graphics" > "$OUT/meminfo-cinema.txt"
# The optimised build people install, from a clean first run to the cinema catalogs.
if [ -n "$3" ]; then
  adb uninstall $P
  T=120 adb install "$3" || exit 1
  adb shell am start -n $P/.HomeActivity
  shot 40-release-hello 8
  key $OK; sleep 2; key $OK; sleep 2; key $OK; sleep 2
  adb shell input text Gen; sleep 1
  key $D $D $D $D $OK; sleep 2; key $OK; shot 41-release-access
  key $OK; allow 9; shot 41b-release-access-done; rights release; key $D $OK; shot 42-release-finish 3
  # Without the TV's own debugging the Home app and Control Center pages follow; both can be passed.
  adb shell dumpsys package $P | grep -q 'WRITE_SECURE_SETTINGS: granted=true' || key $D $OK $D $OK
  key $OK; shot 43-release-home 4
  go control; shot 44-release-control 3
  key $BACK; go settings/general; shot 45-release-settings 3
  go cinema; shot 46-release-cinema 12
  # It must still be the same running app, not one that quit and was restarted.
  adb shell pidof $P || exit 1
fi
adb logcat -d > "$OUT/logcat-release-full.txt"
grep -E "AndroidRuntime|FATAL|tv\.gen\.os|DEBUG  |GenGlass|gencore" "$OUT/logcat-release-full.txt" | tail -400 > "$OUT/logcat.txt"
# Only our own crashes count; emulator images ship apps that crash by themselves.
# Check the complete log, not just its tail, and retain the native backtrace for diagnosis.
if grep -qE "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat-release-full.txt"; then
  grep -B12 -A100 -E "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat-release-full.txt" | tail -240
  exit 1
fi
# SwiftShader, the emulator's software GPU, sometimes crashes the whole emulator while a folder is open
# (an unchecked array index in its own compiled shader code). That must not hide all other results.
[ -n "$3" ] && { adb uninstall $P; T=120 adb install -r -g "$APK"; }
prefs "$FOLDER"
sleep 6; film 71-film-folder $OK $BACK
key $OK; shot 51-folder 4
adb logcat -d > "$OUT/logcat-full.txt"
grep -E "AndroidRuntime|FATAL|tv\.gen\.os|DEBUG  |GenGlass|gencore" "$OUT/logcat-full.txt" | tail -400 > "$OUT/logcat.txt"
if grep -qE "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat-full.txt"; then
  grep -B12 -A100 -E "Process: tv\.gen\.os|Fatal signal.*tv\.gen\.os" "$OUT/logcat-full.txt" | tail -240
  exit 1
fi
adb shell true || echo "NOTE: the emulator died while a folder was open"
exit 0
