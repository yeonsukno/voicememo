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
    private void tap(String s) {
        if (!ui.wait(Until.hasObject(By.textContains(s)), 8000)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            try { ui.dumpWindowHierarchy(o); shot("fail"); } catch (Exception ignored) { }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("text=\"([^\"]+)\"").matcher(o.toString());
            StringBuilder b = new StringBuilder();
            while (m.find()) b.append('[').append(m.group(1)).append(']');
            Log.i("JRTEST", "screen: " + b);
            assertTrue(s, false);
        }
        ui.findObject(By.textContains(s)).click();
    }
    private void open(Class<?> k) { c.startActivity(new Intent(c, k).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }

    @Test public void all() throws Exception {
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
        tap("목록");
        shot("3_list");
        tap("군청앞길");
        Thread.sleep(8000);
        shot("4_card");
        tap("배송완료");
        shot("5_done");
        assertEquals(1, Store.all(c).size());
        tap("되돌리기");
        Thread.sleep(1000);
        assertEquals(2, Store.all(c).size());
        tap("전체 보기");
        Thread.sleep(6000);
        shot("6_fit");
        tap("송장 스캔");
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
        shot("9_voice");
        tap("지도에 추가");
        Thread.sleep(8000);
        assertNotNull(Store.find(c, "경기도 양평군 용문면 다문리 763", ""));
        shot("a_added");
        android.content.pm.ResolveInfo r = c.getPackageManager().resolveActivity(new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0);
        Log.i("JRTEST", "speech app " + (r == null ? "none" : r.activityInfo.packageName));
    }
}
