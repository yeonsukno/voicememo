package com.claude.livecaption;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.ByteString;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;

/** 구글 서버 대신 기기 안의 가짜 서버로 연결 규격과 끊김 처리를 본다. 실제 번역 품질은 여기서 알 수 없다. */
@RunWith(AndroidJUnit4.class)
public class CloudTest {
    /** 첫 소리에 번역을 보내고, 몇 번째 연결인지에 따라 다르게 행동하는 서버 */
    static class Fake extends WebSocketListener {
        final int no;
        final boolean quotaLater;
        final List<String> setups;
        int audio;
        Fake(int no, boolean quotaLater, List<String> setups) { this.no = no; this.quotaLater = quotaLater; this.setups = setups; }
        // 실제 서버처럼 글 대신 이진 프레임으로 보낸다
        static void send(WebSocket w, String s) { w.send(ByteString.encodeUtf8(s)); }
        @Override public void onMessage(WebSocket w, String s) {
            if (s.contains("\"setup\"")) { setups.add(s); send(w, "{\"setupComplete\":{}}"); return; }
            audio++;
            if (audio == 1) {
                send(w, "{\"serverContent\":{\"inputTranscription\":{\"text\":\"hello from server " + no + "\"}}}");
                send(w, "{\"serverContent\":{\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"audio/pcm;rate=24000\",\"data\":\""
                        + Base64.encodeToString(new byte[4800], Base64.NO_WRAP) + "\"}}]},\"outputTranscription\":{\"text\":\"연결 " + no + "번 문장\"}}}");
                send(w, "{\"serverContent\":{\"outputTranscription\":{\"text\":\"입니다. 다음 말\"}}}");
                if (!quotaLater && no == 1) send(w, "{\"goAway\":{\"timeLeft\":\"5s\"}}");
            }
            if (quotaLater && audio == 60) w.close(1011, "You exceeded your current quota, please check your plan");
        }
    }

    final List<String> setups = new CopyOnWriteArrayList<>();
    MockWebServer web;

