#!/bin/bash
mkdir -p shots
P=com.claude.jibunroad
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
adb logcat -d -s JRTEST:* AndroidRuntime:E OsmDroid:W | tee shots/log.txt
for f in $(adb shell run-as $P ls files | tr -d '\r' | grep png); do adb exec-out run-as $P cat files/$f > shots/$f; done
ls -l shots
grep -q "^OK (" shots/result.txt
