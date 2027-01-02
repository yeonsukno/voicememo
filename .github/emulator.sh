set -x
mkdir -p shots
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.claude.livecaption SYSTEM_ALERT_WINDOW allow
adb logcat -c
adb shell am instrument -w com.claude.livecaption.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
for n in 1_main 2_consent 3_caption; do adb pull /sdcard/$n.png shots/; done
adb logcat -d > shots/logcat.txt
grep LiveCaptionTest shots/logcat.txt
grep -q "^OK (" shots/result.txt
