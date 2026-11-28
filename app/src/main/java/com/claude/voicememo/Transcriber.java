package com.claude.voicememo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;

/**
 * 녹음 파일(통화 녹음 등)을 폰 내장(온디바이스) 음성인식으로 텍스트로 바꾼다. Android 13 이상.
 * 1) MediaCodec으로 파일을 16kHz 모노 PCM으로 디코딩  2) SpeechRecognizer에 파일을 오디오 소스로 넘겨 분할 인식
 */
final class Transcriber {
    interface Callback {
        void onProgress(String textSoFar);
        void onDone(String text);
        void onError(String message);
    }

    private static final int RATE = 16000;

    private final Activity a;
    private SpeechRecognizer sr;
    private ParcelFileDescriptor pfd;
    private File pcm;
    private final StringBuilder sb = new StringBuilder();
    private Callback cb;
    private volatile boolean finished, cancelled;

    Transcriber(Activity a) {
        this.a = a;
    }

    static boolean supported(Context c) {
        return Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c);
    }

    void start(final String audioPath, final Callback callback) {
        cb = callback;
        new Thread(new Runnable() {
            public void run() {
                try {
                    final File f = decodeToPcm(audioPath);
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            if (cancelled) { f.delete(); return; }
                            recognize(f);
                        }
                    });
                } catch (final Exception e) {
                    a.runOnUiThread(new Runnable() {
                        public void run() { fail("오디오 파일을 읽을 수 없습니다. (" + e.getMessage() + ")"); }
                    });
                }
            }
        }, "decode").start();
    }

    void cancel() {
        cancelled = true;
        finished = true;
        if (sr != null) {
            try { sr.cancel(); } catch (Exception ignored) {}
        }
        cleanup();
    }

    // ---------- 1. 디코딩 ----------

    private File decodeToPcm(String path) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(path);
        int track = -1;
        MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                track = i;
                fmt = f;
                break;
            }
        }
        if (track < 0) {
            ex.release();
            throw new IOException("오디오 트랙 없음");
        }
        ex.selectTrack(track);
        MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0);
        codec.start();

        int srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        boolean isFloat = false;

        File out = new File(a.getCacheDir(), "stt_" + System.currentTimeMillis() + ".pcm");
        OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16);
        byte[] wb = new byte[2];

        // 선형 보간 리샘플러 상태
        double step = srcRate / (double) RATE;
        double outPos = 0;
        long n = 0;
        float prev = 0;

        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false, outEos = false;
        try {
            while (!outEos && !cancelled) {
                if (!inEos) {
                    int ii = codec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer b = codec.getInputBuffer(ii);
                        int sz = ex.readSampleData(b, 0);
                        if (sz < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            codec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = codec.dequeueOutputBuffer(info, 10000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                    step = srcRate / (double) RATE;
                } else if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        int bytesPerSample = isFloat ? 4 : 2;
                        int frames = info.size / (bytesPerSample * Math.max(1, ch));
                        for (int fI = 0; fI < frames; fI++) {
                            float sum = 0;
                            for (int c = 0; c < ch; c++) {
                                sum += isFloat ? ob.getFloat() * 32767f : ob.getShort();
                            }
                            float s = sum / ch;
                            while (outPos <= n) {
                                float v = n == 0 ? s : prev + (float) ((s - prev) * (outPos - (n - 1)));
                                int iv = Math.max(-32768, Math.min(32767, Math.round(v)));
                                wb[0] = (byte) iv;
                                wb[1] = (byte) (iv >> 8);
                                os.write(wb);
                                outPos += step;
                            }
                            prev = s;
                            n++;
                        }
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                }
            }
            // 끝에 무음 1초: 마지막 문장이 확정되도록
            os.write(new byte[RATE * 2]);
        } finally {
            os.close();
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
            ex.release();
        }
        return out;
    }

    // ---------- 2. 인식 ----------

    private void recognize(File f) {
        pcm = f;
        final Intent i;
        try {
            sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(a);
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR");
            i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd);
            i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE);
            i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            i.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
        } catch (Exception e) {
            fail("음성인식을 시작할 수 없습니다. (" + e.getMessage() + ")");
            return;
        }
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) {}
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onPartialResults(Bundle b) {}
            public void onEvent(int t, Bundle b) {}

            public void onSegmentResults(Bundle b) {
                append(b);
            }

            public void onEndOfSegmentedSession() {
                done();
            }

            public void onResults(Bundle b) {
                append(b);
                done();
            }

            public void onError(int code) {
                if (finished) return;
                if (code == 12 || code == 13) { // 언어 미지원 / 모델 없음
                    if (sb.length() > 0) { done(); return; }
                    try { sr.triggerModelDownload(i); } catch (Exception ignored) {}
                    fail("한국어 음성인식 모델이 없어 내려받기를 요청했어요. 와이파이에서 몇 분 뒤 다시 시도해 주세요.");
                } else if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    if (sb.length() > 0) done();
                    else fail("인식된 말이 없습니다.");
                } else if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    fail("마이크 권한이 필요합니다.");
                } else {
                    if (sb.length() > 0) done();
                    else fail("음성인식 오류가 발생했습니다. (코드 " + code + ")");
                }
            }
        });
        sr.startListening(i);
    }

    private void append(Bundle b) {
        if (b == null || finished) return;
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r == null || r.isEmpty()) return;
        String s = r.get(0).trim();
        if (s.isEmpty()) return;
        if (sb.length() > 0) sb.append(' ');
        sb.append(s);
        if (cb != null) cb.onProgress(sb.toString());
    }

    private void done() {
        if (finished) return;
        finished = true;
        cleanup();
        if (cb != null) cb.onDone(sb.toString().trim());
    }

    private void fail(String msg) {
        if (finished) return;
        finished = true;
        cleanup();
        if (cb != null) cb.onError(msg);
    }

    private void cleanup() {
        if (sr != null) {
            try { sr.destroy(); } catch (Exception ignored) {}
            sr = null;
        }
        if (pfd != null) {
            try { pfd.close(); } catch (Exception ignored) {}
            pfd = null;
        }
        if (pcm != null) {
            pcm.delete();
            pcm = null;
        }
    }
}
