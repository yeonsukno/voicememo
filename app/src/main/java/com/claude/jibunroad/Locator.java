package com.claude.jibunroad;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/** 주소의 위치를 찾는다. 좌표 승인키가 있으면 건물 출입구 좌표, 없으면 폰에 있는 구글 위치 찾기를 쓴다. */
final class Locator {
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    static Runnable onChange;

    static void locatePending(Context c) {
        for (Store.Item x : Store.all(c)) if (x.state == Store.PENDING) locate(c, x);
    }
    static void locate(Context c, Store.Item x) {
        Context app = c.getApplicationContext();
        io.execute(() -> {
            if (x.state != Store.PENDING || !Store.has(x)) return;
            String asked = x.address;
            Store.Item r = new Store.Item();
            r.address = asked;
            resolve(app, r);
            main.post(() -> {
                // 찾는 사이에 주소를 고쳤거나 지웠으면 버린다
                if (!Store.has(x) || !x.address.equals(asked) || x.state != Store.PENDING) return;
                x.address = r.address;
                x.lat = r.lat; x.lon = r.lon; x.state = r.state; x.note = r.note; x.other = r.other;
                Store.save();
                if (onChange != null) onChange.run();
            });
        });
    }

    private static void resolve(Context c, Store.Item x) {
        SharedPreferences p = c.getSharedPreferences("app", Context.MODE_PRIVATE);
        String key = p.getString("key", ""), ckey = p.getString("coordKey", "");
        boolean checked = false;
        if (!key.isEmpty()) {
            try {
                List<JusoApi.Addr> l;
                List<JibunExtractor.Jibun> jibun = JibunExtractor.extract(x.address);
                if (jibun.isEmpty()) l = JusoApi.road(key, x.address);
                else {
                    JusoApi.Result r = JusoApi.lookup(key, x.address);
                    l = r.exact ? r.list : new java.util.ArrayList<>();
                }
                if (l.size() == 1) {
                    checked = true;
                    x.other = jibun.isEmpty() ? "지번: " + l.get(0).jibun : "도로명: " + l.get(0).road;
                    if (!ckey.isEmpty()) {
                        double[] at = JusoApi.coord(ckey, l.get(0));
                        if (at != null) { x.lat = at[0]; x.lon = at[1]; x.state = Store.EXACT; return; }
                    }
                } else x.note = l.isEmpty() ? "주소 목록에 없는 주소예요. 송장과 같은지 확인하세요."
                                            : "같은 주소가 여러 곳이에요. 송장과 같은지 확인하세요.";
            } catch (JusoApi.ApiException e) {
                x.note = e.badKey ? "승인키를 확인하세요. " + e.getMessage() : e.getMessage();
            } catch (Exception e) {
                x.note = "주소 확인 서버에 연결하지 못했어요.";
            }
        }
        try {
            if (!Geocoder.isPresent()) throw new IOException();
            List<Address> l = geocode(c, x.address);
            if (l != null) for (Address a : l) {
                if (!a.hasLatitude() || a.getLatitude() < 33 || a.getLatitude() > 39 || a.getLongitude() < 124 || a.getLongitude() > 132) continue;
                boolean exact = matches(x.address, a);
                if (exact || x.state == Store.PENDING) {
                    x.lat = a.getLatitude();
                    x.lon = a.getLongitude();
                    x.state = exact ? Store.EXACT : Store.APPROX;
                }
                if (exact) break;
            }
            if (x.state == Store.PENDING) x.state = Store.MISSING;
        } catch (IOException e) {
            x.note = "인터넷에 연결되면 위치를 다시 찾아요.";
            return;
        }
        if (x.state == Store.APPROX && x.note.isEmpty()) x.note = "건물 위치를 정확히 못 찾아 근처에 표시했어요.";
        // 주소 목록에 없는 주소는 위치가 나와도 믿지 않는다
        if (x.state == Store.EXACT && !checked && !x.note.isEmpty()) x.state = Store.APPROX;
    }
    /** 구글 위치 찾기는 가끔 시간 초과로 실패하므로 몇 번 다시 해 본다 */
    private static List<Address> geocode(Context c, String address) throws IOException {
        for (int n = 1; ; n++) {
            try { return new Geocoder(c, Locale.KOREA).getFromLocationName(address, 5); }
            catch (IOException e) {
                if (n == 3) throw e;
                try { Thread.sleep(1000L * n); } catch (InterruptedException i) { throw e; }
            }
        }
    }
    /** 결과가 정말 그 도로명·건물번호(또는 동·지번)인지 */
    private static boolean matches(String want, Address a) {
        String[] w = want.split(" ");
        if (w.length < 2) return false;
        String tail = w[w.length - 2] + w[w.length - 1];
        StringBuilder got = new StringBuilder();
        for (int i = 0; i <= a.getMaxAddressLineIndex(); i++) got.append(a.getAddressLine(i)).append('|');
        String parts = (a.getThoroughfare() + "" + a.getSubThoroughfare());
        String all = (got + parts).replaceAll("\\s", "");
        return Pattern.compile(Pattern.quote(tail) + "(?![\\d-])").matcher(all).find();
    }
    private Locator() {}
}
