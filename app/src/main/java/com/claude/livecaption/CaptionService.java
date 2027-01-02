package com.claude.livecaption;

import android.annotation.SuppressLint;
import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

/** 다른 앱이 내는 소리를 받아 자막으로 띄우는 서비스. */
public class CaptionService extends Service {
    static final String STOP = "stop", CODE = "code", DATA = "data";
    /** 화면 표시와 시험용 */
    static volatile boolean running;
    static volatile String lastKorean = "", lastSource = "";

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private Overlay overlay;
    private Thread worker;
    private volatile boolean stop;
    private TextToSpeech tts;
    private boolean ttsReady;
    private volatile boolean speaking;
    /** 구글 AI가 통역 중이면 그쪽 한국어 음성을 쓰고, 아니면 폰의 읽어주기를 쓴다 */
    private volatile boolean cloud;
    private volatile String cloudFailed;
    private AudioTrack voice;
    private final java.util.concurrent.ThreadPoolExecutor voiceOut = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>());
    private SharedPreferences prefs;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || STOP.equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (projection != null) return START_NOT_STICKY;
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        prefs = getSharedPreferences("s", MODE_PRIVATE);
        Intent data = i.getParcelableExtra(DATA);
        projection = data == null ? null : getSystemService(MediaProjectionManager.class)
                .getMediaProjection(i.getIntExtra(CODE, Activity.RESULT_CANCELED), data);
        if (projection == null) { stopSelf(); return START_NOT_STICKY; }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, main);

        speaking = prefs.getBoolean("voice", false);
        overlay = new Overlay(this, prefs, speaking, this::toggleVoice, this::stopSelf);
        try { overlay.show(); }
        catch (RuntimeException e) { overlay = null; stopSelf(); return START_NOT_STICKY; }
        overlay.status("준비하는 중…");
        if (speaking) initTts();
        running = true;
        lastKorean = lastSource = "";
        worker = new Thread(this::listen, "listen");
        worker.start();
        return START_NOT_STICKY;
    }

    @SuppressLint("MissingPermission")
    private void listen() {
        Engine in = null;
        AudioRecord rec = null;
        try {
            cloud = prefs.getBoolean("cloud", false) && !prefs.getString("key", "").isEmpty();
            in = cloud ? online() : local();
            // 음성 안내(ASSISTANT)는 목록에 없으므로 우리가 읽는 한국어가 다시 잡히지 않는다
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            rec = new AudioRecord.Builder()
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(Interpreter.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setBufferSizeInBytes(Interpreter.RATE * 2 * 5)
                    .setAudioPlaybackCaptureConfig(cfg).build();
            rec.startRecording();
            say(cloud ? "구글 AI에 연결하는 중…" : HINT);
            short[] buf = new short[Interpreter.RATE / 5];
            long quietSince = SystemClock.elapsedRealtime();
            boolean heard = false, warned = false;
            while (!stop) {
                int n = rec.read(buf, 0, buf.length);
                if (n < 0) throw new IllegalStateException("소리 읽기 오류 " + n);
                if (n == 0) continue;
                boolean sound = false;
                for (int k = 0; k < n && !sound; k++) sound = buf[k] > 30 || buf[k] < -30;
                long t = SystemClock.elapsedRealtime();
                if (sound) { quietSince = t; heard = true; }
                else if (!heard && !warned && t - quietSince > 15000) {
                    warned = true;
                    say("소리가 잡히지 않아요. 영상이 재생 중인데도 이러면 소리 캡처를 막아 둔 앱이나 영상이에요.");
                }
                if (cloudFailed != null) {
                    String why = cloudFailed;
                    cloudFailed = null;
                    in.close();
                    in = null;
                    cloud = false;
                    if (!Models.ready(this, Lang.of(prefs.getString("lang", "EN")))) { say(why); return; }
                    in = local();
                    say(why + " 폰 안 통역으로 바꿔서 계속할게요.");
                }
                in.feed(buf, n);
            }
        } catch (Exception | UnsatisfiedLinkError e) {
            say("시작하지 못했어요: " + e.getMessage());
        } finally {
            if (rec != null) { try { rec.stop(); } catch (IllegalStateException ignored) { } rec.release(); }
            if (in != null) in.close();
        }
    }

    private static final String HINT = "영상을 재생하면 자막이 나와요. 자막 위를 눌러도 영상이 눌려요.";

    private Engine local() throws java.io.IOException {
        return new Interpreter(this, Lang.of(prefs.getString("lang", "EN")), this::onText);
    }

    private Engine online() {
        return new CloudInterpreter(prefs.getString("key", ""), this::onText, new CloudInterpreter.Events() {
            private boolean told;
            @Override public void onReady() { if (!told) { told = true; say(HINT); } }
            @Override public void onFail(String why) { cloudFailed = why; }
            @Override public void onVoice(byte[] pcm) { playVoice(pcm); }
        });
    }

    private void playVoice(byte[] pcm) {
        if (!speaking || stop) return;
        voiceOut.execute(() -> {
            if (!speaking || stop) return;
            if (voice == null) {
                voice = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setBufferSizeInBytes(24000).build();
                voice.play();
            }
            voice.write(pcm, 0, pcm.length);
        });
    }

    private void say(String s) { main.post(() -> { if (overlay != null) overlay.status(s); }); }

    private void onText(String source, String korean, boolean done) {
        if (overlay == null) return;
        overlay.caption(source, korean, done);
        if (done) {
            lastSource = source;
            lastKorean = korean;
            if (speaking && ttsReady && !cloud) {
                // 밀리면 오래된 문장을 버리고 지금 문장부터 읽는다
                int mode = tts.isSpeaking() ? pending++ >= 1 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD
                        : TextToSpeech.QUEUE_ADD;
                if (!tts.isSpeaking() || mode == TextToSpeech.QUEUE_FLUSH) pending = 0;
                tts.speak(korean, mode, null, "k");
            }
        }
    }
    private int pending;

    private void toggleVoice() {
        speaking = !speaking;
        prefs.edit().putBoolean("voice", speaking).apply();
        if (overlay != null) overlay.setSpeaking(speaking);
        if (speaking && tts == null) initTts();
        if (!speaking && tts != null) tts.stop();
        if (!speaking) voiceOut.getQueue().clear();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration n) {
        super.onConfigurationChanged(n);
        if (overlay != null) overlay.reload();
    }

    private void initTts() {
        tts = new TextToSpeech(this, st -> main.post(() -> {
            if (st != TextToSpeech.SUCCESS || tts == null) return;
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            ttsReady = tts.setLanguage(Locale.KOREAN) >= TextToSpeech.LANG_AVAILABLE;
            tts.setSpeechRate(1.25f);
        }));
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("c", "통역 중", NotificationManager.IMPORTANCE_LOW));
        PendingIntent end = PendingIntent.getService(this, 0,
                new Intent(this, CaptionService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "c").setSmallIcon(R.drawable.ic_note)
                .setContentTitle("실시간 통역 중").setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "끝내기", end).build()).build();
    }

    @Override public void onDestroy() {
        running = false;
        stop = true;
        if (overlay != null) { overlay.hide(); overlay = null; }
        if (tts != null) { tts.shutdown(); tts = null; }
        voiceOut.getQueue().clear();
        voiceOut.execute(() -> { if (voice != null) { voice.release(); voice = null; } });
        voiceOut.shutdown();
        if (projection != null) projection.stop();
        super.onDestroy();
    }
}
