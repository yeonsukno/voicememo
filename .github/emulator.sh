#!/bin/bash
mkdir -p shots
P=com.claude.jibunroad
{
echo "abi $(adb shell getprop ro.product.cpu.abilist)"
echo "fresh: $(adb install /tmp/release.apk 2>&1 | tr "\n" " ")"
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8
echo "running pid: $(adb shell pidof $P)"
echo "uninstall: $(adb uninstall $P)"
echo "old: $(adb install /tmp/old.apk 2>&1 | tr "\n" " ")"
echo "update: $(adb install -r /tmp/release.apk 2>&1 | tr "\n" " ")"
echo "version: $(adb shell dumpsys package $P | grep versionName)"
echo "uninstall: $(adb uninstall $P)"
} 2>&1 | sed 's/^/INSTALL /'
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
{
getent ahosts routing.openstreetmap.de | sort -u
echo | openssl s_client -connect routing.openstreetmap.de:443 -servername routing.openstreetmap.de -showcerts 2>/dev/null | grep -E "^ *[0-9] s:|^ *i:|Protocol|Cipher is|a:PKEY|v:Not"
echo "ipv4:"; adb shell ping -c 1 -W 3 $(getent ahostsv4 routing.openstreetmap.de | head -1 | cut -d" " -f1) 2>&1 | tail -2
adb shell ip route; adb shell ip -6 addr | head -5
} 2>&1 | sed "s/^/INSTALL net: /"
adb logcat -c
(while true; do adb emu geo fix 127.4700 37.4930 >/dev/null 2>&1; sleep 8; done) &
GEO=$!
timeout 330 adb shell am instrument -w $P.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
timeout 20 adb logcat -d | grep -E "ANR in|am_anr|Reason:|FATAL|TestRunner" | tail -20 | sed "s/^/JRTEST-sys /"
adb logcat -d -s JRTEST:* AndroidRuntime:E OsmDroid:W | tee shots/log.txt
kill $GEO
for f in $(adb shell run-as $P ls files | tr -d '\r' | grep png); do adb exec-out run-as $P cat files/$f > shots/$f; done
sudo apt-get install -y -q imagemagick >/dev/null 2>&1
for f in shots/*.png; do convert $f -resize 360x -quality 45 /tmp/s.jpg; echo "IMG $(basename $f .png) $(base64 -w0 /tmp/s.jpg)"; done
grep -q "^OK (" shots/result.txt
