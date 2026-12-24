#!/usr/bin/env bash
# Запускає AlarmTest в емуляторі й забирає скриншоти. Екран блокування справжній (свайп).
set -u
PKG=ua.x44to.shiftplanner
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am instrument -w -e class $PKG.AlarmTest $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.log
mkdir -p shots
for f in $(adb shell run-as $PKG ls files/screens 2>/dev/null | tr -d '\r'); do
  adb exec-out run-as $PKG cat "files/screens/$f" > "shots/$f"
done
grep -q "^OK (" instrument.log
