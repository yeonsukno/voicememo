package com.claude.voicememo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** 사진 저장(크기 줄이기·회전 보정), 썸네일, 글자 인식(OCR). */
final class PhotoHelper {
    private static final int MAX_SIDE = 2048;

    interface OcrCallback {
        void onDone(String text);
        void onError(String message);
    }

    private PhotoHelper() {}

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "photos");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File newFile(Context c) {
        return new File(dir(c), "photo_" + System.currentTimeMillis() + ".jpg");
    }

    private interface Src {
        InputStream open() throws IOException;
    }

    /** 갤러리에서 고른 사진을 앱 저장소로 복사(크기 줄이고 방향 바로잡기). 백그라운드 스레드에서 호출. */
    static File importUri(final Context c, final Uri uri) throws IOException {
        File out = newFile(c);
        // 같은 밀리초에 여러 장이 만들어지는 경우 이름이 겹치지 않도록
        while (out.exists()) out = new File(dir(c), "photo_" + System.nanoTime() + ".jpg");
        write(new Src() {
            public InputStream open() throws IOException { return c.getContentResolver().openInputStream(uri); }
        }, out);
        return out;
    }

    /** 카메라가 저장한 원본 파일을 같은 자리에 줄여서 다시 저장. 백그라운드 스레드에서 호출. */
    static void normalize(final File f) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        write(new Src() {
            public InputStream open() throws IOException { return new java.io.FileInputStream(f); }
        }, tmp);
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("rename failed");
        }
    }

    private static void write(Src src, File out) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        InputStream in = src.open();
        if (in == null) throw new IOException("no stream");
        try { BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("not an image");

        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample(o.outWidth, o.outHeight, MAX_SIDE);
        in = src.open();
        Bitmap bm;
        try { bm = BitmapFactory.decodeStream(in, null, o2); } finally { in.close(); }
        if (bm == null) throw new IOException("decode failed");

        int deg = 0;
        try {
            in = src.open();
            try { deg = degrees(new ExifInterface(in)); } finally { in.close(); }
        } catch (Exception ignored) {}

        bm = scaleRotate(bm, MAX_SIDE, deg);
        FileOutputStream fo = new FileOutputStream(out);
        try {
            bm.compress(Bitmap.CompressFormat.JPEG, 88, fo);
        } finally {
            fo.close();
            bm.recycle();
        }
    }

    private static int degrees(ExifInterface e) {
        switch (e.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            case ExifInterface.ORIENTATION_ROTATE_90: return 90;
            case ExifInterface.ORIENTATION_ROTATE_180: return 180;
            case ExifInterface.ORIENTATION_ROTATE_270: return 270;
            default: return 0;
        }
    }

    private static int sample(int w, int h, int max) {
        int s = 1;
        while (Math.max(w, h) / (s * 2) >= max) s *= 2;
        return s;
    }

    private static Bitmap scaleRotate(Bitmap bm, int max, int deg) {
        float scale = Math.min(1f, (float) max / Math.max(bm.getWidth(), bm.getHeight()));
        if (scale >= 1f && deg == 0) return bm;
        Matrix m = new Matrix();
        if (scale < 1f) m.postScale(scale, scale);
        if (deg != 0) m.postRotate(deg);
        Bitmap r = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
        if (r != bm) bm.recycle();
        return r;
    }

    /** 화면 표시용으로 maxPx 크기 정도로 줄여 읽기. */
    static Bitmap load(String path, int maxPx) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0) return null;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample(o.outWidth, o.outHeight, maxPx);
        return BitmapFactory.decodeFile(path, o2);
    }

    // ---------- OCR ----------

    private static TextRecognizer recognizer;

    /** 사진 속 글자(한국어·영어)를 인식. 기기 안에서 처리되며 인터넷이 필요 없다. 결과는 메인 스레드로 전달. */
    static void ocr(final String path, final OcrCallback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                final Bitmap bm = load(path, MAX_SIDE);
                main.post(new Runnable() {
                    public void run() {
                        if (bm == null) {
                            cb.onError("사진을 읽을 수 없어요.");
                            return;
                        }
                        try {
                            if (recognizer == null) {
                                recognizer = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
                            }
                            recognizer.process(InputImage.fromBitmap(bm, 0))
                                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                                        public void onSuccess(Text t) { cb.onDone(t.getText().trim()); }
                                    })
                                    .addOnFailureListener(new OnFailureListener() {
                                        public void onFailure(Exception e) { cb.onError("글자 인식에 실패했어요.\n" + e.getMessage()); }
                                    });
                        } catch (Throwable e) {
                            cb.onError("글자 인식을 시작할 수 없어요.\n" + e.getMessage());
                        }
                    }
                });
            }
        }).start();
    }
}
