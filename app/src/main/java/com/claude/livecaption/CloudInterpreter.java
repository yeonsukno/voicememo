package com.claude.livecaption;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 구글 Gemini Live Translate. 소리를 보내면 원문, 한국어 글, 한국어 음성이 돌아온다.
 * 연결은 10분쯤마다 서버가 끊으므로 그때마다 새로 잇는다. 상태는 모두 메인 스레드에서만 바꾼다.
 */
final class CloudInterpreter implements Engine {
    static final String MODEL = "models/gemini-4-live-translate";
    static final String SERVER = "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    /** 시험에서만 바꾼다 */
    static volatile String server = SERVER;

    interface Events {
        void onReady();
        /** 더 이어 갈 수 없을 때 한 번만 */
        void onFail(String why);
        /** 24kHz 모노 16비트 한국어 음성 */
        void onVoice(byte[] pcm);
    }

    private static final int CHUNK = 1600;          // 0.1초
    private static final int MAX_WAITING = 80;      // 연결되기 전에는 최근 8초만 모아 둔다
    private static final int QUIET_CHUNKS = 30;     // 3초 넘게 조용하면 보내지 않아 무료 사용량을 아낀다
    private static final int MAX_TRIES = 5;
    private static final OkHttpClient http = new OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS).build();

    private final String key;
    private final Engine.Listener listener;
    private final Events events;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> waiting = new ArrayDeque<>();
    private volatile WebSocket live;
    private volatile boolean closed;
    private Link newest;
    private int tries, quiet;
    private final StringBuilder heard = new StringBuilder(), text = new StringBuilder();
    private final Runnable idle = this::finishText;

    CloudInterpreter(String key, Engine.Listener listener, Events events) {
        this.key = key;
        this.listener = listener;
        this.events = events;
        main.post(this::connect);
    }

    @Override public void feed(short[] pcm, int n) {
        for (int at = 0; at < n; at += CHUNK) {
            int len = Math.min(CHUNK, n - at);
            byte[] b = new byte[len * 2];
            boolean sound = false;
            for (int i = 0; i < len; i++) {
                short s = pcm[at + i];
                b[2 * i] = (byte) s;
                b[2 * i + 1] = (byte) (s >> 8);
                sound |= s > 30 || s < -30;
            }
            quiet = sound ? 0 : quiet + 1;
            if (quiet > QUIET_CHUNKS) continue;
            send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\""
                    + Base64.encodeToString(b, Base64.NO_WRAP) + "\"}}}");
        }
    }

    private void send(String m) {
        synchronized (waiting) {
            WebSocket w = live;
            if (w != null && w.send(m)) return;
            waiting.add(m);
            while (waiting.size() > MAX_WAITING) waiting.poll();
        }
    }

    @Override public void close() {
        closed = true;
        main.post(() -> {
            main.removeCallbacks(idle);
            if (newest != null && newest.ws != null) newest.ws.close(1000, null);
            WebSocket w = live;
            if (w != null) w.close(1000, null);
            live = null;
        });
    }

    static String setup() {
        try {
            JSONObject gen = new JSONObject()
                    .put("responseModalities", new JSONArray().put("AUDIO"))
                    .put("translationConfig", new JSONObject().put("targetLanguageCode", "ko"));
            return new JSONObject().put("setup", new JSONObject()
                    .put("model", MODEL)
                    .put("generationConfig", gen)
                    .put("inputAudioTranscription", new JSONObject())
                    .put("outputAudioTranscription", new JSONObject())).toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    // ---- 연결 (메인 스레드) ----
    private void connect() {
        if (closed) return;
        Link l = new Link();
        newest = l;
        // 키는 주소가 아니라 헤더로 보내 기록에 남지 않게 한다
        try {
            l.ws = http.newWebSocket(new Request.Builder().url(server).header("x-goog-api-key", key).build(), l);
        } catch (IllegalArgumentException e) { fail("API 키에 쓸 수 없는 글자가 있어요. 다시 복사해 넣어 주세요."); }
    }

    private void fail(String why) {
        if (closed) return;
        closed = true;
        live = null;
        if (newest != null && newest.ws != null) newest.ws.cancel();
        events.onFail(why);
    }

    private final class Link extends WebSocketListener {
        WebSocket ws;
        long readyAt;
        boolean ended;

        @Override public void onOpen(WebSocket w, Response r) { w.send(setup()); }
        @Override public void onMessage(WebSocket w, String s) { take(w, s); }
        @Override public void onMessage(WebSocket w, ByteString b) { take(w, b.utf8()); }
        @Override public void onClosing(WebSocket w, int code, String why) { w.close(1000, null); end(code, why); }
        @Override public void onClosed(WebSocket w, int code, String why) { end(code, why); }
        @Override public void onFailure(WebSocket w, Throwable t, Response r) {
            end(r == null ? 0 : r.code(), r == null ? null : "HTTP " + r.code() + " " + r.message());
        }

        private void take(WebSocket w, String s) {
            final JSONObject m;
            try { m = new JSONObject(s); } catch (JSONException e) { return; }
            main.post(() -> {
                if (closed) return;
                if (m.has("setupComplete")) ready(w);
                JSONObject c = m.optJSONObject("serverContent");
                if (c != null) content(c);
                // 곧 끊긴다는 예고: 새 연결이 준비될 때까지 이 연결을 계속 쓴다
                if (m.has("goAway") && newest == this) connect();
            });
        }

        private void ready(WebSocket w) {
            readyAt = System.currentTimeMillis();
            final WebSocket old = live;
            synchronized (waiting) {
                live = w;
                for (String q; (q = waiting.poll()) != null; ) w.send(q);
            }
            if (old != null && old != w) main.postDelayed(() -> old.close(1000, null), 4000); // 남은 번역을 마저 받는다
            events.onReady();
        }

        private void end(int code, String why) {
            main.post(() -> {
                if (ended || closed) return;
                ended = true;
                if (live == ws) live = null;
                if (newest != this) return;
                String fatal = explain(code, why);
                if (fatal != null) { fail(fatal); return; }
                if (readyAt > 0 && System.currentTimeMillis() - readyAt > 10000) tries = 0;
                if (++tries > MAX_TRIES) {
                    fail(why == null || why.isEmpty() ? "인터넷 연결이 안 돼요." : "구글 AI 연결이 자꾸 끊겨요. (" + why + ")");
                    return;
                }
                main.postDelayed(CloudInterpreter.this::connect, tries == 1 ? 0 : 1000L * tries);
            });
        }
    }

    /** 다시 시도해도 소용없는 오류면 이유를, 아니면 null */
    static String explain(int code, String why) {
        String w = why == null ? "" : why.toLowerCase(java.util.Locale.ROOT);
        if (w.contains("quota") || w.contains("resource_exhausted") || w.contains("billing") || code == 429)
            return "구글 무료 사용 한도에 닿았어요.";
        if (w.contains("api key") || w.contains("api_key") || code == 401)
            return "API 키가 올바르지 않아요.";
        if (w.contains("location")) return "이 지역에서는 쓸 수 없다고 해요. (" + why + ")";
        if (code == 1007 || code == 1008 || code == 400 || code == 403 || code == 404)
            return "구글이 연결을 거절했어요. (" + why + ")";
        return null;
    }

    // ---- 받은 글 정리 (메인 스레드) ----
    private void content(JSONObject c) {
        JSONObject in = c.optJSONObject("inputTranscription"), out = c.optJSONObject("outputTranscription");
        if (in != null) {
            heard.append(in.optString("text"));
            if (heard.length() > 90) {
                int cut = heard.indexOf(" ", heard.length() - 90);
                heard.delete(0, cut < 0 ? heard.length() - 90 : cut + 1);
            }
        }
        JSONObject turn = c.optJSONObject("modelTurn");
        JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i), d = p == null ? null : p.optJSONObject("inlineData");
            if (d != null) events.onVoice(Base64.decode(d.optString("data"), Base64.DEFAULT));
        }
        if (out != null) addText(out.optString("text"));
        if (c.optBoolean("turnComplete") || c.optBoolean("generationComplete")) finishText();
    }

    private void addText(String t) {
        text.append(t);
        int i = 0;
        while (i + 1 < text.length()) {
            boolean stop = ".?!。？！…".indexOf(text.charAt(i)) >= 0 && Character.isWhitespace(text.charAt(i + 1));
            boolean tooLong = i >= 80 && text.charAt(i) == ' ';
            if (stop || tooLong) {
                emit(text.substring(0, i + 1), true);
                text.delete(0, i + 1);
                i = 0;
            } else i++;
        }
        emit(text.toString(), false);
        main.removeCallbacks(idle);
        main.postDelayed(idle, 2500);
    }

    private void finishText() {
        main.removeCallbacks(idle);
        emit(text.toString(), true);
        text.setLength(0);
    }

    private void emit(String s, boolean done) {
        s = s.trim();
        if (!s.isEmpty()) listener.onText(heard.toString().trim(), s, done);
    }
}
