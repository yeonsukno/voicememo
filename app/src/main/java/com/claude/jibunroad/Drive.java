package com.claude.jibunroad;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 주행 모드: 지도가 차를 따라가며 진행 방향으로 돌고, 다음 배송지의 거리와 방향을 보여준다. */
final class Drive implements LocationListener {
    private static final int RESUME_MS = 10000, NEAR_M = 50;
    static boolean testing;             // 기기 시험에서 실제 GPS 대신 넣은 위치만 쓴다
    private final MapActivity a;
    private final MapView map;
    final LinearLayout banner;
    private final ImageView arrow;
    private final TextView where, far, speed;
    private final Car car;
    private final Set<Long> announced = new HashSet<>();
    private ValueAnimator anim;
    private TextToSpeech voice;
    private boolean voiceReady;
    boolean on;
    private boolean paused, headingUp, listening;
    private long touched, lastFix;
    private double lat, lon;            // 화면에 그리는 (부드럽게 이어지는) 위치
    private float bearing;
    private double kmh, extra;          // extra: + − 버튼으로 바꾼 확대 정도
    private boolean placed;
    private float downX, downY;

    @SuppressLint("ClickableViewAccessibility")
    Drive(MapActivity a, MapView map) {
        this.a = a;
        this.map = map;
        car = new Car(a);
        headingUp = a.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("headingUp", true);
        banner = Ui.row(a);
        banner.setBackground(Ui.box(a, Ui.BLUE, Ui.BLUE, 14));
        banner.setElevation(Ui.dp(a, 4));
        banner.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 2), Ui.dp(a, 8));
        arrow = Ui.icon(a, R.drawable.ic_up, Color.WHITE, 40);
        banner.addView(arrow);
        LinearLayout words = Ui.column(a);
        words.setPadding(Ui.dp(a, 10), 0, 0, 0);
        far = Ui.text(a, "", 21, Color.WHITE, true);
        where = Ui.text(a, "", 14, Color.WHITE, false);
        words.addView(far);
        words.addView(where);
        words.setOnClickListener(v -> { Store.Item x = next(); if (x != null) a.showCard(x); });
        banner.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        speed = Ui.text(a, "", 14, Color.WHITE, true);
        speed.setGravity(Gravity.CENTER);
        banner.addView(speed);
        banner.addView(Ui.plain(a, R.drawable.ic_close, "주행 모드 끝내기", Color.WHITE, v -> stop()));
        banner.setVisibility(View.GONE);
        int slop = ViewConfiguration.get(a).getScaledTouchSlop();
        map.setOnTouchListener((v, e) -> {
            if (!on) return false;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); }
            if (e.getPointerCount() > 1 || Math.hypot(e.getX() - downX, e.getY() - downY) > slop) pause();
            return false;
        });
    }

    void start() {
        on = true;
        paused = false;
        placed = false;
        extra = 0;
        lastFix = 0;
        announced.clear();
        banner.setVisibility(View.VISIBLE);
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (voice == null) voice = new TextToSpeech(a.getApplicationContext(), s -> {
            voiceReady = s == TextToSpeech.SUCCESS && voice != null && voice.setLanguage(Locale.KOREA) >= TextToSpeech.LANG_AVAILABLE;
        });
        listen();
        show();
        map.removeCallbacks(tick);
        map.postDelayed(tick, 1000);
        a.driveChanged();
    }
    void stop() {
        if (!on) return;
        on = false;
        deaf();
        map.removeCallbacks(tick);
        if (anim != null) anim.cancel();
        banner.setVisibility(View.GONE);
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        map.setMapOrientation(0);
        a.way.clear();
        a.driveChanged();
    }
    /** 손으로 지도를 움직이면 잠시 멈췄다가 10초 뒤 다시 따라간다 */
    void pause() {
        touched = SystemClock.elapsedRealtime();
        if (paused || !on) return;
        paused = true;
        a.driveChanged();
    }
    void resume() {
        paused = false;
        frame(true);
        a.driveChanged();
    }
    void zoomBy(int step) {
        extra = Math.max(-6, Math.min(2, extra + step));
        frame(true);
    }
    boolean following() { return on && !paused; }
    boolean isHeadingUp() { return headingUp; }
    void turnHeading() {
        headingUp = !headingUp;
        a.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putBoolean("headingUp", headingUp).apply();
        resume();
    }
    Overlay overlay() { return car; }

    @SuppressLint("MissingPermission")
    void listen() {
        if (!on || listening || testing) return;
        LocationManager m = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);
        try {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
            listening = true;
            Location k = m.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (k != null && SystemClock.elapsedRealtimeNanos() - k.getElapsedRealtimeNanos() < 20_000_000_000L) onLocationChanged(k);
        } catch (SecurityException | IllegalArgumentException e) { far.setText("위치를 쓸 수 없어요"); }
    }
    void deaf() {
        if (listening) ((LocationManager) a.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(this);
        listening = false;
    }
    void close() {
        stop();
        if (voice != null) { voice.shutdown(); voice = null; }
    }

    @Override public void onLocationChanged(Location k) {
        if (testing || (k.hasAccuracy() && k.getAccuracy() > 60)) return;
        fix(k.getLatitude(), k.getLongitude(), k.hasSpeed() ? k.getSpeed() : 0, k.hasBearing() ? k.getBearing() : -1);
    }
    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }

    /** 새 위치. mps는 초속(m), course는 진행 방향(모르면 -1) */
    void fix(double la, double lo, float mps, float course) {
        if (!on) return;
        lastFix = SystemClock.elapsedRealtime();
        kmh = mps * 3.6;
        // 서 있을 때의 방향은 믿을 수 없어 마지막 방향을 유지한다
        float to = course >= 0 && mps > 1.5f ? course : bearing;
        double fromLat = lat, fromLon = lon;
        float fromB = bearing, turn = ((to - bearing) % 360 + 540) % 360 - 180;
        if (anim != null) anim.cancel();
        if (!placed || Route.meters(new double[]{lat, lon}, new double[]{la, lo}) > 400) {
            lat = la; lon = lo; bearing = to;
            placed = true;
            frame(true);
        } else {
            anim = ValueAnimator.ofFloat(0, 1);
            anim.setDuration(950);
            anim.setInterpolator(new LinearInterpolator());
            long[] drawn = {0};
            anim.addUpdateListener(v -> {
                float f = (float) v.getAnimatedValue();
                lat = fromLat + (la - fromLat) * f;
                lon = fromLon + (lo - fromLon) * f;
                bearing = (fromB + turn * Math.min(1, f * 1.6f) + 360) % 360;
                long now = SystemClock.uptimeMillis();
                if (f < 1 && now - drawn[0] < 32) return;
                drawn[0] = now;
                frame(false);
            });
            anim.start();
        }
        Store.Item x = next();
        if (x != null) a.way.to(x, la, lo); else a.way.clear();
        near(la, lo);
        show();
    }
    private void frame(boolean zoomNow) {
        if (!on || !placed) return;
        if (!paused) {
            double want = (kmh < 35 ? 18 : kmh < 65 ? 17.3 : 16.5) + extra, z = map.getZoomLevelDouble();
            double zoom = zoomNow || Math.abs(want - z) < 0.02 ? want : z + (want - z) * 0.05;
            if (zoom != z) map.getController().setZoom(zoom);
            map.setMapOrientation(headingUp ? -bearing : 0);
            GeoPoint here = new GeoPoint(lat, lon);
            // 앞길이 더 보이게 차를 화면 아래쪽에 둔다
            if (headingUp) here = here.destinationPoint(map.getHeight() * 0.18 * TileSystem.GroundResolution(lat, zoom), bearing);
            map.getController().setCenter(here);
        }
        map.invalidate();
    }

    /** 순서가 있으면 그 첫 곳, 없으면 가장 가까운 곳 */
    private Store.Item next() {
        List<Store.Item> r = Store.route(a);
        if (!r.isEmpty()) return r.get(0);
        Store.Item best = null;
        for (Store.Item x : Store.all(a)) if (x.onMap() && (best == null || dist(x) < dist(best))) best = x;
        return best;
    }
    private double dist(Store.Item x) { return Route.meters(new double[]{lat, lon}, new double[]{x.lat, x.lon}); }
    void show() {
        if (!on) return;
        boolean lost = lastFix == 0 || SystemClock.elapsedRealtime() - lastFix > 8000;
        Store.Item x = next();
        speed.setText(lost ? "" : Math.round(kmh) + "\nkm/h");
        arrow.setVisibility(x == null || lost ? View.GONE : View.VISIBLE);
        where.setVisibility(x == null ? View.GONE : View.VISIBLE);
        if (x != null) where.setText((Store.route(a).isEmpty() ? "가까운 곳 · " : "다음 · ") + tail(x));
        if (lost) { far.setText(lastFix == 0 ? "GPS 신호를 찾는 중…" : "GPS 신호가 약해요"); return; }
        if (x == null) { far.setText("배송지 없음"); return; }
        double d = dist(x);
        RoadPath p = a.way.ready(x);
        far.setText(p == null || p.left() < 40 ? "직선 " + Way.distance(d) : Way.distance(p.left()) + " · " + Way.minutes(p.leftSeconds()));
        // 경로가 있으면 조금 앞의 길 쪽을, 없으면 배송지 쪽을 가리킨다
        double[] aim = p != null && p.left() > 60 ? p.ahead(50) : new double[]{x.lat, x.lon};
        float to = (float) new GeoPoint(lat, lon).bearingTo(new GeoPoint(aim[0], aim[1]));
        arrow.setRotation(to - (headingUp ? bearing : 0));
    }
    private void near(double la, double lo) {
        Store.Item x = next();
        if (x == null || announced.contains(x.id) || Route.meters(new double[]{la, lo}, new double[]{x.lat, x.lon}) > NEAR_M) return;
        announced.add(x.id);
        a.showCard(x);
        if (voiceReady) voice.speak("배송지 근처예요. " + tail(x).replace("-", " 다시 "), TextToSpeech.QUEUE_FLUSH, null, "near");
    }
    /** 읍·면·구 아래만: "용문면 상광길 24-92" → "상광길 24-92" */
    private static String tail(Store.Item x) {
        String s = x.address.replaceFirst("^.*(?:시|군|구|읍|면) ", "");
        return x.detail.isEmpty() ? s : s + " " + x.detail;
    }
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!on) return;
            if (paused && SystemClock.elapsedRealtime() - touched > RESUME_MS) resume();
            show();
            map.postDelayed(this, 1000);
        }
    };

    private final class Car extends Overlay {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path body = new Path();
        private final Point p = new Point();
        private final float d;
        Car(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            body.moveTo(0, -20 * d);
            body.lineTo(15 * d, 16 * d);
            body.lineTo(0, 8 * d);
            body.lineTo(-15 * d, 16 * d);
            body.close();
            fill.setColor(0xFF1E6BE0);
            edge.setColor(Color.WHITE);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeJoin(Paint.Join.ROUND);
            edge.setStrokeWidth(6 * d);
        }
        @Override public void draw(Canvas c, MapView m, boolean shadow) {
            if (shadow || !placed) return;
            m.getProjection().toPixels(new GeoPoint(lat, lon), p);
            c.save();
            c.translate(p.x, p.y);
            c.rotate(bearing);
            c.drawPath(body, edge);
            c.drawPath(body, fill);
            c.restore();
        }
    }
}
