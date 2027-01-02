package com.claude.jibunroad;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.InputStream;

@RunWith(AndroidJUnit4.class)
public class DeviceTest {
    private final Instrumentation in = InstrumentationRegistry.getInstrumentation();
    private final Context c = in.getTargetContext();
    private final UiDevice ui = UiDevice.getInstance(in);

    private LabelReader.Found read(Ocr ocr, String name) throws Exception {
        try (InputStream s = in.getContext().getAssets().open(name)) {
            Bitmap b = BitmapFactory.decodeStream(s);
            long t = System.currentTimeMillis();
            LabelReader.Found f = ocr.read(b);
            Log.i("JRTEST", name + " => " + (f == null ? "null" : f.address + " sure=" + f.sure) + " " + (System.currentTimeMillis() - t) + "ms");
            return f;
        }
    }
    private void shot(String n) throws Exception {
        Thread.sleep(1500);
        ui.takeScreenshot(new File(c.getFilesDir(), n + ".png"));
    }
    /** 두 줄짜리 글자에서도 찾는다 */
    private static androidx.test.uiautomator.BySelector has(String s) {
        return By.text(java.util.regex.Pattern.compile(".*" + java.util.regex.Pattern.quote(s) + ".*", java.util.regex.Pattern.DOTALL));
    }
    private void menu(String s) { press(By.desc(s), s); }
    private void tap(String s) { press(has(s), s); }
    private void press(androidx.test.uiautomator.BySelector q, String s) {
        // 느린 가상 폰에서 뜨는 시스템 멈춤 안내는 닫고 계속한다
        for (int i = 0; i < 5 && ui.hasObject(By.textContains("System UI isn")); i++) {
            if (ui.hasObject(By.text("Wait"))) ui.findObject(By.text("Wait")).click();
            android.os.SystemClock.sleep(4000);
        }
        if (!ui.wait(Until.hasObject(q), 8000)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            try { ui.dumpWindowHierarchy(o); shot("fail"); } catch (Exception ignored) { }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("text=\"([^\"]+)\"").matcher(o.toString());
            StringBuilder b = new StringBuilder();
            while (m.find()) b.append('[').append(m.group(1)).append(']');
            Log.i("JRTEST", "screen: " + b);
            assertTrue(s, false);
        }
        ui.findObject(q).click();
    }
    private static android.view.View find(android.view.View v) {
        if (v instanceof org.osmdroid.views.MapView) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            android.view.View r = find(((android.view.ViewGroup) v).getChildAt(i));
            if (r != null) return r;
        }
        return null;
    }
    private void open(Class<?> k) { c.startActivity(new Intent(c, k).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }

    private void log(String s) {
        StringBuilder b = new StringBuilder("route " + s + ":");
        for (Store.Item x : Store.route(c)) b.append(" > ").append(x.address.replaceFirst(".* (\\S+ \\S+)$", "$1"));
        Log.i("JRTEST", b.toString());
    }
    @Test public void all() throws Exception {
        for (java.net.InetAddress ia : java.net.InetAddress.getAllByName("routing.openstreetmap.de")) {
            try (java.net.Socket k = new java.net.Socket()) {
                k.connect(new java.net.InetSocketAddress(ia, 443), 6000);
                javax.net.ssl.SSLSocket t = (javax.net.ssl.SSLSocket) ((javax.net.ssl.SSLSocketFactory) javax.net.ssl.SSLSocketFactory.getDefault()).createSocket(k, "routing.openstreetmap.de", 443, true);
                t.startHandshake();
                Log.i("JRTEST", "net " + ia + " ok " + t.getSession().getProtocol() + " " + t.getSession().getCipherSuite());
            } catch (Exception e) { Log.i("JRTEST", "net " + ia + " " + e + " / " + e.getCause()); }
        }
        Ocr ocr = new Ocr();
        LabelReader.Found a = read(ocr, "label_a.jpg"), b = read(ocr, "label_b.jpg");
        assertNotNull(a);
        assertNotNull(b);
        assertEquals("경기도 양평군 양평읍 군청앞길 2", a.address);
        assertEquals("서울특별시 강남구 학동로 426", b.address);
        assertTrue(a.sure && b.sure);
        LabelReader.Found j = read(ocr, "label_c.jpg");
        assertNotNull(j);
        assertEquals("서울특별시 강남구 삼성동 16-1", j.address);
        assertTrue(j.sure);
        ocr.close();
        for (String s : new String[]{"서울특별시 강남구 삼성동 16-1", "양평군 용문면 다문리 763"})
            for (android.location.Address k : Locator.geocode(c, s)) {
                Log.i("JRTEST", "forward " + s + " -> " + k.getAddressLine(0));
                for (android.location.Address n : new android.location.Geocoder(c, java.util.Locale.KOREA).getFromLocation(k.getLatitude(), k.getLongitude(), 5))
                    Log.i("JRTEST", "  reverse " + n.getAddressLine(0) + " " + n.getPostalCode());
            }
        for (String s : new String[]{"서울특별시 강남구 삼성동 16-1", "경기도 양평군 양평읍 양근리 448-9", "양평군 용문면 다문리 763", "양평군 용문면 신점리 산 99-1"}) {
            Store.Item t = Store.add(c, LabelReader.parse(s));
            Locator.locate(c, t);
            for (int i = 0; i < 25 && t.state == Store.PENDING; i++) Thread.sleep(1000);
            Log.i("JRTEST", "jibun " + t.address + " state=" + t.state + " " + t.lat + "," + t.lon + " " + t.note);
            Store.remove(t);
        }

        open(MainActivity.class);
        Thread.sleep(5000);
        shot("1_main");
        open(MapActivity.class);
        shot("2_empty");
        Store.Item x = Store.add(c, a), y = Store.add(c, b);
        Locator.locate(c, x);
        Locator.locate(c, y);
        for (int i = 0; i < 60 && (x.state == Store.PENDING || y.state == Store.PENDING); i++) Thread.sleep(1000);
        for (Store.Item i : new Store.Item[]{x, y}) Log.i("JRTEST", i.address + " state=" + i.state + " " + i.lat + "," + i.lon + " " + i.note);
        // 에뮬레이터에 위치 찾기가 없을 때도 지도 화면은 확인한다
        if (!x.onMap()) { x.lat = 37.4917; x.lon = 127.4875; x.state = Store.APPROX; }
        if (!y.onMap()) { y.lat = 37.5173; y.lon = 127.0473; y.state = Store.APPROX; }
        Store.save();
        Thread.sleep(6000);
        menu("배송 목록");
        shot("3_list");
        tap("군청앞길");
        Thread.sleep(8000);
        shot("4_card");
        menu("배송완료");
        shot("5_done");
        assertEquals(1, Store.all(c).size());
        tap("되돌리기");
        Thread.sleep(1000);
        assertEquals(2, Store.all(c).size());
        menu("전체 보기");
        Thread.sleep(6000);
        shot("6_fit");
        menu("송장 스캔");
        Thread.sleep(6000);
        shot("7_scan");
        tap("지도 보기");
        shot("8_back");
        assertEquals("경기도 양평군", Store.region(c));
        in.runOnMainSync(() -> {
            for (android.app.Activity k : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED))
                if (k instanceof MapActivity) ((MapActivity) k).heard(java.util.Arrays.asList("용문면 다문리 칠백육십삼"));
        });
        Thread.sleep(9000);
        shot("9_nokey");
        tap("그대로 추가");
        Thread.sleep(4000);
        assertNotNull(Store.find(c, "경기도 양평군 용문면 다문리 763", ""));
        // 승인키가 있을 때의 후보 (서버 응답은 시험용)
        String one = "{\"roadAddr\":\"경기도 양평군 용문면 %s (다문리)\",\"jibunAddr\":\"경기도 양평군 용문면 다문리 %s\",\"zipNo\":\"12519\",\"bdNm\":\"\",\"relJibun\":\"\",\"rn\":\"용문로\",\"buldMnnm\":\"%s\",\"buldSlno\":\"0\",\"lnbrMnnm\":\"%s\",\"lnbrSlno\":\"0\",\"mtYn\":\"0\"}";
        JusoApi.testBody = "{\"results\":{\"common\":{\"errorCode\":\"0\",\"totalCount\":\"2\"},\"juso\":["
            + String.format(one, "용문로 11", "764", "11", "764") + "," + String.format(one, "용문로 12", "765", "12", "765") + "]}}";
        c.getSharedPreferences("app", 0).edit().putString("key", "TEST").commit();
        menu("주소 입력");
        assertTrue(ui.wait(Until.hasObject(By.clazz("android.widget.EditText")), 5000));
        ui.findObject(By.clazz("android.widget.EditText")).setText("다문리 765");
        assertTrue(ui.wait(Until.hasObject(By.textContains("도로명 후보 ·")), 8000));
        shot("a_key");
        tap("용문로 12");
        Thread.sleep(2000);
        assertNotNull(Store.find(c, "경기도 양평군 용문면 용문로 12", ""));
        JusoApi.testBody = null;
        for (Store.Item k : Store.all(c)) if (k.address.endsWith("용문로 12")) { k.lat = 37.4850; k.lon = 127.5930; k.state = Store.EXACT; }
        Store.save();
        menu("배송 순서");
        tap("첫 배송지 직접");
        shot("r1_pick");
        tap("학동로 426");
        Thread.sleep(6000);
        log("picked");
        assertTrue(Store.route(c).get(0).address.endsWith("학동로 426"));
        assertTrue(Store.route(c).get(1).address.endsWith("군청앞길 2"));
        menu("배송 순서");
        tap("내 위치에서 출발");
        for (int i = 0; i < 20 && !Store.route(c).get(0).address.endsWith("군청앞길 2"); i++) Thread.sleep(1000);
        log("here");
        Thread.sleep(5000);
        shot("r2_route");
        assertEquals(4, Store.route(c).size());
        assertTrue(Store.route(c).get(0).address.endsWith("군청앞길 2"));
        assertTrue(Store.route(c).get(3).address.endsWith("학동로 426"));
        menu("배송완료");
        Thread.sleep(5000);
        shot("r3_next");
        assertEquals(3, Store.route(c).size());
        assertTrue(ui.hasObject(By.textContains("다음 배송지")));
        menu("순서 변경");
        shot("r4_rank");
        tap("3번째");
        Thread.sleep(1000);
        log("moved");
        menu("배송 목록");
        shot("r5_list");
        ui.pressBack();
        // 위성사진: 키 없음 → 안내, 틀린 키 → 되돌림, 되는 키 → 시험용 공개 위성 타일(NASA)로 겹침 확인
        menu("위성사진 보기");
        shot("s1_nokey");
        tap("닫기");
        try { Log.i("JRTEST", "vworld wrong key works=" + Vworld.works("TEST")); } catch (java.io.IOException e) { Log.i("JRTEST", "vworld unreachable " + e); }
        Vworld.satellite = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/BlueMarble_ShadedRelief_Bathymetry/default/GoogleMapsCompatible_Level8/{z}/{y}/{x}.jpeg";
        Vworld.hybrid = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/Reference_Features_15m/default/GoogleMapsCompatible_Level13/{z}/{y}/{x}.png";
        c.getSharedPreferences("app", 0).edit().putString("vworldKey", "TEST").commit();
        menu("전체 보기");
        ui.findObject(By.desc("위성사진 보기")).click();
        assertTrue(ui.wait(Until.hasObject(By.desc("일반지도 보기")), 25000));
        for (int i = 0; i < 2; i++) { ui.findObject(By.clazz("org.osmdroid.views.MapView")); Thread.sleep(4000); }
        shot("s2_sat");
        ui.findObject(By.desc("일반지도 보기")).click();
        assertTrue(ui.wait(Until.hasObject(By.desc("위성사진 보기")), 5000));
        Thread.sleep(3000);
        shot("s3_back");
        // 주행 모드: 먼저 가상 GPS, 다음은 움직이는 위치를 직접 넣는다
        menu("카드 닫기");
        menu("내 위치");
        Log.i("JRTEST", "drive real gps " + ui.wait(Until.hasObject(By.text("다음 · 다문리 763")), 40000)
            + " road " + ui.wait(Until.hasObject(By.text(java.util.regex.Pattern.compile("[\\d.]+k?m · .*분"))), 20000) + " asked " + Way.asked);
        menu("전체 보기");
        Thread.sleep(3000);
        shot("w1_fit");
        Drive.testing = true;
        int askedBefore = Way.asked;
        Store.Item goal = Store.route(c).get(0);
        MapActivity[] at = new MapActivity[1];
        in.runOnMainSync(() -> {
            for (android.app.Activity k : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) if (k instanceof MapActivity) at[0] = (MapActivity) k;
        });
        for (int i = 10; i >= 0; i--) {     // 남서쪽에서 북동쪽으로 다가간다
            double off = i * 0.00012;
            in.runOnMainSync(() -> at[0].drive.fix(goal.lat - off, goal.lon - off * 1.26, 11f, 45f));
            Thread.sleep(1000);
            if (i == 6) { Thread.sleep(4000); in.runOnMainSync(() -> at[0].drive.fix(goal.lat - off, goal.lon - off * 1.26, 11f, 45f)); shot("d1_drive"); }
        }
        shot("d2_near");
        org.osmdroid.views.MapView mv = (org.osmdroid.views.MapView) find(at[0].getWindow().getDecorView());
        double z0 = mv.getZoomLevelDouble();
        menu("축소");
        Thread.sleep(1000);
        in.runOnMainSync(() -> at[0].drive.fix(goal.lat, goal.lon, 11f, 45f));
        Thread.sleep(1500);
        Log.i("JRTEST", "drive zoom " + z0 + " -> " + mv.getZoomLevelDouble());
        assertTrue(mv.getZoomLevelDouble() < z0 - 0.5);
        menu("확대");
        Thread.sleep(1000);
        assertTrue(at[0].drive.following());
        Log.i("JRTEST", "asked after drive " + Way.asked);
        assertTrue(Way.asked - askedBefore <= 3);
        assertTrue(at[0].drive.following());
        assertTrue(ui.hasObject(By.desc("배송완료")));
        int before = Store.all(c).size();
        menu("배송완료");
        Thread.sleep(1500);
        assertEquals(before - 1, Store.all(c).size());
        menu("북쪽을 위로");
        Thread.sleep(1500);
        shot("d3_north");
        menu("진행 방향을 위로");
        ui.swipe(ui.getDisplayWidth() / 2, ui.getDisplayHeight() / 2, ui.getDisplayWidth() / 2, ui.getDisplayHeight() / 3, 20);
        assertTrue(ui.wait(Until.hasObject(By.desc("다시 따라가기")), 4000));
        assertTrue(ui.wait(Until.hasObject(By.desc("주행 모드 끄기")), 15000));
        menu("주행 모드 끝내기");
        assertTrue(ui.wait(Until.hasObject(By.desc("내 위치")), 4000));
        Drive.testing = false;
        double z1 = mv.getZoomLevelDouble();
        menu("축소");
        Thread.sleep(1500);
        double z2 = mv.getZoomLevelDouble();
        menu("확대");
        Thread.sleep(1500);
        Log.i("JRTEST", "zoom " + z1 + " -> " + z2 + " -> " + mv.getZoomLevelDouble());
        assertTrue(z2 < z1 - 0.5 && mv.getZoomLevelDouble() > z2 + 0.5);
        shot("z_zoom");
        menu("배송 목록");
        tap("학동로 426");
        Log.i("JRTEST", "card road " + ui.wait(Until.hasObject(By.textStartsWith("도로로")), 20000));
        menu("전체 보기");
        Thread.sleep(3000);
        shot("w2_card");
        c.getSharedPreferences("app", 0).edit().remove("vworldKey").commit();
        c.getSharedPreferences("app", 0).edit().remove("key").commit();
        open(MainActivity.class);
        assertTrue(ui.wait(Until.hasObject(By.clazz("android.widget.EditText")), 8000));
        ui.findObject(By.clazz("android.widget.EditText")).setText("서울 강남구 삼성동 16-1");
        Thread.sleep(9000);
        shot("b_main");
        if (ui.hasObject(By.textContains("도로명 후보 ·"))) { tap("학동로 426"); shot("c_picked"); }
        android.content.pm.ResolveInfo r = c.getPackageManager().resolveActivity(new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0);
        Log.i("JRTEST", "speech app " + (r == null ? "none" : r.activityInfo.packageName));
    }
}
