package com.claude.livecaption;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 다른 앱 위에 뜨는 자막 상자. 창 세 개로 나뉜다.
 * 글(body)은 터치를 아래 앱으로 흘려보내서 유튜브의 두 번 누르기 같은 동작이 그대로 된다.
 * 메뉴(bar)와 크기 손잡이(corner)만 터치를 받고, 쓰지 않으면 메뉴는 ⋯ 하나로 접힌다.
 */
final class Overlay {
    static final int DEFAULT_CLEAR = 15;
    private static final int BAR = 44;
    static final int MIN_SP = 14, MAX_SP = 34;

    /** 시험에서 손잡이 자리를 찾는 데만 쓴다. hide()에서 비운다. */
    @SuppressLint("StaticFieldLeak") static volatile View cornerView, bodyView;

    private final Context c;
    private final SharedPreferences prefs;
    private final WindowManager wm;
    private static final long FOLD_MS = 5000;
    private final WindowManager.LayoutParams lp, barLp, cornerLp;
    private final FrameLayout root, bar;
    private final LinearLayout open, lines;
    private final TextView dots, corner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable fold = this::fold;
    private boolean folded;
    private int shownW, shownH;
    /** 유튜브 전체 화면처럼 다른 앱이 화면을 돌려도 알아챈다 */
    private final DisplayManager.DisplayListener turned = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            DisplayMetrics m = screen();
            if (m.widthPixels != shownW || m.heightPixels != shownH) reload();
        }
    };
    private final LinearLayout panel;
    private final ScrollView scroll;
    private final TextView prev, now, src, voice, clearLabel, sizeLabel;
    private final SeekBar clearBar, sizeBar;
    private final GradientDrawable bg = new GradientDrawable();
    private final float dp;
    private final int panelH;
    /** 설정 줄을 뺀 자막 상자의 자리와 크기(px) */
    private int x, y, w, h;
    private String doneText = "";
    private boolean attached;
    // SharedPreferences는 약한 참조로만 들고 있으므로 필드로 붙잡아 둔다
    private final SharedPreferences.OnSharedPreferenceChangeListener watch = (p, k) -> {
        if (k == null || k.startsWith("area_")) { reload(); return; }
        style();
        // 자리를 직접 정한 적이 없으면 글자 크기에 맞춰 두 줄 높이를 다시 잡는다
        if (!prefs.contains(key())) reload();
    };

    @SuppressLint("ClickableViewAccessibility")
    Overlay(Context c, SharedPreferences prefs, boolean speaking, Runnable onVoice, Runnable onClose) {
        this.c = c;
        this.prefs = prefs;
        wm = c.getSystemService(WindowManager.class);
        dp = c.getResources().getDisplayMetrics().density;
        panelH = px(96);
        bg.setCornerRadius(px(12));
        root = new FrameLayout(c);
        root.setBackground(bg);

        bar = new FrameLayout(c);
        open = new LinearLayout(c);
        open.setOrientation(LinearLayout.VERTICAL);
        open.setPadding(px(14), 0, px(6), 0);
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView grip = text(12, 0xFFCCCCCC);
        grip.setText("끌어서 옮기기");
        grip.setSingleLine(true);
        grip.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(grip, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(button("조절", this::togglePanel));
        voice = button("", onVoice);
        top.addView(voice);
        top.addView(button("닫기", onClose));
        open.addView(top, new LinearLayout.LayoutParams(-1, px(BAR)));
        bar.addView(open, new FrameLayout.LayoutParams(-1, -1));
        dots = text(20, Color.WHITE);
        dots.setText("⋯");
        dots.setContentDescription("자막 메뉴");
        dots.setGravity(Gravity.CENTER);
        dots.setVisibility(View.GONE);
        bar.addView(dots, new FrameLayout.LayoutParams(-1, -1));

        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setVisibility(View.GONE);
        clearLabel = text(13, Color.WHITE);
        sizeLabel = text(13, Color.WHITE);
        clearBar = slider("clear", 0, 100);
        sizeBar = slider("size", MIN_SP, MAX_SP);
        panel.addView(row(clearLabel, clearBar));
        panel.addView(row(sizeLabel, sizeBar));
        open.addView(panel, new LinearLayout.LayoutParams(-1, panelH));

        lines = new LinearLayout(c);
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setGravity(Gravity.BOTTOM);
        prev = text(16, 0xFFCFCFCF);
        now = text(20, Color.WHITE);
        src = text(12, 0xFFA9D2E0);
        for (TextView t : new TextView[]{prev, now, src}) t.setIncludeFontPadding(false);
        src.setSingleLine(true);
        src.setEllipsize(TextUtils.TruncateAt.START);
        prev.setVisibility(View.GONE);
        lines.addView(prev);
        lines.addView(now);
        lines.addView(src);
        // 상자보다 글이 길면 최근 줄이 보이게 늘 맨 아래를 보여준다
        scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(lines);
        lines.addOnLayoutChangeListener((v, a, b, d, e, f, g, i, j) -> scroll.post(this::toEnd));
        scroll.addOnLayoutChangeListener((v, a, b, d, e, f, g, i, j) -> scroll.post(this::toEnd));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        corner = text(20, 0xFFDDDDDD);
        corner.setText("◢");
        corner.setContentDescription("크기 조절");
        corner.setGravity(Gravity.BOTTOM | Gravity.END);
        corner.setPadding(0, 0, px(5), px(2));
        setSpeaking(speaking);

        lp = params(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        // 안드로이드 12부터는 이 값보다 진한 창 아래로는 터치가 넘어가지 않는다
        if (Build.VERSION.SDK_INT >= 31)
            lp.alpha = Math.min(1f, c.getSystemService(InputManager.class).getMaximumObscuringOpacityForTouch());
        barLp = params(0);
        cornerLp = params(0);
        drag(bar, false, null);
        drag(dots, false, this::unfold);
        drag(corner, true, null);
        style();
        load();
    }

    void show() {
        wm.addView(root, lp);
        attached = true;
        wm.addView(bar, barLp);
        wm.addView(corner, cornerLp);
        cornerView = corner;
        bodyView = root;
        c.getSystemService(DisplayManager.class).registerDisplayListener(turned, main);
        prefs.registerOnSharedPreferenceChangeListener(watch);
        touched();
    }
    void hide() {
        if (!attached) return;
        attached = false;
        main.removeCallbacks(fold);
        cornerView = bodyView = null;
        c.getSystemService(DisplayManager.class).unregisterDisplayListener(turned);
        prefs.unregisterOnSharedPreferenceChangeListener(watch);
        for (View v : new View[]{root, bar, corner}) if (v.isAttachedToWindow()) wm.removeView(v);
    }
    private WindowManager.LayoutParams params(int extra) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | extra,
                PixelFormat.TRANSLUCENT);
        // 상태 표시줄이 숨거나 나타나도 자리가 흔들리지 않게 화면 전체를 기준으로 삼는다
        if (Build.VERSION.SDK_INT >= 30) {
            p.setFitInsetsTypes(0);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    /** 메뉴를 만질 때마다 접히는 시간을 미룬다. 조절 줄을 펴 둔 동안은 접지 않는다. */
    private void touched() {
        main.removeCallbacks(fold);
        if (panel.getVisibility() != View.VISIBLE) main.postDelayed(fold, FOLD_MS);
    }
    private void fold() { setFolded(true); }
    private void unfold() { setFolded(false); touched(); }
    private void setFolded(boolean f) {
        folded = f;
        open.setVisibility(f ? View.GONE : View.VISIBLE);
        dots.setVisibility(f ? View.VISIBLE : View.GONE);
        corner.setVisibility(f ? View.GONE : View.VISIBLE);
        apply();
    }
    /** 화면을 돌리면 그 방향에서 쓰던 자리로 */
    void reload() { load(); apply(); }
    void setSpeaking(boolean on) { voice.setText(on ? "음성 켜짐" : "음성 꺼짐"); }
    void status(String s) { now.setText(s); fit(); }

    void caption(String source, String korean, boolean done) {
        prev.setText(doneText);
        prev.setVisibility(doneText.isEmpty() ? View.GONE : View.VISIBLE);
        now.setText(korean);
        src.setText(source);
        fit();
        if (done) doneText = korean;
    }

    /** 윗줄이 반쯤 잘려 보이지 않게, 통째로 들어가는 줄만 보여준다. */
    private void fit() {
        int room = lp.height - padTop - scroll.getPaddingBottom();
        int wide = View.MeasureSpec.makeMeasureSpec(Math.max(1, w - scroll.getPaddingLeft() - scroll.getPaddingRight()), View.MeasureSpec.EXACTLY);
        int free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        room -= src.getVisibility() == View.VISIBLE ? textHeight(12, 1) : 0;
        now.measure(wide, free);
        int cut = 0;
        if (now.getMeasuredHeight() > room) {
            int line = Math.max(1, textHeight(prefs.getInt("size", 20), 2) / 2);
            cut = room > line ? room % line : 0;
            prev.setVisibility(View.GONE);
        } else if (!doneText.isEmpty()) {
            prev.setVisibility(View.VISIBLE);
            prev.measure(wide, free);
            if (now.getMeasuredHeight() + prev.getMeasuredHeight() > room) prev.setVisibility(View.GONE);
        }
        scroll.setPadding(scroll.getPaddingLeft(), padTop + cut, scroll.getPaddingRight(), scroll.getPaddingBottom());
    }
    private int padTop;

    /** 한글 글꼴은 줄 높이가 달라서 실제로 재어 본다 */
    private int textHeight(float sp, int n) {
        TextView t = text(Math.round(sp), 0);
        t.setIncludeFontPadding(false);
        t.setText(n == 2 ? "가g\n가g" : "가g");
        t.measure(0, 0);
        return t.getMeasuredHeight();
    }

    private void toEnd() { scroll.scrollTo(0, Math.max(0, lines.getHeight() + scroll.getPaddingTop() + scroll.getPaddingBottom() - scroll.getHeight())); }

    private void togglePanel() {
        panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        apply();
        touched();
    }

    private void style() {
        int clear = prefs.getInt("clear", DEFAULT_CLEAR), sp = prefs.getInt("size", 20);
        bg.setColor(shade(clear));
        root.invalidate();
        now.setTextSize(sp);
        prev.setTextSize(sp * 0.8f);
        src.setVisibility(prefs.getBoolean("source", true) ? View.VISIBLE : View.GONE);
        clearLabel.setText("투명도 " + clear + "%");
        sizeLabel.setText("글자 " + sp);
        if (clearBar.getProgress() != clear) clearBar.setProgress(clear);
        if (sizeBar.getProgress() != sp) sizeBar.setProgress(sp);
    }
    static int shade(int clear) { return Color.argb(Math.round(255 * (100 - clear) / 100f), 16, 16, 16); }

    // ---- 자리와 크기: 세로·가로 화면별로 화면에 대한 비율로 저장 ----
    @SuppressWarnings("deprecation")
    private DisplayMetrics screen() {
        DisplayMetrics m = new DisplayMetrics();
        c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m);
        return m;
    }
    private String key() {
        DisplayMetrics m = screen();
        return m.widthPixels > m.heightPixels ? "area_land" : "area_port";
    }
    private int statusBar() {
        if (Build.VERSION.SDK_INT >= 30)
            return wm.getMaximumWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id == 0 ? px(24) : c.getResources().getDimensionPixelSize(id);
    }
    private void load() {
        DisplayMetrics m = screen();
        shownW = m.widthPixels;
        shownH = m.heightPixels;
        String s = prefs.getString(key(), null);
        if (s != null) {
            String[] p = s.split(",");
            x = Math.round(Float.parseFloat(p[0]) * shownW);
            y = Math.round(Float.parseFloat(p[1]) * shownH);
            w = Math.round(Float.parseFloat(p[2]) * shownW);
            h = Math.round(Float.parseFloat(p[3]) * shownH);
        } else {
            // 16:9 영상이 세로 화면에서는 맨 위에, 가로 화면에서는 가운데에 꽉 차게 있다고 보고 그 아래쪽에 둔다
            boolean land = shownW > shownH;
            int vw = land ? Math.min(shownW, shownH * 16 / 9) : shownW;
            int bottom = land ? shownH : statusBar() + vw * 9 / 16;
            w = Math.round(vw * .9f);
            h = textHeight(prefs.getInt("size", 20), 2) + padding()
                    + (prefs.getBoolean("source", true) ? textHeight(12, 1) : 0);
            x = (shownW - w) / 2;
            y = bottom - h - px(land ? 12 : 6);
        }
        limit();
    }
    private int padding() { return px(5) + px(6); }
    private void save() {
        DisplayMetrics m = screen();
        prefs.edit().putString(key(), (float) x / m.widthPixels + "," + (float) y / m.heightPixels + ","
                + (float) w / m.widthPixels + "," + (float) h / m.heightPixels).apply();
    }
    private void limit() {
        DisplayMetrics m = screen();
        w = clamp(w, Math.min(px(250), m.widthPixels), m.widthPixels);
        h = clamp(h, px(48), m.heightPixels);
        x = clamp(x, 0, m.widthPixels - w);
        y = clamp(y, 0, m.heightPixels - h);
        // 메뉴는 글 위쪽으로 펼쳐져서 글 자리는 그대로다
        int menu = folded ? 0 : px(BAR) + (panel.getVisibility() == View.VISIBLE ? panelH : 0);
        lp.x = x;
        lp.y = Math.max(0, Math.min(y - menu, m.heightPixels - h - menu));
        lp.width = w;
        lp.height = h + menu;
        barLp.width = folded ? px(48) : w;
        barLp.height = folded ? px(BAR) : menu;
        barLp.x = folded ? x + w - px(48) : x;
        barLp.y = lp.y;
        cornerLp.width = cornerLp.height = px(48);
        cornerLp.x = x + w - px(48);
        cornerLp.y = lp.y + lp.height - px(48);
        padTop = menu + px(5);
        scroll.setPadding(px(14), padTop, px(folded ? 44 : 36), px(6));
        fit();
    }
    private void apply() {
        limit();
        if (!attached) return;
        wm.updateViewLayout(root, lp);
        wm.updateViewLayout(bar, barLp);
        wm.updateViewLayout(corner, cornerLp);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void drag(View v, boolean resize, Runnable tap) {
        final float[] s = new float[4];
        final boolean[] moved = {false};
        final int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        v.setOnTouchListener((q, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    s[0] = e.getRawX(); s[1] = e.getRawY();
                    moved[0] = false;
                    s[2] = resize ? w : x; s[3] = resize ? h : y;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!moved[0] && Math.hypot(e.getRawX() - s[0], e.getRawY() - s[1]) < slop) break;
                    moved[0] = true;
                    int a = Math.round(s[2] + e.getRawX() - s[0]), b = Math.round(s[3] + e.getRawY() - s[1]);
                    if (resize) {
                        // 왼쪽 위는 그대로 두고 화면 끝까지만 늘린다
                        w = Math.min(a, screen().widthPixels - x);
                        h = Math.min(b, screen().heightPixels - y);
                    } else { x = a; y = b; }
                    apply();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (moved[0]) save();
                    else if (tap != null && e.getActionMasked() == MotionEvent.ACTION_UP) tap.run();
                    break;
            }
            touched();
            return true;
        });
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(Math.max(lo, hi), v)); }
    private int px(float v) { return Math.round(v * dp); }
    private TextView text(int sp, int color) {
        TextView t = new Outlined(c, px(3));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }
    private TextView button(String s, Runnable r) {
        TextView t = text(14, Color.WHITE);
        t.setText(s);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(px(44));
        t.setPadding(px(9), 0, px(9), 0);
        t.setOnClickListener(v -> { r.run(); if (attached) touched(); });
        return t;
    }
    private SeekBar slider(String key, int min, int max) {
        SeekBar b = new SeekBar(c);
        b.setMin(min);
        b.setMax(max);
        b.setContentDescription(key.equals("clear") ? "바탕 투명도" : "글자 크기");
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int n, boolean user) { if (user) prefs.edit().putInt(key, n).apply(); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return b;
    }
    private View row(TextView label, SeekBar b) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(label, new LinearLayout.LayoutParams(px(92), -2));
        r.addView(b, new LinearLayout.LayoutParams(0, px(48), 1));
        return r;
    }

    /** 바탕이 투명해도 읽히도록 검은 테두리를 두른 글자 */
    @SuppressLint({"AppCompatCustomView", "ViewConstructor"})
    static final class Outlined extends TextView {
        private final float edge;
        private boolean drawing;
        Outlined(Context c, float edge) { super(c); this.edge = edge; }
        @Override public void invalidate() { if (!drawing) super.invalidate(); }
        @Override protected void onDraw(Canvas k) {
            drawing = true;
            ColorStateList fill = getTextColors();
            getPaint().setStyle(Paint.Style.STROKE);
            getPaint().setStrokeJoin(Paint.Join.ROUND);
            getPaint().setStrokeWidth(edge);
            setTextColor(Color.BLACK);
            super.onDraw(k);
            getPaint().setStyle(Paint.Style.FILL);
            setTextColor(fill);
            super.onDraw(k);
            drawing = false;
        }
    }
}
