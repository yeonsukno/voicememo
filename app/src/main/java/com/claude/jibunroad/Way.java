package com.claude.jibunroad;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.osmdroid.config.Configuration;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 목적지까지의 도로 경로를 받아 녹색 선으로 그린다.
 * 공용 서버(FOSSGIS OSRM)라서 꼭 필요할 때만, 15초에 한 번을 넘지 않게 묻는다.
 */
final class Way extends Overlay {
    private static final int OFF_M = 60, AGAIN_MS = 15000;
    static String testBody;     // 기기 시험용 응답
    static int asked;           // 시험에서 요청 횟수를 센다
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), edge, dots;
    private RoadPath path;
    private long goal = -1, askedAt = -AGAIN_MS;
    private double gLat, gLon, fromLat, fromLon;
    private int offCount, seq;
    private boolean waiting, failed;

    Way(Context c, Runnable changed) {
        this.changed = changed;
        float d = c.getResources().getDisplayMetrics().density;
        line.setColor(0xFF12A150);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(7 * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        dots = new Paint(line);
        dots.setStrokeWidth(4 * d);
        dots.setPathEffect(new DashPathEffect(new float[]{1 * d, 8 * d}, 0));
        edge = new Paint(line);
        edge.setColor(Color.WHITE);
        edge.setStrokeWidth(10 * d);
    }
    /** x까지의 경로를 보여준다. 위치가 바뀔 때마다 불러도 된다 */
    void to(Store.Item x, double lat, double lon) {
        if (goal != x.id || gLat != x.lat || gLon != x.lon) {
            clear();
            goal = x.id;
            gLat = x.lat;
            gLon = x.lon;
            ask(lat, lon, 1100);
            return;
        }
        if (path == null) { if (failed) ask(lat, lon, AGAIN_MS); return; }
        path.locate(lat, lon);
        offCount = path.off > OFF_M ? offCount + 1 : 0;
        // 세 번 연속 벗어났을 때만 다시 찾는다. 도착지 근처에서는 묻지 않는다
        if (offCount >= 3 && Route.meters(new double[]{lat, lon}, new double[]{gLat, gLon}) > 80) ask(lat, lon, AGAIN_MS);
    }
    void clear() {
        seq++;
        goal = -1;
        path = null;
        waiting = failed = false;
        offCount = 0;
    }
    void close() { clear(); io.shutdownNow(); }
    /** x로 가는 경로. 아직 없거나 길을 벗어났으면 null */
    RoadPath ready(Store.Item x) { return x != null && x.id == goal && offCount < 3 ? path : null; }
    boolean visible() { return path != null; }

    private void ask(double lat, double lon, long gap) {
        long now = SystemClock.elapsedRealtime();
        if (waiting) return;
        long wait = Math.max(0, askedAt + gap - now);
        if (gap == AGAIN_MS && wait > 0) return;
        waiting = true;
        int my = ++seq;
        fromLat = lat;
        fromLon = lon;
        main.postDelayed(() -> {
            if (my != seq) return;
            askedAt = SystemClock.elapsedRealtime();
            String url = String.format(Locale.US, "https://routing.openstreetmap.de/routed-car/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=polyline&steps=false", fromLon, fromLat, gLon, gLat);
            io.execute(() -> {
                RoadPath p = null;
                try { p = RoadPath.parse(get(url)); } catch (Exception e) { Log.w("JRTEST", "경로 실패: " + e); }
                RoadPath got = p;
                main.post(() -> {
                    if (my != seq) return;
                    waiting = false;
                    failed = got == null;
                    if (got != null) { path = got; offCount = 0; path.locate(fromLat, fromLon); }
                    changed.run();
                });
            });
        }, wait);
    }
    private static String get(String url) throws IOException {
        asked++;
        if (testBody != null) return testBody;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", Configuration.getInstance().getUserAgentValue());
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }

    private final Path drawn = new Path();
    private final Point p = new Point();
    /** 지나온 부분은 빼고, 지금 위치부터 목적지까지만 그린다 */
    @Override public void draw(Canvas c, MapView m, boolean shadow) {
        if (shadow || path == null) return;
        Projection pr = m.getProjection();
        drawn.rewind();
        pr.toPixels(new GeoPoint(path.la, path.lo), p);
        drawn.moveTo(p.x, p.y);
        for (int i = path.seg + 1; i < path.pts.length; i++) {
            pr.toPixels(new GeoPoint(path.pts[i][0], path.pts[i][1]), p);
            drawn.lineTo(p.x, p.y);
        }
        int endX = p.x, endY = p.y;
        c.drawPath(drawn, edge);
        c.drawPath(drawn, line);
        // 차로가 끝난 곳에서 핀까지는 점선으로 잇는다
        pr.toPixels(new GeoPoint(gLat, gLon), p);
        drawn.rewind();
        drawn.moveTo(endX, endY);
        drawn.lineTo(p.x, p.y);
        c.drawPath(drawn, dots);
    }
    static String distance(double m) { return m < 1000 ? Math.round(m / 10) * 10 + "m" : String.format(Locale.KOREA, "%.1fkm", m / 1000); }
    static String minutes(double s) {
        long m = Math.max(1, Math.round(s / 60));
        return m < 60 ? m + "분" : m / 60 + "시간 " + m % 60 + "분";
    }
}
