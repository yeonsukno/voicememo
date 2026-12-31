package com.claude.jibunroad;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 배송할 곳 목록. 이 폰에만 저장하고, 배송완료하면 지운다. */
final class Store {
    static final int PENDING = 0, EXACT = 1, APPROX = 2, MISSING = 3;
    static final class Item {
        long id;
        String address = "", number = "", detail = "", note = "";
        String other = "";   // 도로명으로 찍었으면 지번, 지번으로 찍었으면 도로명
        double lat, lon;
        int state = PENDING, count = 1;
        boolean sure = true;
        boolean onMap() { return state == EXACT || state == APPROX; }
        String full() { return address + (detail.isEmpty() ? "" : " " + detail); }
    }
    private static List<Item> items;
    private static Context app;

    static synchronized List<Item> all(Context c) {
        if (items == null) {
            app = c.getApplicationContext();
            items = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(app.getSharedPreferences("delivery", Context.MODE_PRIVATE).getString("items", "[]"));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    Item x = new Item();
                    x.id = o.getLong("id");
                    x.address = o.getString("address");
                    x.number = o.optString("number");
                    x.detail = o.optString("detail");
                    x.note = o.optString("note");
                    x.other = o.optString("other");
                    x.lat = o.optDouble("lat", 0);
                    x.lon = o.optDouble("lon", 0);
                    x.state = o.optInt("state");
                    x.count = o.optInt("count", 1);
                    x.sure = o.optBoolean("sure", true);
                    items.add(x);
                }
            } catch (JSONException ignored) { }
        }
        return new ArrayList<>(items);
    }
    static synchronized Item find(Context c, String address, String detail) {
        for (Item x : all(c)) if (x.address.equals(address) && x.detail.equals(detail)) return x;
        return null;
    }
    static synchronized Item add(Context c, LabelReader.Found f) {
        all(c);
        Item x = new Item();
        x.id = System.currentTimeMillis();
        for (Item y : items) if (y.id >= x.id) x.id = y.id + 1;
        x.address = f.address;
        x.number = f.number;
        x.detail = f.detail;
        x.sure = f.sure;
        items.add(x);
        save();
        // 처음 등록한 시·군을 평소 배송 지역으로 기억해, 다음부터는 빼고 말해도 되게 한다
        String r = Speech.regionOf(x.address);
        if (x.sure && !r.isEmpty() && region(c).isEmpty()) setRegion(c, r);
        return x;
    }
    static String region(Context c) { return c.getSharedPreferences("app", Context.MODE_PRIVATE).getString("region", ""); }
    static void setRegion(Context c, String r) { c.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("region", r).apply(); }
    static synchronized void restore(Item x) { items.add(x); save(); }
    static synchronized void remove(Item x) { items.remove(x); save(); }
    static synchronized boolean has(Item x) { return items.contains(x); }
    static synchronized void save() {
        JSONArray a = new JSONArray();
        try {
            for (Item x : items) a.put(new JSONObject().put("id", x.id).put("address", x.address).put("number", x.number)
                .put("detail", x.detail).put("note", x.note).put("other", x.other).put("lat", x.lat).put("lon", x.lon)
                .put("state", x.state).put("count", x.count).put("sure", x.sure));
        } catch (JSONException ignored) { return; }
        app.getSharedPreferences("delivery", Context.MODE_PRIVATE).edit().putString("items", a.toString()).apply();
    }
    private Store() {}
}
