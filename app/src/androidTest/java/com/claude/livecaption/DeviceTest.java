package com.claude.livecaption;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.content.res.AssetFileDescriptor;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.*;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;

/** 앱 시작 → 파일 내려받기 → 화면 공유 동의 → 다른 소리 재생 → 한국어 자막까지 전체 흐름. */
@RunWith(AndroidJUnit4.class)
public class DeviceTest {
    @Test public void captionsPlayingAudio() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UiDevice d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        // 다른 시험이 남긴 설정과 섞이지 않게 처음 상태에서 시작
        c.getSharedPreferences("s", 0).edit().clear().commit();
        CaptionService.lastSource = CaptionService.lastKorean = "";
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        UiObject2 b = d.wait(Until.findObject(By.text("통역 시작")), 90000);
        shot(d, "1_main");
        assertNotNull("시작 버튼", b);
        b.click();
        UiObject2 ok = d.wait(Until.findObject(By.res("android", "button1")), 300000);
        shot(d, "2_consent");
        if (ok == null) {
            StringBuilder seen = new StringBuilder();
            for (UiObject2 o : d.findObjects(By.text(Pattern.compile("(?s).+")))) seen.append(o.getText()).append(" | ");
            fail("화면 공유 동의 창이 없음. 화면: " + seen);
        }
        ok.click();
        long end = System.currentTimeMillis() + 30000;
        while (!CaptionService.running && System.currentTimeMillis() < end) Thread.sleep(200);
        assertTrue("서비스 실행", CaptionService.running);
        Thread.sleep(6000);
        MediaPlayer m = new MediaPlayer();
        m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
        try (AssetFileDescriptor f = InstrumentationRegistry.getInstrumentation().getContext().getAssets().openFd("speech.wav")) {
            m.setDataSource(f.getFileDescriptor(), f.getStartOffset(), f.getLength());
        }
        m.setLooping(true);
        m.prepare();
        m.start();
        end = System.currentTimeMillis() + 90000;
        String last = "", all = "", ko = "";
        while (!all.contains("country") && System.currentTimeMillis() < end) {
            Thread.sleep(300);
            String now = CaptionService.lastSource;
            if (now.equals(last)) continue;
            last = now;
            all += now + " / ";
            ko += CaptionService.lastKorean + " / ";
        }
        shot(d, "3_caption");
        android.util.Log.i("LiveCaptionTest", all + " => " + ko);
        assertTrue("인식: " + all, all.contains("country"));
        assertTrue("번역: " + ko, ko.matches("(?s).*[가-힣].*"));
        // 영역과 투명도 조절
        android.content.SharedPreferences p = c.getSharedPreferences("s", 0);
        // 처음 자리: 영상(16:9) 너비의 90%, 영상 아래쪽. 돌리면 그 방향의 영상에 맞춘다
        Thread.sleep(3000);
        shot(d, "3a_port");
        checkDefault(d, false);
        d.setOrientationLeft();
        Thread.sleep(3500);
        shot(d, "3a_land");
        checkDefault(d, true);
        d.setOrientationNatural();
        Thread.sleep(3500);
        checkDefault(d, false);
        UiObject2 dots = d.wait(Until.findObject(By.desc("자막 메뉴")), 10000);
        assertNotNull("접힌 메뉴", dots);
        dots.click();
        d.wait(Until.findObject(By.text("조절")), 5000).click();
        Thread.sleep(800);
        shot(d, "3b_menu");
        // 안드로이드 11의 접근성 정보는 새로 나타난 창을 놓칠 때가 있어 실제 화면 좌표를 쓴다
        android.view.View corner = Overlay.cornerView;
        assertTrue("크기 조절 손잡이", corner != null && corner.isShown());
        int[] at = new int[2];
        corner.getLocationOnScreen(at);
        android.graphics.Point a = new android.graphics.Point(at[0] + corner.getWidth() / 2, at[1] + corner.getHeight() / 2);
        int dx = d.getDisplayWidth() / 5, dy = d.getDisplayHeight() / 14;
        d.swipe(a.x, a.y, a.x - dx, a.y + dy, 30);
        Thread.sleep(800);
        String[] v = p.getString("area_port", "0,0,0,0").split(",");
        assertEquals("가로", .70f, Float.parseFloat(v[2]), .05f);
        assertTrue("세로 " + v[3], Float.parseFloat(v[3]) > .14f);
        UiObject2 bar = d.wait(Until.findObject(By.desc("바탕 투명도")), 5000);
        assertNotNull("투명도 막대", bar);
        android.graphics.Rect r = bar.getVisibleBounds();
        d.click(r.left + r.width() * 3 / 4, r.centerY());
        Thread.sleep(800);
        int clear = p.getInt("clear", -1);
        assertTrue("투명도 " + clear, clear > 60 && clear < 90);
        shot(d, "4_adjust");
        d.wait(Until.findObject(By.text("조절")), 5000).click();
        Thread.sleep(500);
        a = d.wait(Until.findObject(By.text("끌어서 옮기기")), 5000).getVisibleCenter();
        d.swipe(a.x, a.y, a.x + dx / 2, a.y + d.getDisplayHeight() / 4, 30);
        Thread.sleep(800);
        assertTrue("이동", Float.parseFloat(p.getString("area_port", "0,0").split(",")[1]) > .35f);
        Thread.sleep(6000);
        shot(d, "4b_moved");
        d.setOrientationLeft();
        Thread.sleep(3000);
        shot(d, "5_land");
        d.setOrientationNatural();
        d.unfreezeRotation();

