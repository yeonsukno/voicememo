package com.claude.jibunroad;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Point;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;

/** 송장 사진 → 받는분 주소. 모두 작업 스레드에서 부른다. */
final class Ocr {
    static final int[] TURNS = {0, 90, 270, 180};
    private final TextRecognizer recognizer = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());

    LabelReader.Found read(Bitmap bmp, int degrees) throws Exception {
        Bitmap b = bmp;
        if (degrees % 360 != 0) {
            Matrix m = new Matrix();
            m.postRotate(degrees);
            b = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        }
        Text t = Tasks.await(recognizer.process(InputImage.fromBitmap(b, 0)));
        List<LabelReader.Line> lines = new ArrayList<>();
        for (Text.TextBlock k : t.getTextBlocks()) for (Text.Line l : k.getLines()) {
            Point[] p = l.getCornerPoints();
            if (p == null || p.length < 4) continue;
            lines.add(new LabelReader.Line(l.getText(), p[0].x, p[0].y, p[1].x, p[1].y, Math.hypot(p[3].x - p[0].x, p[3].y - p[0].y)));
        }
        return LabelReader.read(lines);
    }
    /** 저장된 사진: 방향을 모르므로 돌려 가며 읽는다 */
    LabelReader.Found read(Context c, Uri uri) throws Exception {
        Bitmap bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri), (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int longSide = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            if (longSide > 2600) d.setTargetSize(Math.max(1, info.getSize().getWidth() * 2600 / longSide), Math.max(1, info.getSize().getHeight() * 2600 / longSide));
        });
        return read(bmp);
    }
    LabelReader.Found read(Bitmap bmp) throws Exception {
        LabelReader.Found best = null;
        for (int turn : TURNS) {
            LabelReader.Found f = read(bmp, turn);
            if (f == null) continue;
            if (f.sure) return f;
            if (best == null || f.score > best.score) best = f;
        }
        return best;
    }
    void close() { recognizer.close(); }
}
