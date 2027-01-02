set -x
mkdir -p shots
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.claude.livecaption SYSTEM_ALERT_WINDOW allow
adb shell pm grant com.google.android.youtube android.permission.POST_NOTIFICATIONS || true
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS || true
adb logcat -c
adb shell am instrument -w com.claude.livecaption.test/androidx.test.runner.AndroidJUnitRunner | tee shots/result.txt
for n in 1_main 2_consent 3_caption 3a_port 3a_land 3b_menu 4_adjust 4b_moved 5_land 6_over 7_passed c1_main c2_caption c3_fallback; do adb pull /sdcard/$n.png shots/; done
adb logcat -d > shots/logcat.txt
grep LiveCaptionTest shots/logcat.txt
grep -iE "AndroidRuntime|MlKit|Translat|DownloadManager|DownloadProvider|CaptionService" shots/logcat.txt | tail -60
pip install -q pillow 2>/dev/null || pip install -q --break-system-packages pillow
set +x
python3 - <<'P'
import glob,io,base64
from PIL import Image
for f in sorted(glob.glob('shots/*.png')):
    i=Image.open(f).convert('RGB'); i.thumbnail((400,900)); b=io.BytesIO(); i.save(b,'JPEG',quality=55)
    print('IMG',f,base64.b64encode(b.getvalue()).decode())
P
grep -q "^OK (" shots/result.txt