    void serve(boolean quotaLater) throws Exception {
        web = new MockWebServer();
        final int[] n = {0};
        web.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public synchronized MockResponse dispatch(RecordedRequest r) {
                if ("bad".equals(r.getHeader("x-goog-api-key"))) return new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                    @Override public void onMessage(WebSocket w, String s) { w.close(1007, "API key not valid. Please pass a valid API key."); }
                });
                return new MockResponse().withWebSocketUpgrade(new Fake(++n[0], quotaLater, setups));
            }
        });
        web.start();
        CloudInterpreter.server = web.url("/").toString();
    }
    @After public void end() throws Exception { CloudInterpreter.server = CloudInterpreter.SERVER; if (web != null) try { web.shutdown(); } catch (Exception ignored) { } }

    static class Sink implements CloudInterpreter.Events {
        final CountDownLatch ready = new CountDownLatch(1), failed = new CountDownLatch(1);
        volatile String why; volatile int voice;
        public void onReady() { ready.countDown(); }
        public void onFail(String w) { why = w; failed.countDown(); }
        public void onVoice(byte[] p) { voice += p.length; }
    }

    @Test public void protocolAndReconnect() throws Exception {
        serve(false);
        List<String> done = new CopyOnWriteArrayList<>();
        Sink s = new Sink();
        CloudInterpreter c = new CloudInterpreter("good", (src, ko, d) -> { if (d) done.add(src + "|" + ko); }, s);
        short[] loud = new short[3200];
        Arrays.fill(loud, (short) 3000);
        long end = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < end && !done.toString().contains("연결 2번 문장입니다.")) { c.feed(loud, loud.length); Thread.sleep(200); }
        c.close();
        assertTrue(done.toString(), done.toString().contains("hello from server 1|연결 1번 문장입니다."));
        assertTrue("예고 뒤 새 연결: " + done, done.toString().contains("연결 2번 문장입니다."));
        assertTrue("음성", s.voice >= 9600);
        assertNull(s.why);
        JSONObject set = new JSONObject(setups.get(0)).getJSONObject("setup");
        assertEquals("models/gemini-4-live-translate", set.getString("model"));
        assertEquals("ko", set.getJSONObject("generationConfig").getJSONObject("translationConfig").getString("targetLanguageCode"));
        assertTrue(set.has("inputAudioTranscription") && set.has("outputAudioTranscription"));
    }

    @Test public void badKey() throws Exception {
        serve(false);
        Sink s = new Sink();
        new CloudInterpreter("bad", (a, b, d) -> { }, s);
        assertTrue(s.failed.await(15, TimeUnit.SECONDS));
        assertEquals("API 키가 올바르지 않아요.", s.why);
    }

    /** 진짜 구글 서버에 틀린 키로 붙어서 주소와 오류 안내가 맞는지 */
    @Test public void realServerRejectsBadKey() throws Exception {
        Sink s = new Sink();
        new CloudInterpreter("AIzaSyInvalidKeyForTest", (a, b, d) -> { }, s);
        assertTrue("응답 없음", s.failed.await(60, TimeUnit.SECONDS));
        android.util.Log.i("LiveCaptionTest", "real server: " + s.why);
        assertEquals("API 키가 올바르지 않아요.", s.why);
    }

    @Test public void appUsesCloudThenFallsBack() throws Exception {
        serve(true);
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        UiDevice d = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        SharedPreferences p = c.getSharedPreferences("s", 0);
        p.edit().putBoolean("cloud", true).putString("key", "good").putBoolean("voice", true)
                .remove("area_port").remove("area_land").remove("clear").commit();
        try {
            c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            UiObject2 chk = d.wait(Until.findObject(By.text("연결 확인")), 60000);
            assertNotNull(chk);
            chk.click();
            assertNotNull("연결 확인 결과", d.wait(Until.findObject(By.textStartsWith("연결됐어요")), 15000));
            shot(d, "c1_main");
            d.wait(Until.findObject(By.text("통역 시작")), 10000).click();
            UiObject2 ok = d.wait(Until.findObject(By.res("android", "button1")), 300000);
            assertNotNull("동의 창", ok);
            ok.click();
            long end = System.currentTimeMillis() + 30000;
            while (!CaptionService.running && System.currentTimeMillis() < end) Thread.sleep(200);
            Thread.sleep(3000);
            MediaPlayer m = new MediaPlayer();
            m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            try (AssetFileDescriptor f = InstrumentationRegistry.getInstrumentation().getContext().getAssets().openFd("speech.wav")) {
                m.setDataSource(f.getFileDescriptor(), f.getStartOffset(), f.getLength());
            }
            m.setLooping(true); m.prepare(); m.start();
            end = System.currentTimeMillis() + 30000;
            while (!CaptionService.lastSource.contains("hello from server") && System.currentTimeMillis() < end) Thread.sleep(100);
            shot(d, "c2_caption");
            // 첫 문장 뒤 2.5초가 지나면 "다음 말"도 완성된 문장으로 넘어온다
            assertTrue("AI 자막: " + CaptionService.lastKorean,
                    CaptionService.lastKorean.contains("번 문장입니다") || CaptionService.lastKorean.equals("다음 말"));
            end = System.currentTimeMillis() + 60000;
            String all = "";
            while (!all.contains("country") && System.currentTimeMillis() < end) { Thread.sleep(200); all += CaptionService.lastSource; }
            shot(d, "c3_fallback");
            m.release();
            assertTrue("한도 뒤 폰 안 통역", all.contains("country"));
        } finally {
            c.stopService(new Intent(c, CaptionService.class));
            p.edit().putBoolean("cloud", false).remove("key").putBoolean("voice", false).commit();
            Thread.sleep(1500);
        }
    }
    private static void shot(UiDevice d, String n) { try { d.executeShellCommand("screencap -p /sdcard/" + n + ".png"); } catch (Exception ignored) { } }
}
