package com.claude.livecaption;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 음성인식 모델 내려받기. 다 풀린 뒤에만 최종 이름으로 옮겨서 중간에 끊겨도 안전하다. */
final class Models {
    interface Progress { void at(int percent); }

    static File dir(Context c, Lang l) { return new File(c.getFilesDir(), "models/" + l.model); }
    static boolean ready(Context c, Lang l) { return dir(c, l).isDirectory(); }

    static void download(Context c, Lang l, Progress p) throws IOException {
        File out = dir(c, l), tmp = new File(c.getCacheDir(), "model_tmp");
        delete(tmp);
        HttpURLConnection h = (HttpURLConnection) new URL(l.url()).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(30000);
        try {
            if (h.getResponseCode() != 200) throw new IOException("서버 응답 " + h.getResponseCode());
            final long total = h.getContentLengthLong();
            final long[] got = {0};
            final int[] last = {-1};
            InputStream counted = new FilterInputStream(h.getInputStream()) {
                @Override public int read() throws IOException {
                    int b = super.read(); if (b >= 0) add(1); return b;
                }
                @Override public int read(byte[] b, int o, int n) throws IOException {
                    int r = super.read(b, o, n); if (r > 0) add(r); return r;
                }
                void add(int n) {
                    got[0] += n;
                    int pc = total > 0 ? (int) (got[0] * 100 / total) : 0;
                    if (pc != last[0]) { last[0] = pc; p.at(pc); }
                }
            };
            unzip(counted, tmp);
            if (total > 0 && got[0] < total / 2) throw new IOException("내려받기가 중간에 끊겼어요");
        } finally { h.disconnect(); }
        File top = new File(tmp, l.model);
        if (!top.isDirectory()) throw new IOException("모델 파일이 올바르지 않아요");
        out.getParentFile().mkdirs();
        delete(out);
        if (!top.renameTo(out)) throw new IOException("저장 공간에 쓸 수 없어요");
        delete(tmp);
    }

    private static void unzip(InputStream in, File dst) throws IOException {
        String root = dst.getCanonicalPath() + File.separator;
        byte[] buf = new byte[65536];
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 65536))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                File f = new File(dst, e.getName());
                if (!(f.getCanonicalPath() + File.separator).startsWith(root)) throw new IOException("잘못된 압축 파일");
                if (e.isDirectory()) { f.mkdirs(); continue; }
                f.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(f)) {
                    int n;
                    while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
                }
            }
        }
    }

    static void delete(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File x : k) delete(x);
        f.delete();
    }
}
