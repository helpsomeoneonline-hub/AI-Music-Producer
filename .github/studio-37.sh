#!/bin/bash
# Tests the new Studio by touch, then checks that updating from 0.2.34 keeps the mix.
sleep 15
P=com.byso.musicproducer
shots() { adb shell ls /sdcard/Android/data/$P/files/shots 2>/dev/null | tr -d '\r' | while read -r f; do echo "SHOT $1$f $(adb exec-out cat /sdcard/Android/data/$P/files/shots/$f </dev/null | base64 -w0)"; done; }
adb shell settings put global window_animation_scale 0; adb shell settings put global transition_animation_scale 0; adb shell settings put global animator_duration_scale 0
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
for t in videoAndTwoSongs everyControl; do
  adb shell am instrument -w -e class "$P.StudioTest#$t" $P.test/androidx.test.runner.AndroidJUnitRunner | tee r.txt
  grep -qF "OK (1 test)" r.txt || { shots ""; adb logcat -d -b crash | tail -40; exit 1; }
  [ $t = videoAndTwoSongs ] && { shots ""; adb shell pm clear $P; }
done
shots ""
adb shell wm size 720x1600; adb shell wm density 320
adb shell am start -W -n $P/.ui.MainActivity; sleep 6
echo "SHOT small.png $(adb exec-out screencap -p | base64 -w0)"
adb shell wm size reset; adb shell wm density reset
adb uninstall $P.test; adb uninstall $P
adb install old.apk && python3 .github/studio-37.py old && adb install -r studio.apk && python3 .github/studio-37.py new || { echo "SHOT upgrade.png $(adb exec-out screencap -p | base64 -w0)"; exit 1; }
echo "SHOT upgrade.png $(adb exec-out screencap -p | base64 -w0)"
