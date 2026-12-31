package com.claude.jibunroad;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;

/** 사진을 바로 세워서, 긴 쪽이 max를 넘지 않게 연다. */
final class Photos {
    static Bitmap load(Context c, Uri uri, int max) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri), (d, info, s) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), big = Math.max(w, h);
                if (big > max) d.setTargetSize(Math.max(1, (int) ((long) w * max / big)), Math.max(1, (int) ((long) h * max / big)));
            });
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= max * 3 / 4) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap b;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o); }
        if (b == null) throw new IOException("사진을 열 수 없음");
        int turn = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in != null) switch (new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                case ExifInterface.ORIENTATION_ROTATE_90: turn = 90; break;
                case ExifInterface.ORIENTATION_ROTATE_180: turn = 180; break;
                case ExifInterface.ORIENTATION_ROTATE_270: turn = 270; break;
                default:
            }
        } catch (IOException ignored) { }   // 회전 정보가 없는 형식
        if (turn == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(turn);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }
    private Photos() {}
}
