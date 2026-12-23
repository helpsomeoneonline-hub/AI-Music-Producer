#!/usr/bin/env bash
# Runs the journey test, then always collects its screenshots.
set -x
gradle :app:installDebug :app:installDebugAndroidTest --no-daemon || exit 1
adb shell pm grant com.byso.musicproducer android.permission.POST_NOTIFICATIONS
adb logcat -c
adb shell am instrument -w com.byso.musicproducer.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb logcat -d | grep -E "emulator (split|facts)|AndroidRuntime|onnxruntime|lowmemorykiller" | tail -60
mkdir -p shots
adb pull /sdcard/Android/data/com.byso.musicproducer/files/shots/. shots/
set +x
# Small screenshots go in the log, so they use no artifact storage.
for f in shots/*.jpg; do echo "SHOT $(basename "$f") $(base64 -w0 "$f")"; done
grep -q "^OK (" result.txt
