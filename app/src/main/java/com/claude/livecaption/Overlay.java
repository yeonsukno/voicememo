package com.claude.livecaption;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** 다른 앱 위에 뜨는 자막 상자. 끌면 옮겨지고, 오른쪽 아래 모서리를 끌면 크기가 바뀐다. */
final class Overlay {
    static final int DEFAULT_CLEAR = 15;
    static final int MIN_SP = 14, MAX_SP = 34;

    private final Context c;
    private final SharedPreferences prefs;
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final FrameLayout root;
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
        if (k == null || k.startsWith("box_")) reload(); else style();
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
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(14), 0, px(6), px(8));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView grip = text(12, 0xFFCCCCCC);
        grip.setText("끌어서 옮기기");
        grip.setSingleLine(true);
        grip.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(grip, new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(button("조절", this::togglePanel));
        voice = button("", onVoice);
        bar.addView(voice);
        bar.addView(button("닫기", onClose));
        col.addView(bar);

        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setVisibility(View.GONE);
        clearLabel = text(13, Color.WHITE);
        sizeLabel = text(13, Color.WHITE);
        clearBar = slider("clear", 0, 100);
        sizeBar = slider("size", MIN_SP, MAX_SP);
        panel.addView(row(clearLabel, clearBar));
        panel.addView(row(sizeLabel, sizeBar));
        col.addView(panel, new LinearLayout.LayoutParams(-1, panelH));

        LinearLayout lines = new LinearLayout(c);
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setGravity(Gravity.BOTTOM);
        lines.setPadding(0, 0, px(30), 0);
        prev = text(16, 0xFFCFCFCF);
        now = text(20, Color.WHITE);
        src = text(12, 0xFFA9D2E0);
        prev.setVisibility(View.GONE);
        lines.addView(prev);
        lines.addView(now);
        lines.addView(src);
        // 상자보다 글이 길면 최근 줄이 보이게 늘 맨 아래를 보여준다. 손으로 미는 동작은 상자 이동에 양보한다.
        scroll = new ScrollView(c) {
            @Override public boolean onInterceptTouchEvent(MotionEvent e) { return false; }
            @Override public boolean onTouchEvent(MotionEvent e) { return false; }
        };
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(lines);
        lines.addOnLayoutChangeListener((v, a, b, d, e, f, g, i, j) -> scroll.post(this::toEnd));
        scroll.addOnLayoutChangeListener((v, a, b, d, e, f, g, i, j) -> scroll.post(this::toEnd));
        col.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView corner = text(20, 0xFFDDDDDD);
        corner.setText("◢");
        corner.setContentDescription("크기 조절");
        corner.setGravity(Gravity.BOTTOM | Gravity.END);
        corner.setPadding(0, 0, px(5), px(2));
        root.addView(corner, new FrameLayout.LayoutParams(px(48), px(48), Gravity.BOTTOM | Gravity.END));
        setSpeaking(speaking);

        lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        drag(root, false);
        drag(corner, true);
        style();
        load();
    }

    void show() {
        wm.addView(root, lp);
        attached = true;
        prefs.registerOnSharedPreferenceChangeListener(watch);
    }
    void hide() {
        if (!attached) return;
        attached = false;
        prefs.unregisterOnSharedPreferenceChangeListener(watch);
        wm.removeView(root);
    }
    /** 화면을 돌리면 그 방향에서 쓰던 자리로 */
    void reload() { load(); apply(); }
    void setSpeaking(boolean on) { voice.setText(on ? "음성 켜짐" : "음성 꺼짐"); }
    void status(String s) { now.setText(s); }

    void caption(String source, String korean, boolean done) {
        prev.setText(doneText);
        prev.setVisibility(doneText.isEmpty() ? View.GONE : View.VISIBLE);
        now.setText(korean);
        src.setText(source);
        if (done) doneText = korean;
    }

    private void toEnd() { scroll.scrollTo(0, Math.max(0, scroll.getChildAt(0).getHeight() - scroll.getHeight())); }

    private void togglePanel() {
        panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        apply();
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
    private DisplayMetrics screen() { return c.getResources().getDisplayMetrics(); }
    private String key() {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? "box_land" : "box_port";
    }
    private void load() {
        DisplayMetrics m = screen();
        boolean land = key().equals("box_land");
        float[] v = land ? new float[]{.15f, .55f, .7f, .38f} : new float[]{.02f, .66f, .96f, .22f};
        String s = prefs.getString(key(), null);
        if (s != null) {
            String[] p = s.split(",");
            for (int i = 0; i < 4; i++) v[i] = Float.parseFloat(p[i]);
        }
        x = Math.round(v[0] * m.widthPixels);
        y = Math.round(v[1] * m.heightPixels);
        w = Math.round(v[2] * m.widthPixels);
        h = Math.round(v[3] * m.heightPixels);
        limit();
    }
    private void save() {
        DisplayMetrics m = screen();
        prefs.edit().putString(key(), (float) x / m.widthPixels + "," + (float) y / m.heightPixels + ","
                + (float) w / m.widthPixels + "," + (float) h / m.heightPixels).apply();
    }
    private void limit() {
        DisplayMetrics m = screen();
        w = clamp(w, Math.min(px(250), m.widthPixels), m.widthPixels);
        h = clamp(h, px(100), m.heightPixels);
        x = clamp(x, 0, m.widthPixels - w);
        y = clamp(y, 0, m.heightPixels - h);
        int full = Math.min(m.heightPixels, h + (panel.getVisibility() == View.VISIBLE ? panelH : 0));
        lp.x = x;
        lp.y = Math.min(y, m.heightPixels - full);
        lp.width = w;
        lp.height = full;
    }
    private void apply() { limit(); if (attached) wm.updateViewLayout(root, lp); }

    @SuppressLint("ClickableViewAccessibility")
    private void drag(View v, boolean resize) {
        final float[] s = new float[4];
        v.setOnTouchListener((q, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    s[0] = e.getRawX(); s[1] = e.getRawY();
                    s[2] = resize ? w : x; s[3] = resize ? h : y;
                    break;
                case MotionEvent.ACTION_MOVE:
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
                    save();
                    break;
            }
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
        t.setOnClickListener(v -> r.run());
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
