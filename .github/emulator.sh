#!/bin/bash
mkdir -p shots
P=com.claude.jibunroad
curl -sL -o /tmp/old.apk https://github.com/yeonsukno/voicememo/releases/download/jibunroad-14/JibunRoad.apk
{
echo "abi $(adb shell getprop ro.product.cpu.abilist)"
echo "fresh: $(adb install /tmp/release.apk 2>&1 | tail -1)"
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8
echo "running pid: $(adb shell pidof $P)"
echo "uninstall: $(adb uninstall $P)"
echo "old: $(adb install /tmp/old.apk 2>&1 | tail -1)"
echo "update: $(adb install -r /tmp/release.apk 2>&1 | tail -1)"
echo "version: $(adb shell dumpsys package $P | grep versionName)"
echo "uninstall: $(adb uninstall $P)"
} 2>&1 | sed 's/^/INSTALL /'
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
adb logcat -d -s JRTEST:* AndroidRuntime:E OsmDroid:W | tee shots/log.txt
for f in $(adb shell run-as $P ls files | tr -d '\r' | grep png); do adb exec-out run-as $P cat files/$f > shots/$f; done
sudo apt-get install -y -q imagemagick >/dev/null 2>&1
for f in shots/*.png; do convert $f -resize 360x -quality 45 /tmp/s.jpg; echo "IMG $(basename $f .png) $(base64 -w0 /tmp/s.jpg)"; done
grep -q "^OK (" shots/result.txt
