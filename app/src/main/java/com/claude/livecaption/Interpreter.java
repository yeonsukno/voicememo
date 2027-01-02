package com.claude.livecaption;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.io.IOException;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

/** 16kHz 모노 소리 → 외국어 글 → 한국어. feed()는 한 스레드에서만, 결과는 메인 스레드로. */
final class Interpreter {
    static final int RATE = 16000;
    /** 쉬지 않고 말하는 영상에서 자막이 끝없이 길어지지 않게 자르는 길이 */
    private static final int MAX_WORDS = 28;
    private static final long PARTIAL_MS = 600;

    interface Listener { void onText(String source, String korean, boolean done); }

    private final Lang lang;
    private final Listener listener;
    private final Translator translator;
    private final Model model;
    private final Recognizer rec;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastPartial = "";
    private long lastPartialAt;
    private volatile boolean closed;
    // 아래는 메인 스레드 전용: 늦게 도착한 옛 번역이 새 자막을 덮지 않게 한다
    private int seq, shown;
    private boolean partialBusy;

    static Translator translator(Lang l) {
        return Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(l.code).setTargetLanguage(TranslateLanguage.KOREAN).build());
    }
    static DownloadConditions anyNetwork() { return new DownloadConditions.Builder().build(); }

    Interpreter(Context c, Lang lang, Listener listener) throws IOException {
        this.lang = lang;
        this.listener = listener;
        model = new Model(Models.dir(c, lang).getAbsolutePath());
        rec = new Recognizer(model, RATE);
        translator = translator(lang);
    }

    void feed(short[] pcm, int n) {
        if (rec.acceptWaveForm(pcm, n)) { finish(rec.getResult()); return; }
        String p = field(rec.getPartialResult(), "partial");
        if (p.isEmpty() || p.equals(lastPartial)) return;
        if (p.split(" ").length >= MAX_WORDS) { finish(rec.getFinalResult()); return; }
        long now = System.currentTimeMillis();
        if (now - lastPartialAt < PARTIAL_MS) return;
        lastPartial = p;
        lastPartialAt = now;
        send(lang.clean(p), false);
    }

    void flush() { finish(rec.getFinalResult()); }

    private void finish(String json) {
        lastPartial = "";
        String t = field(json, "text");
        // 소형 영어 모델은 잡음을 "the" 하나로 내는 일이 잦다
        if (t.isEmpty() || t.equals("the") || t.equals("huh")) return;
        send(lang.clean(t), true);
    }

    private static String field(String json, String key) {
        try { return new JSONObject(json).optString(key, "").trim(); }
        catch (JSONException e) { return ""; }
    }

    private void send(String src, boolean done) {
        main.post(() -> {
            if (closed || (!done && partialBusy)) return;
            if (!done) partialBusy = true;
            final int id = ++seq;
            translator.translate(src).addOnCompleteListener(r -> {
                if (!done) partialBusy = false;
                if (closed || !r.isSuccessful()) return;
                if (!done && id < shown) return;
                shown = Math.max(shown, id);
                listener.onText(src, r.getResult(), done);
            });
        });
    }

    /** feed()를 부르던 스레드가 끝난 뒤에 부른다. */
    void close() {
        closed = true;
        rec.close();
        model.close();
        main.post(translator::close);
    }
}
