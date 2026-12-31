package com.claude.jibunroad;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 주소를 입력하는 동안 도로명주소 후보를 아래에 보여준다. */
final class Suggest {
    interface Pick { void on(JusoApi.Addr a); }
    private static final ExecutorService io = Executors.newFixedThreadPool(2);
    private static final int MAX = 8;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context c;
    private final EditText field;
    private final LinearLayout list;
    private final Pick pick;
    private int seq;
    private boolean muted;

    Suggest(Context c, EditText field, LinearLayout list, Pick pick) {
        this.c = c; this.field = field; this.list = list; this.pick = pick;
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void afterTextChanged(Editable s) { if (!muted) later(450); }
        });
        if (field.length() > 0) later(0);
    }
    /** 후보를 다시 찾지 않고 글자만 바꾼다 */
    void setText(String s) {
        muted = true;
        field.setText(s);
        field.setSelection(field.length());
        muted = false;
        clear();
    }
    void clear() { seq++; list.removeAllViews(); }

    private void later(long delay) {
        int my = ++seq;
        String typed = Speech.normalize(field.getText().toString());
        if (typed.replaceAll("\\s", "").length() < 2) { list.removeAllViews(); return; }
        main.postDelayed(() -> {
            if (my != seq) return;
            say("도로명 후보를 찾는 중…");
            io.execute(() -> {
                if (my != seq) return;
                List<JusoApi.Addr> found = new ArrayList<>();
                String note = find(typed, found);
                main.post(() -> { if (my == seq) show(found, note); });
            });
        }, delay);
    }
    /** 찾은 후보를 out에 담고, 함께 보여줄 안내를 돌려준다 */
    private String find(String typed, List<JusoApi.Addr> out) {
        String key = c.getSharedPreferences("app", Context.MODE_PRIVATE).getString("key", ""), region = Store.region(c);
        boolean partial = Speech.regionOf(typed + " ").isEmpty() && !typed.matches("(?:" + LabelReader.SIDO + ")(?:\\s.*)?");
        String full = partial && !region.isEmpty() ? region + " " + typed : typed;
        String why = "";
        if (!key.isEmpty()) {
            try {
                out.addAll(JusoApi.candidates(key, full));
                if (out.isEmpty() && !full.equals(typed)) out.addAll(JusoApi.candidates(key, typed));
                return out.isEmpty() ? "맞는 도로명주소가 없어요. 글자와 번호를 확인하세요." : "";
            } catch (JusoApi.ApiException e) {
                if (!e.badKey) return "조금 더 입력하면 후보가 나와요. 예: 용문면 상광길 24";
                why = "승인키를 확인하세요. ";
            } catch (Exception e) {
                return "후보를 불러오지 못했어요. 인터넷 연결을 확인하세요.";
            }
        }
        LabelReader.Found f = LabelReader.parse(full);
        if (f == null) return why + "건물번호나 번지까지 입력하면 후보가 나와요.";
        try { byPhone(f, out); }
        catch (IOException e) { return why + "후보를 불러오지 못했어요. 잠시 뒤 다시 입력해 보세요."; }
        return why + (out.isEmpty() ? "이 주소는 승인키가 있어야 도로명 후보를 찾을 수 있어요. 무료 ‘검색API’ 승인키를 넣어 주세요."
                                    : "승인키 없이 찾은 후보예요. 실제 주소와 다를 수 있으니 확인하세요.");
    }
    /** 승인키가 없을 때: 폰의 위치 찾기로 그 자리의 도로명주소를 알아본다 */
    private void byPhone(LabelReader.Found f, List<JusoApi.Addr> out) throws IOException {
        if (!Geocoder.isPresent()) return;
        List<Address> at = Locator.geocode(c, f.address);
        if (at == null) return;
        for (Address a : at) take(f, a, out);
        for (Address a : at) {
            // 번지까지 맞는 자리일 때만 그 자리의 도로명을 묻는다
            if (f.road || !a.hasLatitude() || !Locator.matches(f.address, a)) continue;
            List<Address> near = new Geocoder(c, Locale.KOREA).getFromLocation(a.getLatitude(), a.getLongitude(), 5);
            if (near != null) for (Address n : near) take(f, n, out);
        }
    }
    private static void take(LabelReader.Found asked, Address a, List<JusoApi.Addr> out) {
        if (a.getMaxAddressLineIndex() < 0 || a.getAddressLine(0) == null) return;
        LabelReader.Found f = LabelReader.parse(a.getAddressLine(0).replaceFirst("^대한민국\\s*", ""));
        if (f == null || !f.road || out.size() >= 5) return;
        for (JusoApi.Addr o : out) if (o.road.equals(f.address)) return;
        JusoApi.Addr x = new JusoApi.Addr();
        x.road = f.address;
        x.zip = a.getPostalCode() == null ? "" : a.getPostalCode();
        x.jibun = asked.road ? "" : asked.address;
        x.building = "";
        out.add(x);
    }

    private void say(String s) {
        list.removeAllViews();
        list.addView(Ui.text(c, s, 14, Ui.SUB, false), Ui.top(c, 8));
    }
    private void show(List<JusoApi.Addr> l, String note) {
        list.removeAllViews();
        if (!l.isEmpty()) list.addView(Ui.text(c, "도로명 후보 · 맞는 주소를 누르세요", 14, Ui.BLUE, true), Ui.top(c, 10));
        for (int i = 0; i < Math.min(MAX, l.size()); i++) {
            JusoApi.Addr a = l.get(i);
            LinearLayout r = Ui.column(c);
            r.setBackground(Ui.press(c));
            r.setMinimumHeight(Ui.dp(c, 54));
            r.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
            r.addView(Ui.text(c, a.road, 16, Ui.INK, true));
            String sub = (a.jibun.isEmpty() ? "" : "지번 " + a.jibun) + (a.zip.isEmpty() ? "" : (a.jibun.isEmpty() ? "" : " · ") + "우편번호 " + a.zip);
            if (!sub.isEmpty()) r.addView(Ui.text(c, sub, 14, Ui.SUB, false), Ui.top(c, 2));
            r.setOnClickListener(v -> pick.on(a));
            list.addView(r, Ui.top(c, 6));
        }
        if (l.size() > MAX) list.addView(Ui.text(c, "후보가 더 있어요. 번호까지 입력하면 좁혀져요.", 14, Ui.SUB, false), Ui.top(c, 8));
        if (!note.isEmpty()) list.addView(Ui.text(c, note, 14, Ui.WARN, false), Ui.top(c, 8));
    }
}
