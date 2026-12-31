package com.claude.jibunroad;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 배송할 곳을 핀으로 보여주고, 배송완료하면 지도에서 지운다. */
public class MapActivity extends Activity {
    private static final int REQ_PHOTO = 1, REQ_LOCATION = 2, REQ_VOICE = 3;
    private static final String KEY_URL = "https://business.juso.go.kr/jst/jstAddressApiList";
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private MapView map;
    private MyLocationNewOverlay me;
    private TextView title, undo;
    private LinearLayout card;
    private Store.Item open;
    private boolean fitted;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        IConfigurationProvider cfg = Configuration.getInstance();
        cfg.setUserAgentValue("JibunRoad/1.0 (" + getPackageName() + "; +https://github.com/yeonsukno/voicememo)");
        cfg.setOsmdroidBasePath(new File(getFilesDir(), "map"));
        cfg.setOsmdroidTileCache(new File(getCacheDir(), "tiles"));
        buildUi();
        if (b == null) share(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); share(i); }
    @Override protected void onResume() {
        super.onResume();
        map.onResume();
        if (me != null) me.enableMyLocation();
        Locator.onChange = this::refresh;
        Locator.locatePending(this);
        refresh();
    }
    @Override protected void onPause() {
        super.onPause();
        if (me != null) me.disableMyLocation();
        map.onPause();
        Locator.onChange = null;
    }
    @Override protected void onDestroy() {
        map.onDetach();
        work.shutdown();
        super.onDestroy();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.BLUE);
        bar.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        title = Ui.text(this, "", 18, Color.WHITE, true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(barButton("목록", v -> showList()));
        bar.addView(barButton("설정", v -> showSettings()));
        root.addView(bar);

        FrameLayout area = new FrameLayout(this);
        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setTilesScaledToDpi(true);
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.setMinZoomLevel(6.0);
        map.getController().setZoom(9.0);
        map.getController().setCenter(new GeoPoint(37.49, 127.49));
        area.addView(map, new FrameLayout.LayoutParams(-1, -1));

        TextView here = Ui.button(this, "내 위치", false, v -> myLocation());
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        hp.setMargins(0, Ui.dp(this, 12), Ui.dp(this, 12), 0);
        area.addView(here, hp);
        TextView fit = Ui.button(this, "전체 보기", false, v -> fit());
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        fp.setMargins(Ui.dp(this, 12), Ui.dp(this, 12), 0, 0);
        area.addView(fit, fp);

        LinearLayout bottom = Ui.column(this);
        undo = Ui.button(this, "", false, null);
        undo.setVisibility(View.GONE);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-1, -2);
        up.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 24));
        bottom.addView(undo, up);
        card = Ui.column(this);
        card.setBackgroundColor(Color.WHITE);
        card.setElevation(Ui.dp(this, 8));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 12));
        card.setClickable(true);
        card.setVisibility(View.GONE);
        bottom.addView(card);
        area.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout actions = Ui.equal(this,
            Ui.button(this, "송장 스캔", true, v -> startActivity(new Intent(this, ScanActivity.class))),
            Ui.button(this, "음성", true, v -> Ui.listen(this, REQ_VOICE)),
            Ui.button(this, "사진", false, v -> pickPhotos()),
            Ui.button(this, "입력", false, v -> editAddress(null)));
        ((LinearLayout.LayoutParams) actions.getChildAt(0).getLayoutParams()).weight = 1.5f;
        actions.setBackgroundColor(Color.WHITE);
        int p = Ui.dp(this, 10);
        actions.setPadding(p, p, p, p);
        root.addView(actions);
        setContentView(root);
        if (hasLocation()) addMe();
    }
    private TextView barButton(String s, View.OnClickListener l) {
        TextView t = Ui.text(this, s, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 48));
        t.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        t.setOnClickListener(l);
        return t;
    }

    // ---------- 지도 ----------
    private void refresh() {
        List<Store.Item> all = Store.all(this);
        int parcels = 0, off = 0;
        for (Store.Item x : all) { parcels += x.count; if (!x.onMap()) off++; }
        title.setText(all.isEmpty() ? "우체국 배송지도" : "남은 " + parcels + "개" + (off > 0 ? " · 지도에 없음 " + off : ""));
        map.getOverlays().clear();
        map.getOverlays().add(new CopyrightOverlay(this));
        if (me != null) map.getOverlays().add(me);
        for (Store.Item x : all) if (x.onMap()) {
            Marker m = new Marker(map);
            m.setPosition(new GeoPoint(x.lat, x.lon));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            m.setIcon(new BitmapDrawable(getResources(), pin(x)));
            m.setInfoWindow(null);
            m.setTitle(x.full());
            m.setOnMarkerClickListener((k, v) -> { showCard(x); return true; });
            m.setDraggable(true);
            m.setOnMarkerDragListener(new Marker.OnMarkerDragListener() {
                @Override public void onMarkerDrag(Marker k) { }
                @Override public void onMarkerDragStart(Marker k) { }
                @Override public void onMarkerDragEnd(Marker k) {
                    x.lat = k.getPosition().getLatitude();
                    x.lon = k.getPosition().getLongitude();
                    x.state = Store.EXACT;
                    x.note = "직접 옮긴 위치예요.";
                    Store.save();
                    refresh();
                    showCard(x);
                }
            });
            map.getOverlays().add(m);
        }
        if (open != null && !Store.has(open)) hideCard();
        else if (open != null) showCard(open);
        map.invalidate();
        if (!fitted && !all.isEmpty()) map.post(this::fit);
    }
    private Bitmap pin(Store.Item x) {
        String s = x.number + (x.count > 1 ? " ×" + x.count : "");
        float d = getResources().getDisplayMetrics().density;
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTextSize(15 * d);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setColor(Color.WHITE);
        float w = Math.max(38 * d, t.measureText(s) + 18 * d), h = 30 * d, tail = 10 * d, e = 2 * d;
        Bitmap b = Bitmap.createBitmap((int) (w + 2 * e), (int) (h + tail + 2 * e), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Path path = new Path();
        path.addRoundRect(new RectF(e, e, e + w, e + h), 7 * d, 7 * d, Path.Direction.CW);
        Path tri = new Path();
        tri.moveTo(e + w / 2 - 8 * d, e + h - 1);
        tri.lineTo(e + w / 2, e + h + tail);
        tri.lineTo(e + w / 2 + 8 * d, e + h - 1);
        tri.close();
        path.op(tri, Path.Op.UNION);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(Color.WHITE);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3 * d);
        c.drawPath(path, line);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(x.state == Store.EXACT && x.sure ? Ui.RED : Ui.WARN);
        c.drawPath(path, fill);
        c.drawText(s, e + (w - t.measureText(s)) / 2, e + h / 2 - (t.ascent() + t.descent()) / 2, t);
        return b;
    }
    private void fit() {
        List<GeoPoint> l = new ArrayList<>();
        for (Store.Item x : Store.all(this)) if (x.onMap()) l.add(new GeoPoint(x.lat, x.lon));
        if (l.isEmpty() || map.getWidth() == 0) return;
        fitted = true;
        BoundingBox box = BoundingBox.fromGeoPoints(l);
        if (l.size() == 1 || box.getDiagonalLengthInMeters() < 80) {
            map.getController().setZoom(17.0);
            map.getController().setCenter(l.get(0));
        } else map.zoomToBoundingBox(box, false, Ui.dp(this, 70));
    }
    private boolean hasLocation() { return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED; }
    private void addMe() {
        me = new MyLocationNewOverlay(new GpsMyLocationProvider(this), map);
        me.enableMyLocation();
    }
    private void myLocation() {
        if (!hasLocation()) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        if (me == null) { addMe(); refresh(); }
        if (me.getMyLocation() != null) {
            if (map.getZoomLevelDouble() < 16) map.getController().setZoom(16.0);
            map.getController().animateTo(me.getMyLocation());
        } else {
            toast("위치를 찾는 중이에요");
            me.runOnFirstFix(() -> runOnUiThread(() -> { if (!isDestroyed() && me.getMyLocation() != null) map.getController().animateTo(me.getMyLocation()); }));
        }
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_LOCATION) return;
        if (hasLocation()) myLocation(); else toast("정확한 위치 권한이 있어야 내 위치를 볼 수 있어요");
    }

    // ---------- 핀 카드 ----------
    private void showCard(Store.Item x) {
        open = x;
        card.removeAllViews();
        card.addView(Ui.text(this, x.full(), 19, Ui.INK, true));
        if (!x.other.isEmpty()) card.addView(Ui.text(this, x.other, 15, Ui.SUB, false), Ui.top(this, 4));
        if (x.count > 1) card.addView(Ui.text(this, "이 주소로 " + x.count + "개", 16, Ui.INK, false), Ui.top(this, 4));
        if (!x.sure) card.addView(Ui.text(this, "보내는분 주소일 수 있어요. 송장을 확인하세요.", 15, Ui.WARN, true), Ui.top(this, 4));
        if (!x.note.isEmpty()) card.addView(Ui.text(this, x.note, 15, x.state == Store.EXACT ? Ui.SUB : Ui.WARN, false), Ui.top(this, 4));
        if (x.state == Store.APPROX) card.addView(Ui.text(this, "핀을 길게 눌러 끌면 위치를 옮길 수 있어요.", 15, Ui.SUB, false), Ui.top(this, 4));
        card.addView(Ui.equal(this, Ui.button(this, "배송완료", true, v -> done(x)), Ui.button(this, "길 안내", false, v -> navigate(x))), Ui.top(this, 12));
        card.addView(Ui.equal(this, Ui.button(this, "주소 수정", false, v -> editAddress(x)), Ui.button(this, "닫기", false, v -> hideCard())), Ui.top(this, 8));
        card.setVisibility(View.VISIBLE);
        undo.setVisibility(View.GONE);
    }
    private void hideCard() { open = null; card.setVisibility(View.GONE); }
    private void done(Store.Item x) {
        Store.remove(x);
        hideCard();
        refresh();
        undo.setText("배송완료 · " + x.address.substring(x.address.lastIndexOf(' ', Math.max(0, x.address.lastIndexOf(' ') - 1)) + 1) + "   되돌리기");
        undo.setVisibility(View.VISIBLE);
        undo.setOnClickListener(v -> { Store.restore(x); undo.setVisibility(View.GONE); refresh(); });
        Object tag = new Object();
        undo.setTag(tag);
        undo.postDelayed(() -> { if (undo.getTag() == tag) undo.setVisibility(View.GONE); }, 7000);
    }
    private void navigate(Store.Item x) {
        boolean point = x.state == Store.EXACT;
        String at = x.lat + "," + x.lon, name = Uri.encode(x.address);
        String[] labels = {"카카오맵", "네이버지도", "티맵", "다른 지도 앱"};
        String[] uris = {
            point ? "kakaomap://route?ep=" + at + "&by=CAR" : "kakaomap://search?q=" + name,
            point ? "nmap://navigation?dlat=" + x.lat + "&dlng=" + x.lon + "&dname=" + name + "&appname=" + getPackageName() : "nmap://search?query=" + name + "&appname=" + getPackageName(),
            point ? "tmap://route?goalname=" + name + "&goalx=" + x.lon + "&goaly=" + x.lat : "tmap://search?name=" + name,
            point ? "geo:" + at + "?q=" + at + "(" + name + ")" : "geo:0,0?q=" + name};
        List<String> names = new ArrayList<>();
        List<Intent> intents = new ArrayList<>();
        for (int i = 0; i < uris.length; i++) {
            Intent n = new Intent(Intent.ACTION_VIEW, Uri.parse(uris[i]));
            if (n.resolveActivity(getPackageManager()) != null) { names.add(labels[i]); intents.add(n); }
        }
        if (names.isEmpty()) { toast("지도 앱을 찾을 수 없어요"); return; }
        if (names.size() == 1) { go(intents.get(0)); return; }
        new AlertDialog.Builder(this).setTitle("길 안내").setItems(names.toArray(new String[0]), (d, i) -> go(intents.get(i))).show();
    }
    private void go(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("앱을 열 수 없어요"); }
    }

    // ---------- 목록·입력·설정 ----------
    private void showList() {
        List<Store.Item> all = Store.all(this);
        if (all.isEmpty()) { toast("등록된 배송지가 없어요"); return; }
        String[] s = new String[all.size()];
        for (int i = 0; i < s.length; i++) {
            Store.Item x = all.get(i);
            String st = x.state == Store.PENDING ? "\n위치 찾는 중" : x.state == Store.MISSING ? "\n위치를 못 찾음 · 눌러서 주소 확인" : x.state == Store.APPROX || !x.sure ? "\n확인 필요" : "";
            s[i] = x.full() + (x.count > 1 ? " (" + x.count + "개)" : "") + st;
        }
        new AlertDialog.Builder(this).setTitle("배송할 곳 " + s.length)
            .setItems(s, (d, i) -> {
                Store.Item x = all.get(i);
                if (!Store.has(x)) return;
                showCard(x);
                if (x.onMap()) {
                    if (map.getZoomLevelDouble() < 16) map.getController().setZoom(16.0);
                    map.getController().animateTo(new GeoPoint(x.lat, x.lon));
                }
            }).setNegativeButton("닫기", null).show();
    }
    /** 잘못 들을 수 있으므로 확인한 뒤에 추가한다 */
    void heard(List<String> said) {
        LabelReader.Found f = Ui.heard(this, said);
        String s = f != null ? f.address + (f.detail.isEmpty() ? "" : " " + f.detail) : said == null || said.isEmpty() ? "" : said.get(0);
        ask(null, "이 주소가 맞나요?", s, f != null ? "번호가 맞는지 확인하세요." : Store.region(this).isEmpty()
            ? "주소로 알아듣지 못했어요. 처음에는 시·군부터 말해 주세요." : "주소로 알아듣지 못했어요. 고치거나 다시 말해 주세요.", true);
    }
    private void editAddress(Store.Item x) {
        ask(x, x == null ? "주소 입력" : "주소 수정", x == null ? "" : x.full(), "도로명이나 지번을 입력하면 후보가 나와요.", false);
    }
    /** 주소 입력 창. 후보를 누르거나 입력한 그대로 쓴다 */
    private void ask(Store.Item x, String title, String start, String info, boolean voice) {
        EditText e = Ui.field(this, "도로명 또는 지번 주소", start);
        LinearLayout list = Ui.column(this);
        ScrollView sv = new ScrollView(this);
        sv.addView(Ui.pad(this, Ui.text(this, info, 15, Ui.SUB, false), e, list));
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(title).setView(sv)
            .setPositiveButton(x == null ? "그대로 추가" : "그대로 저장", (d, w) -> {
                LabelReader.Found f = Speech.parse(e.getText().toString(), Store.region(this));
                if (f == null) { toast("시·군부터 건물번호나 번지까지 넣어 주세요. 예: 양평군 용문면 광탄리 123-4"); return; }
                use(x, f);
            }).setNegativeButton("취소", null);
        if (voice) b.setNeutralButton("다시 말하기", (d, w) -> Ui.listen(this, REQ_VOICE));
        AlertDialog dialog = b.create();
        Suggest s = new Suggest(this, e, list, a -> {
            LabelReader.Found f = LabelReader.parse(a.road);
            if (f == null) { toast("이 주소는 쓸 수 없어요. 직접 입력해 주세요."); return; }
            // 입력한 동·호수는 살린다
            LabelReader.Found typed = Speech.parse(e.getText().toString(), Store.region(this));
            f.detail = typed == null ? "" : typed.detail;
            dialog.dismiss();
            use(x, f);
        });
        dialog.setOnDismissListener(d -> s.clear());
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | (start.isEmpty() ? WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        if (start.isEmpty()) e.requestFocus();
        dialog.show();
    }
    private void use(Store.Item x, LabelReader.Found f) {
        f.sure = true;
        if (x == null) { add(f); return; }
        if (!Store.has(x)) return;
        x.address = f.address;
        x.number = f.number;
        x.detail = f.detail;
        x.sure = true;
        x.note = "";
        x.other = "";
        x.state = Store.PENDING;
        Store.save();
        Locator.locate(this, x);
        refresh();
    }
    private void add(LabelReader.Found f) {
        Store.Item old = Store.find(this, f.address, f.detail);
        if (old != null) { toast("이미 있는 주소예요"); showCard(old); return; }
        Locator.locate(this, Store.add(this, f));
        refresh();
    }
    private void showSettings() {
        SharedPreferences p = getSharedPreferences("app", MODE_PRIVATE);
        EditText key = Ui.field(this, "검색API 승인키", p.getString("key", ""));
        EditText coord = Ui.field(this, "좌표제공 검색API 승인키", p.getString("coordKey", ""));
        EditText region = Ui.field(this, "예: 경기도 양평군", Store.region(this));
        TextView regionInfo = Ui.text(this, "평소 배송 지역 (말하거나 입력할 때 시·군을 빼도 돼요)", 15, Ui.SUB, false);
        TextView info = Ui.text(this, "승인키가 없어도 쓸 수 있어요. 두 키를 모두 넣으면 정부 주소 자료로 건물 출입구에 핀을 찍어요.", 15, Ui.SUB, false);
        new AlertDialog.Builder(this).setTitle("설정").setView(Ui.pad(this, regionInfo, region, info, key, coord))
            .setPositiveButton("저장", (d, w) -> {
                Store.setRegion(this, Speech.clean(region.getText().toString()));
                p.edit().putString("key", key.getText().toString().replaceAll("\\s", ""))
                    .putString("coordKey", coord.getText().toString().replaceAll("\\s", "")).apply();
                for (Store.Item x : Store.all(this)) if (x.state == Store.APPROX || x.state == Store.MISSING) { x.state = Store.PENDING; x.note = ""; }
                Store.save();
                Locator.locatePending(this);
                refresh();
            })
            .setNeutralButton("키 발급", (d, w) -> go(new Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URL))))
            .setNegativeButton("전체 삭제", (d, w) -> new AlertDialog.Builder(this).setMessage("배송할 곳을 모두 지울까요? 되돌릴 수 없어요.")
                .setPositiveButton("모두 지우기", (d2, w2) -> { for (Store.Item x : Store.all(this)) Store.remove(x); refresh(); })
                .setNegativeButton("취소", null).show()).show();
    }

    // ---------- 사진 ----------
    private void pickPhotos() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_PHOTO); } catch (ActivityNotFoundException e) { toast("사진 앱을 찾을 수 없어요"); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE && res == RESULT_OK && data != null) { heard(data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)); return; }
        if (req != REQ_PHOTO || res != RESULT_OK || data == null) return;
        List<Uri> l = new ArrayList<>();
        ClipData c = data.getClipData();
        if (c != null) for (int i = 0; i < c.getItemCount(); i++) l.add(c.getItemAt(i).getUri());
        else if (data.getData() != null) l.add(data.getData());
        read(l);
    }
    private void share(Intent i) {
        if (i == null) return;
        List<Uri> l = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) l.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            List<Uri> m = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (m != null) l.addAll(m);
        }
        read(l);
    }
    private void read(List<Uri> l) {
        if (l.isEmpty()) return;
        toast("송장 " + l.size() + "장을 읽는 중이에요");
        work.execute(() -> {
            Ocr ocr = new Ocr();
            int fail = 0;
            for (Uri u : l) {
                LabelReader.Found f = null;
                try { f = ocr.read(this, u); } catch (Exception | OutOfMemoryError ignored) { }
                if (f == null) { fail++; continue; }
                LabelReader.Found g = f;
                runOnUiThread(() -> { if (!isDestroyed()) add(g); });
            }
            ocr.close();
            int n = fail;
            if (n > 0) runOnUiThread(() -> toast("주소를 못 읽은 사진이 " + n + "장 있어요. 더 가까이 찍거나 직접 입력하세요."));
        });
    }
    private void toast(String s) { if (!isDestroyed()) Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