        // 자막 글 위를 눌러도 아래 유튜브가 눌리는지. 바탕이 가장 진한 상태에서 돋보기를 덮고 눌러 본다.
        Thread.sleep(2500);
        UiObject2 item = d.wait(Until.findObject(By.desc("Search").pkg("com.google.android.youtube")), 15000);
        assertNotNull("유튜브 돋보기", item);
        android.graphics.Point t = item.getVisibleCenter();
        BySelector field = By.clazz("android.widget.EditText").pkg("com.google.android.youtube");
        assertNull("아직 검색창 없음", d.findObject(field));
        p.edit().putInt("clear", 0).putString("area_port", "0,0,1,.22").commit();
        Thread.sleep(2000);
        shot(d, "6_over");
        // 정말 덮고 있는지: 누를 자리 둘레가 짙은 색이어야 한다
        android.graphics.Bitmap shot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        int dark = 0, all2 = 0;
        for (int i = -60; i <= 60; i += 6) for (int j = -40; j <= 40; j += 8) {
            all2++;
            if (android.graphics.Color.luminance(shot.getPixel(t.x + i, t.y + j)) < .2f) dark++;
        }
        assertTrue("자막 상자가 덮고 있어야 함 " + dark + "/" + all2, dark > all2 * 0.7);
        d.click(t.x, t.y);
        boolean passed = d.wait(Until.hasObject(field), 10000);
        shot(d, "7_passed");
        assertTrue("자막 아래 유튜브로 터치 전달", passed);
        m.release();
        c.stopService(new Intent(c, CaptionService.class));
        Thread.sleep(2000);
        assertFalse(CaptionService.running);
    }
    private static void checkDefault(UiDevice d, boolean land) {
        android.view.View b = Overlay.bodyView;
        assertNotNull(b);
        int[] at = new int[2];
        b.getLocationOnScreen(at);
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        b.getContext().getSystemService(android.hardware.display.DisplayManager.class).getDisplay(0).getRealMetrics(m);
        int sw = m.widthPixels, sh = m.heightPixels, vw = land ? Math.min(sw, sh * 16 / 9) : sw;
        String where = (land ? "가로 " : "세로 ") + sw + "x" + sh + " 상자 " + at[0] + "," + at[1] + " " + b.getWidth() + "x" + b.getHeight();
        android.util.Log.i("LiveCaptionTest", where);
        assertEquals("방향 " + where, land, sw > sh);
        assertEquals("너비 " + where, vw * .9f, b.getWidth(), 3);
        assertEquals("가운데 " + where, sw / 2f, at[0] + b.getWidth() / 2f, 3);
        int bottom = at[1] + b.getHeight();
        if (land) assertTrue("아래쪽 " + where, bottom <= sh && bottom > sh * .9);
        else assertTrue("영상 아래쪽 " + where, bottom > vw * 9 / 16 && bottom < vw * 9 / 16 + sh * .08);
    }
    private static void shot(UiDevice d, String n) { shell(d, n); }
    private static void shell(UiDevice d, String n) {
        try { d.executeShellCommand("screencap -p /sdcard/" + n + ".png"); } catch (Exception ignored) { }
    }
}
