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
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.TilesOverlay;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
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
    private boolean fitted, satellite;
    private ImageView satButton, hereButton, compass;
    private LinearLayout bar, nav;
    Drive drive;
    Way way;
    private TextView wayCredit, wayInfo;
    private TilesOverlay labels;
    private MapTileProviderBasic labelTiles;
    private Runnable afterPermission;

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
        drive.listen();
        Locator.onChange = this::refresh;
        Locator.locatePending(this);
        refresh();
    }
    @Override protected void onPause() {
        super.onPause();
        drive.deaf();
        if (me != null) me.disableMyLocation();
        map.onPause();
        Locator.onChange = null;
    }
    @Override protected void onDestroy() {
        drive.close();
        way.close();
        map.onDetach();
        if (labelTiles != null) labelTiles.detach();
        work.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (open != null) hideCard();
        else if (drive.on) drive.stop();
        else super.onBackPressed();
    }
    /** 주행 모드에서는 검색창과 아래 메뉴를 감춰 지도를 넓게 쓴다 */
    void driveChanged() {
        bar.setVisibility(drive.on ? View.GONE : View.VISIBLE);
        nav.setVisibility(drive.on ? View.GONE : View.VISIBLE);
        hereButton.setColorFilter(drive.following() ? Ui.BLUE : Ui.INK);
        hereButton.setContentDescription(!drive.on ? "내 위치" : drive.following() ? "주행 모드 끄기" : "다시 따라가기");
        compass.setVisibility(drive.on ? View.VISIBLE : View.GONE);
        compass.setColorFilter(drive.isHeadingUp() ? Ui.BLUE : Ui.INK);
        compass.setContentDescription(drive.isHeadingUp() ? "북쪽을 위로" : "진행 방향을 위로");
        refresh();
    }

    private void buildUi() {
        getWindow().setStatusBarColor(Color.WHITE);
        int look = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            look |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().setNavigationBarColor(Color.WHITE);
        }
        getWindow().getDecorView().setSystemUiVisibility(look);
        LinearLayout root = Ui.column(this);
        FrameLayout area = new FrameLayout(this);
        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setTilesScaledToDpi(true);
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.setMinZoomLevel(6.0);
        map.setMaxZoomLevel(20.0);
        map.getController().setZoom(9.0);
        map.getController().setCenter(new GeoPoint(37.49, 127.49));
        area.addView(map, new FrameLayout.LayoutParams(-1, -1));

        way = new Way(this, this::wayChanged);
        drive = new Drive(this, map);
        wayCredit = Ui.text(this, "경로 © FOSSGIS · OSRM · 지도 고치기", 10, Ui.INK, false);
        wayCredit.setBackgroundColor(0x99FFFFFF);
        wayCredit.setOnClickListener(v -> go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/fixthemap"))));
        wayCredit.setVisibility(View.GONE);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        cl.setMargins(Ui.dp(this, 4), 0, 0, Ui.dp(this, 20));
        area.addView(wayCredit, cl);

        // 위: 검색창과 남은 개수
        LinearLayout top = Ui.column(this);
        top.setClipToPadding(false);
        int g = Ui.dp(this, 10);
        top.setPadding(g, Ui.dp(this, 8), g, g);
        bar = Ui.row(this);
        bar.setBackground(Ui.box(this, Color.WHITE, 0x22000000, 12));
        bar.setElevation(Ui.dp(this, 4));
        LinearLayout search = Ui.row(this);
        search.setPadding(Ui.dp(this, 12), 0, 0, 0);
        search.setMinimumHeight(Ui.dp(this, 46));
        search.addView(Ui.icon(this, R.drawable.ic_search, Ui.BLUE, 22));
        TextView hint = Ui.text(this, "주소 입력해서 추가", 15, Ui.SUB, false);
        hint.setPadding(Ui.dp(this, 8), 0, 0, 0);
        hint.setSingleLine(true);
        search.addView(hint);
        search.setContentDescription("주소 입력");
        search.setOnClickListener(v -> editAddress(null));
        bar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(Ui.plain(this, R.drawable.ic_mic, "음성으로 추가", Ui.BLUE, v -> Ui.listen(this, REQ_VOICE)));
        top.addView(bar);
        top.addView(drive.banner, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout under = Ui.row(this);
        under.setGravity(Gravity.TOP);
        under.setClipChildren(false);
        title = Ui.text(this, "", 13, Ui.INK, true);
        title.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        title.setBackground(Ui.box(this, Color.WHITE, 0x22000000, 16));
        title.setElevation(Ui.dp(this, 3));
        title.setOnClickListener(v -> showList());
        under.addView(title);
        under.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        satButton = Ui.round(this, R.drawable.ic_satellite, "위성사진 보기", v -> toggleSatellite());
        LinearLayout right = Ui.column(this), zoom = Ui.column(this);
        right.setClipChildren(false);
        right.addView(satButton);
        zoom.setBackground(Ui.box(this, Color.WHITE, 0x22000000, 22));
        zoom.setElevation(Ui.dp(this, 3));
        zoom.addView(Ui.plain(this, R.drawable.ic_plus, "확대", Ui.INK, v -> zoomBy(1)));
        View split = new View(this);
        split.setBackgroundColor(0xFFE4E9EE);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 1));
        dl.gravity = Gravity.CENTER_HORIZONTAL;
        zoom.addView(split, dl);
        zoom.addView(Ui.plain(this, R.drawable.ic_minus, "축소", Ui.INK, v -> zoomBy(-1)));
        LinearLayout.LayoutParams zl = new LinearLayout.LayoutParams(Ui.dp(this, 44), -2);
        zl.topMargin = Ui.dp(this, 8);
        right.addView(zoom, zl);
        under.addView(right);
        top.addView(under, Ui.top(this, 8));
        area.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // 아래: 둥근 버튼, 되돌리기, 배송지 카드가 차례로 쌓인다
        LinearLayout bottom = Ui.column(this);
        bottom.setClipChildren(false);
        LinearLayout side = Ui.column(this);
        side.setClipToPadding(false);
        side.setPadding(g, g, g, g);
        side.addView(Ui.round(this, R.drawable.ic_fit, "전체 보기", v -> { drive.pause(); map.setMapOrientation(0); fit(); }));
        compass = Ui.round(this, R.drawable.ic_compass, "북쪽을 위로", v -> drive.turnHeading());
        compass.setVisibility(View.GONE);
        side.addView(compass, 0);
        ((LinearLayout.LayoutParams) compass.getLayoutParams()).bottomMargin = Ui.dp(this, 8);
        hereButton = Ui.round(this, R.drawable.ic_here, "내 위치", v -> myLocation());
        ((LinearLayout.LayoutParams) hereButton.getLayoutParams()).topMargin = Ui.dp(this, 8);
        side.addView(hereButton);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.gravity = Gravity.END;
        bottom.addView(side, sl);
        undo = Ui.text(this, "", 14, Color.WHITE, true);
        undo.setGravity(Gravity.CENTER);
        undo.setMinHeight(Ui.dp(this, 44));
        undo.setBackground(Ui.box(this, 0xEE17212B, 0xEE17212B, 10));
        undo.setVisibility(View.GONE);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-1, -2);
        up.setMargins(g, 0, g, g);
        bottom.addView(undo, up);
        card = Ui.column(this);
        GradientDrawable sheet = new GradientDrawable();
        float r = Ui.dp(this, 16);
        sheet.setColor(Color.WHITE);
        sheet.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        card.setBackground(sheet);
        card.setElevation(Ui.dp(this, 8));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 6));
        card.setClickable(true);
        card.setVisibility(View.GONE);
        bottom.addView(card);
        area.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));

        View edge = new View(this);
        edge.setBackgroundColor(0xFFE4E9EE);
        root.addView(edge, new LinearLayout.LayoutParams(-1, 1));
        nav = Ui.equal(this,
            Ui.menu(this, R.drawable.ic_list, "목록", "배송 목록", false, v -> showList()),
            Ui.menu(this, R.drawable.ic_route, "순서", "배송 순서", false, v -> planRoute()),
            Ui.menu(this, R.drawable.ic_scan, "스캔", "송장 스캔", true, v -> startActivity(new Intent(this, ScanActivity.class))),
            Ui.menu(this, R.drawable.ic_photo, "사진", "사진에서 추가", false, v -> pickPhotos()),
            Ui.menu(this, R.drawable.ic_settings, "설정", "설정", false, v -> showSettings()));
        nav.setBackgroundColor(Color.WHITE);
        root.addView(nav);
        setContentView(root);
        if (prefs().getBoolean("satellite", false) && !vworldKey().isEmpty()) showSatellite(true);
        if (hasLocation()) addMe();
    }

    // ---------- 지도 ----------
    private void refresh() {
        List<Store.Item> all = Store.all(this);
        int parcels = 0, off = 0;
        for (Store.Item x : all) { parcels += x.count; if (!x.onMap()) off++; }
        title.setText(all.isEmpty() ? "우체국 배송지도" : "남은 " + parcels + "개" + (off > 0 ? " · 지도에 없음 " + off : ""));
        map.getOverlays().clear();
        if (labels != null) map.getOverlays().add(labels);
        map.getOverlays().add(new CopyrightOverlay(this));
        List<Store.Item> route = Store.route(this);
        if (route.size() > 1) {
            // 배송지끼리의 순서는 점선으로, 실제 갈 길은 녹색 실선으로 구분한다
            Polyline links = new Polyline(map);
            for (Store.Item x : route) links.addPoint(new GeoPoint(x.lat, x.lon));
            links.getOutlinePaint().setColor(0x8814509B);
            links.getOutlinePaint().setStrokeWidth(Ui.dp(this, 2));
            links.getOutlinePaint().setPathEffect(new DashPathEffect(new float[]{Ui.dp(this, 6), Ui.dp(this, 6)}, 0));
            links.setInfoWindow(null);
            map.getOverlays().add(links);
        }
        map.getOverlays().add(way);
        if (me != null && !drive.on) map.getOverlays().add(me);
        // 다음에 갈 핀이 맨 위에 보이게 뒤 순서부터 그린다
        List<Store.Item> draw = new ArrayList<>(all);
        draw.removeAll(route);
        for (int i = route.size() - 1; i >= 0; i--) draw.add(route.get(i));
        for (Store.Item x : draw) if (x.onMap()) {
            Marker m = new Marker(map);
            m.setPosition(new GeoPoint(x.lat, x.lon));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            m.setIcon(new BitmapDrawable(getResources(), pin(x, route.indexOf(x) + 1)));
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
        if (drive.on) { map.getOverlays().add(drive.overlay()); drive.show(); }
        if (open != null && !Store.has(open)) hideCard();
        else if (open != null) showCard(open);
        map.invalidate();
        if (!fitted && !drive.on && !all.isEmpty()) map.post(this::fit);
    }
    private Bitmap pin(Store.Item x, int rank) {
        String s = (rank > 0 ? rank + "번 · " : "") + x.number + (x.count > 1 ? " ×" + x.count : "");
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
        fill.setColor(x.state != Store.EXACT || !x.sure ? Ui.WARN : rank == 1 ? Ui.BLUE : Ui.RED);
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
        } else map.zoomToBoundingBox(box, false, Math.min(Ui.dp(this, 110), Math.min(map.getWidth(), map.getHeight()) / 4));
    }
    private void zoomBy(int step) {
        if (drive.following()) { drive.zoomBy(step); return; }
        drive.pause();   // 주행 중 손으로 보던 화면이면 다시 따라가는 시간을 늦춘다
        if (step > 0) map.getController().zoomIn(); else map.getController().zoomOut();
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
        if (drive.on) {
            if (drive.following()) drive.stop(); else drive.resume();
            return;
        }
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            new AlertDialog.Builder(this).setTitle("위치가 꺼져 있어요").setMessage("폰의 위치(GPS)를 켜야 주행 모드를 쓸 수 있어요.")
                .setPositiveButton("위치 설정 열기", (d, w) -> go(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                .setNegativeButton("닫기", null).show();
            return;
        }
        if (me == null) addMe();
        hideCard();
        drive.start();
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_LOCATION) return;
        Runnable next = afterPermission;
        afterPermission = null;
        if (hasLocation() && next != null) next.run();
        else if (next != null) { toast("위치 권한이 없어 첫 배송지를 골라 주세요."); pickFirst(); }
        else if (hasLocation()) myLocation(); else toast("정확한 위치 권한이 있어야 내 위치를 볼 수 있어요");
    }

    // ---------- 위성사진 ----------
    private SharedPreferences prefs() { return getSharedPreferences("app", MODE_PRIVATE); }
    private String vworldKey() { return prefs().getString("vworldKey", ""); }
    private void toggleSatellite() {
        if (satellite) { showSatellite(false); return; }
        if (vworldKey().isEmpty()) {
            new AlertDialog.Builder(this).setTitle("위성사진")
                .setMessage("지금 보는 곳을 구글 지도 위성사진으로 열 수 있어요.\n\n이 지도에 핀과 함께 보려면 브이월드(국토교통부) 무료 인증키를 넣어 주세요.")
                .setPositiveButton("구글 지도로 보기", (d, w) -> googleSatellite(map.getMapCenter().getLatitude(), map.getMapCenter().getLongitude(), (int) Math.round(map.getZoomLevelDouble())))
                .setNeutralButton("인증키 넣기", (d, w) -> askVworldKey())
                .setNegativeButton("닫기", null).show();
            return;
        }
        checkSatellite(null);
    }
    /** 키가 되는지 확인하고 켠다. then은 켜진 뒤에 할 일 */
    private void checkSatellite(Runnable then) {
        String key = vworldKey();
        toast("위성사진을 불러오는 중이에요");
        work.execute(() -> {
            boolean ok = false, offline = false;
            try { ok = Vworld.works(key); } catch (IOException e) { offline = true; }
            boolean good = ok, off = offline;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (good) { showSatellite(true); if (then != null) then.run(); }
                else if (off) toast("위성사진 서버에 연결하지 못했어요. 계속 안 되면 설정에서 인증키를 확인하세요.");
                else { toast("브이월드 인증키가 맞지 않아요. 키를 확인하세요."); askVworldKey(); }
            });
        });
    }
    private void showSatellite(boolean on) {
        satellite = on;
        prefs().edit().putBoolean("satellite", on).apply();
        if (labelTiles != null) { labelTiles.detach(); labelTiles = null; labels = null; }
        if (on) {
            map.setTileSource(Vworld.source("vworld-satellite", Vworld.satellite, vworldKey()));
            labelTiles = new MapTileProviderBasic(getApplicationContext(), Vworld.source("vworld-hybrid", Vworld.hybrid, vworldKey()));
            labelTiles.getTileRequestCompleteHandlers().add(map.getTileRequestCompleteHandler());
            labels = new TilesOverlay(labelTiles, this);
            labels.setLoadingBackgroundColor(Color.TRANSPARENT);
            labels.setLoadingLineColor(Color.TRANSPARENT);
        } else map.setTileSource(TileSourceFactory.MAPNIK);
        satButton.setImageResource(on ? R.drawable.ic_map : R.drawable.ic_satellite);
        satButton.setContentDescription(on ? "일반지도 보기" : "위성사진 보기");
        refresh();
    }
    private void askVworldKey() {
        EditText e = Ui.field(this, "브이월드 인증키", vworldKey());
        new AlertDialog.Builder(this).setTitle("위성사진 인증키")
            .setView(Ui.pad(this, Ui.text(this, "브이월드에 가입한 뒤 ‘오픈API’의 인증키 발급에서 WMTS/TMS API를 골라 신청하세요. 무료이고, 키는 이 폰에만 저장돼요.", 15, Ui.SUB, false), e))
            .setPositiveButton("저장", (d, w) -> {
                prefs().edit().putString("vworldKey", e.getText().toString().replaceAll("\\s", "")).apply();
                if (!vworldKey().isEmpty()) checkSatellite(null); else if (satellite) showSatellite(false);
            })
            .setNeutralButton("브이월드 열기", (d, w) -> go(new Intent(Intent.ACTION_VIEW, Uri.parse(Vworld.SITE))))
            .setNegativeButton("취소", null).show();
    }
    private void satelliteAt(Store.Item x) {
        Runnable zoom = () -> { map.getController().setZoom(18.0); map.getController().setCenter(new GeoPoint(x.lat, x.lon)); };
        if (satellite) zoom.run();
        else if (vworldKey().isEmpty()) googleSatellite(x.lat, x.lon, 19);
        else checkSatellite(zoom);
    }
    private void googleSatellite(double lat, double lon, int zoom) {
        go(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/@?api=1&map_action=map&center=" + lat + "%2C" + lon + "&zoom=" + zoom + "&basemap=satellite")));
    }

    // ---------- 배송 순서 ----------
    private List<Store.Item> stops() {
        List<Store.Item> l = new ArrayList<>();
        for (Store.Item x : Store.all(this)) if (x.onMap()) l.add(x);
        return l;
    }
    private void planRoute() {
        List<Store.Item> l = stops();
        if (l.size() < 2) { toast("지도에 배송지가 2곳 이상 있어야 해요"); return; }
        hideCard();
        List<String> s = new ArrayList<>(Arrays.asList("내 위치에서 출발", "내 위치에서 출발해 돌아오기", "첫 배송지 직접 고르기"));
        if (!Store.route(this).isEmpty()) s.add("순서 지우기");
        new AlertDialog.Builder(this).setTitle("배송 순서 정하기").setItems(s.toArray(new String[0]), (d, i) -> {
            if (i < 2) fromHere(i == 1);
            else if (i == 2) pickFirst();
            else { Store.setRoute(this, new ArrayList<>()); refresh(); }
        }).setNegativeButton("취소", null).show();
    }
    private void pickFirst() {
        List<Store.Item> l = stops();
        String[] s = new String[l.size()];
        for (int i = 0; i < s.length; i++) s[i] = l.get(i).full();
        new AlertDialog.Builder(this).setTitle("첫 배송지").setItems(s, (d, i) -> compute(null, l.get(i), false)).setNegativeButton("취소", null).show();
    }
    private void fromHere(boolean back) {
        if (!hasLocation()) {
            afterPermission = () -> fromHere(back);
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        if (me == null) { addMe(); refresh(); }
        double[] at = here();
        if (at != null) { compute(at, null, back); return; }
        toast("내 위치를 찾는 중이에요");
        long until = SystemClock.elapsedRealtime() + 12000;
        map.postDelayed(new Runnable() {
            @Override public void run() {
                if (isDestroyed()) return;
                double[] p = here();
                if (p != null) compute(p, null, back);
                else if (SystemClock.elapsedRealtime() < until) map.postDelayed(this, 500);
                else { toast("내 위치를 못 찾았어요. 첫 배송지를 골라 주세요."); pickFirst(); }
            }
        }, 500);
    }
    /** 지금 위치. 없으면 10분 안에 잡힌 마지막 위치 */
    private double[] here() {
        if (me != null && me.getMyLocation() != null) return new double[]{me.getMyLocation().getLatitude(), me.getMyLocation().getLongitude()};
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            if (lm != null) for (String p : lm.getProviders(true)) {
                Location k = lm.getLastKnownLocation(p);
                if (k != null && SystemClock.elapsedRealtimeNanos() - k.getElapsedRealtimeNanos() < 600_000_000_000L) return new double[]{k.getLatitude(), k.getLongitude()};
            }
        } catch (SecurityException ignored) { }
        return null;
    }
    /** start가 없으면 first에서 시작한다 */
    private void compute(double[] start, Store.Item first, boolean back) {
        List<Store.Item> l = stops();
        if (first != null) { l.remove(first); l.add(0, first); }
        List<double[]> pts = new ArrayList<>();
        if (start != null) pts.add(start);
        for (Store.Item x : l) pts.add(new double[]{x.lat, x.lon});
        toast("가까운 순서를 계산하는 중이에요");
        work.execute(() -> {
            int[] p = Route.order(pts.toArray(new double[0][]), back);
            List<Store.Item> route = new ArrayList<>();
            for (int i : p) if (start == null) route.add(l.get(i)); else if (i > 0) route.add(l.get(i - 1));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                Store.setRoute(this, route);
                refresh();
                fit();
                int off = 0;
                for (Store.Item x : Store.all(this)) if (!x.onMap()) off++;
                List<Store.Item> now = Store.route(this);
                if (!now.isEmpty()) showCard(now.get(0));
                if (off > 0) toast("위치를 못 찾은 " + off + "곳은 순서에서 빠졌어요");
            });
        });
    }
    private void changeRank(Store.Item x) {
        List<Store.Item> route = Store.route(this);
        route.remove(x);
        String[] s = new String[route.size() + 1];
        for (int i = 0; i < s.length; i++) s[i] = (i + 1) + "번째" + (i == 0 ? " (다음에 바로)" : " · " + route.get(i - 1).address.replaceFirst("^.*(?:시|군|구) ", "") + " 다음");
        new AlertDialog.Builder(this).setTitle("몇 번째로 갈까요?").setItems(s, (d, i) -> {
            if (!Store.has(x)) return;
            route.add(i, x);
            Store.setRoute(this, route);
            refresh();
            showCard(x);
        }).setNegativeButton("취소", null).show();
    }
    private void goTo(Store.Item x) {
        showCard(x);
        if (!x.onMap()) return;
        if (drive.on) { drive.pause(); map.setMapOrientation(0); }
        if (map.getZoomLevelDouble() < 16) map.getController().setZoom(16.0);
        map.getController().animateTo(new GeoPoint(x.lat, x.lon));
    }

    // ---------- 핀 카드 ----------
    void showCard(Store.Item x) {
        open = x;
        card.removeAllViews();
        List<Store.Item> route = Store.route(this);
        int rank = route.indexOf(x) + 1;
        LinearLayout head = Ui.row(this), words = Ui.column(this);
        head.setGravity(Gravity.TOP);
        words.setPadding(0, Ui.dp(this, 6), 0, 0);
        if (rank > 0) words.addView(Ui.text(this, rank == 1 ? "다음 배송지 · 남은 순서 " + route.size() + "곳" : rank + "번째 배송지", 13, Ui.BLUE, true));
        words.addView(Ui.text(this, x.full(), 17, Ui.INK, true));
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Ui.plain(this, R.drawable.ic_close, "카드 닫기", Ui.SUB, v -> hideCard()));
        card.addView(head);
        if (!x.other.isEmpty()) card.addView(Ui.text(this, x.other, 14, Ui.SUB, false), Ui.top(this, 2));
        wayInfo = Ui.text(this, "", 14, 0xFF0B7A3B, true);
        card.addView(wayInfo, Ui.top(this, 2));
        if (x.count > 1) card.addView(Ui.text(this, "이 주소로 " + x.count + "개", 14, Ui.INK, false), Ui.top(this, 2));
        if (!x.sure) card.addView(Ui.text(this, "보내는분 주소일 수 있어요. 송장을 확인하세요.", 14, Ui.WARN, true), Ui.top(this, 2));
        if (!x.note.isEmpty()) card.addView(Ui.text(this, x.note, 14, x.state == Store.EXACT ? Ui.SUB : Ui.WARN, false), Ui.top(this, 2));
        if (x.state == Store.APPROX) card.addView(Ui.text(this, "핀을 길게 눌러 끌면 위치를 옮길 수 있어요.", 14, Ui.SUB, false), Ui.top(this, 2));
        List<View> acts = new ArrayList<>();
        acts.add(Ui.menu(this, R.drawable.ic_check, "배송완료", "배송완료", true, v -> done(x)));
        acts.add(Ui.menu(this, R.drawable.ic_directions, "길 안내", "길 안내", false, v -> navigate(x)));
        if (x.onMap()) acts.add(Ui.menu(this, R.drawable.ic_satellite, "위성사진", "이곳 위성사진", false, v -> satelliteAt(x)));
        if (route.size() > 1 && x.onMap()) acts.add(Ui.menu(this, R.drawable.ic_swap, "순서 변경", "순서 변경", false, v -> changeRank(x)));
        acts.add(Ui.menu(this, R.drawable.ic_edit, "주소 수정", "주소 수정", false, v -> editAddress(x)));
        LinearLayout row = Ui.equal(this, acts.toArray(new View[0]));
        for (int i = 1; i < row.getChildCount(); i++) ((LinearLayout.LayoutParams) row.getChildAt(i).getLayoutParams()).leftMargin = 0;
        row.setPadding(0, 0, Ui.dp(this, 10), 0);
        card.addView(row, Ui.top(this, 6));
        // 주행 중이 아니면 고른 배송지까지의 길을 그린다
        double[] at = drive.on || !x.onMap() || !hasLocation() ? null : here();
        if (at != null) way.to(x, at[0], at[1]);
        else if (!drive.on) way.clear();
        wayChanged();
        card.setVisibility(View.VISIBLE);
        undo.setVisibility(View.GONE);
    }
    private void hideCard() {
        open = null;
        card.setVisibility(View.GONE);
        if (!drive.on) { way.clear(); wayChanged(); }
    }
    /** 경로가 새로 왔거나 지워졌을 때 */
    private void wayChanged() {
        if (isDestroyed()) return;
        wayCredit.setVisibility(way.visible() ? View.VISIBLE : View.GONE);
        RoadPath p = way.ready(open);
        if (wayInfo != null) {
            wayInfo.setText(p == null ? "" : "도로로 " + Way.distance(p.left()) + " · 약 " + Way.minutes(p.leftSeconds()));
            wayInfo.setVisibility(p == null ? View.GONE : View.VISIBLE);
        }
        drive.show();
        map.invalidate();
    }
    private void done(Store.Item x) {
        boolean routed = Store.route(this).contains(x);
        Store.remove(x);
        hideCard();
        refresh();
        List<Store.Item> left = Store.route(this);
        if (routed && !left.isEmpty() && !drive.on) goTo(left.get(0));   // 주행 중에는 위쪽 안내가 다음 곳으로 바뀐다
        undo.setText("배송완료 · " + x.address.substring(x.address.lastIndexOf(' ', Math.max(0, x.address.lastIndexOf(' ') - 1)) + 1) + "   되돌리기");
        undo.setVisibility(View.VISIBLE);
        undo.setOnClickListener(v -> { Store.restore(x); hideCard(); undo.setVisibility(View.GONE); refresh(); });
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
        List<Store.Item> route = Store.route(this), all = new ArrayList<>(route);
        for (Store.Item x : Store.all(this)) if (!route.contains(x)) all.add(x);
        if (all.isEmpty()) { toast("등록된 배송지가 없어요"); return; }
        String[] s = new String[all.size()];
        for (int i = 0; i < s.length; i++) {
            Store.Item x = all.get(i);
            String st = x.state == Store.PENDING ? "\n위치 찾는 중" : x.state == Store.MISSING ? "\n위치를 못 찾음 · 눌러서 주소 확인" : x.state == Store.APPROX || !x.sure ? "\n확인 필요" : "";
            s[i] = (i < route.size() ? (i + 1) + "번 · " : "") + x.full() + (x.count > 1 ? " (" + x.count + "개)" : "") + st;
        }
        new AlertDialog.Builder(this).setTitle("배송할 곳 " + s.length)
            .setItems(s, (d, i) -> {
                Store.Item x = all.get(i);
                if (!Store.has(x)) return;
                goTo(x);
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
        x.order = 0;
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
        TextView satKey = Ui.button(this, "위성사진 인증키", false, v -> askVworldKey());
        EditText region = Ui.field(this, "예: 경기도 양평군", Store.region(this));
        TextView regionInfo = Ui.text(this, "평소 배송 지역 (말하거나 입력할 때 시·군을 빼도 돼요)", 15, Ui.SUB, false);
        TextView info = Ui.text(this, "승인키가 없어도 쓸 수 있어요. 두 키를 모두 넣으면 정부 주소 자료로 건물 출입구에 핀을 찍어요.", 15, Ui.SUB, false);
        new AlertDialog.Builder(this).setTitle("설정").setView(Ui.pad(this, regionInfo, region, info, key, coord, satKey))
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
