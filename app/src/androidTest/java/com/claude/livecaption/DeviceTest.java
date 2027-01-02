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
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        UiObject2 b = d.wait(Until.findObject(By.text(Pattern.compile("통역 시작", Pattern.CASE_INSENSITIVE))), 90000);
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
        UiObject2 corner = d.wait(Until.findObject(By.desc("크기 조절")), 5000);
        assertNotNull("크기 조절 손잡이", corner);
        android.graphics.Point a = corner.getVisibleCenter();
        int dx = d.getDisplayWidth() / 5, dy = d.getDisplayHeight() / 14;
        d.swipe(a.x, a.y, a.x - dx, a.y - dy, 30);
        Thread.sleep(800);
        String[] v = p.getString("box_port", "0,0,0,0").split(",");
        assertEquals("가로", .76f, Float.parseFloat(v[2]), .05f);
        assertTrue("세로 " + v[3], Float.parseFloat(v[3]) < .19f);
        d.wait(Until.findObject(By.text("조절")), 10000).click();
        UiObject2 bar = d.wait(Until.findObject(By.desc("바탕 투명도")), 5000);
        assertNotNull("투명도 막대", bar);
        android.graphics.Rect r = bar.getVisibleBounds();
        d.click(r.left + r.width() * 3 / 4, r.centerY());
        Thread.sleep(800);
        int clear = p.getInt("clear", -1);
        assertTrue("투명도 " + clear, clear > 60 && clear < 90);
        shot(d, "4_adjust");
        UiObject2 grip = d.wait(Until.findObject(By.text("끌어서 옮기기")), 10000);
        a = grip.getVisibleCenter();
        d.swipe(a.x, a.y, a.x + dx / 2, a.y - d.getDisplayHeight() / 4, 30);
        Thread.sleep(800);
        assertTrue("이동", Float.parseFloat(p.getString("box_port", "0,1").split(",")[1]) < .5f);
        shot(d, "4b_moved");
        UiObject2 adj = d.wait(Until.findObject(By.text("조절")), 10000);
        if (adj == null) {
            StringBuilder seen = new StringBuilder("실행 " + CaptionService.running + " 자리 " + p.getString("box_port", "") + " 화면: ");
            for (UiObject2 o : d.findObjects(By.text(Pattern.compile("(?s).+")))) seen.append(o.getText()).append(o.getVisibleBounds()).append(" | ");
            fail("옮긴 뒤 조절 버튼 없음. " + seen);
        }
        adj.click();
        d.setOrientationLeft();
        Thread.sleep(3000);
        shot(d, "5_land");
        assertNotNull("가로 화면 자막", d.wait(Until.findObject(By.desc("크기 조절")), 10000));
        d.setOrientationNatural();
        d.unfreezeRotation();
        Thread.sleep(1500);
        m.release();
        c.stopService(new Intent(c, CaptionService.class));
        Thread.sleep(2000);
        assertFalse(CaptionService.running);
    }
    private static void shot(UiDevice d, String n) { shell(d, n); }
    private static void shell(UiDevice d, String n) {
        try { d.executeShellCommand("screencap -p /sdcard/" + n + ".png"); } catch (Exception ignored) { }
    }
}
