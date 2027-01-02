package com.claude.livecaption;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 다른 앱 위에 뜨는 자막 상자. 끌어서 위아래로 옮긴다. */
final class Overlay {
    private final WindowManager wm;
    private final WindowManager.LayoutParams lp;
    private final LinearLayout box;
    private final TextView prev, now, src, voice;
    private final float dp;
    private String doneText = "";
    private boolean attached;

    @SuppressLint("ClickableViewAccessibility")
    Overlay(Context c, int sizeSp, boolean showSource, boolean speaking, Runnable onVoice, Runnable onClose) {
        wm = c.getSystemService(WindowManager.class);
        dp = c.getResources().getDisplayMetrics().density;
        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(14), px(4), px(14), px(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD9101010);
        bg.setCornerRadius(px(12));
        box.setBackground(bg);

        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView grip = text(c, 12, 0xFFAAAAAA);
        grip.setText("끌어서 옮기기");
        bar.addView(grip, new LinearLayout.LayoutParams(0, -2, 1));
        voice = button(c, "", onVoice);
        bar.addView(voice);
        bar.addView(button(c, "닫기", onClose));
        box.addView(bar);

        prev = text(c, Math.round(sizeSp * 0.8f), 0xFFBDBDBD);
        prev.setMaxLines(2);
        prev.setEllipsize(TextUtils.TruncateAt.START);
        now = text(c, sizeSp, Color.WHITE);
        now.setMaxLines(4);
        now.setEllipsize(TextUtils.TruncateAt.START);
        src = text(c, 12, 0xFF9FC7D4);
        src.setMaxLines(2);
        src.setEllipsize(TextUtils.TruncateAt.START);
        prev.setVisibility(View.GONE);
        src.setVisibility(showSource ? View.VISIBLE : View.GONE);
        box.addView(prev);
        box.addView(now);
        box.addView(src);
        setSpeaking(speaking);

        lp = new WindowManager.LayoutParams(-1, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        lp.horizontalMargin = 0.02f;
        lp.y = px(72);
        final float[] s = new float[2];
        box.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { s[0] = e.getRawY(); s[1] = lp.y; }
            else if (e.getAction() == MotionEvent.ACTION_MOVE && attached) {
                int max = c.getResources().getDisplayMetrics().heightPixels - box.getHeight();
                lp.y = Math.max(0, Math.min(Math.max(0, max), Math.round(s[1] + s[0] - e.getRawY())));
                wm.updateViewLayout(box, lp);
            }
            return true;
        });
    }

    void show() { wm.addView(box, lp); attached = true; }
    void hide() { if (attached) { attached = false; wm.removeView(box); } }
    void setSpeaking(boolean on) { voice.setText(on ? "음성 켜짐" : "음성 꺼짐"); }
    void status(String s) { now.setText(s); }

    void caption(String source, String korean, boolean done) {
        prev.setText(doneText);
        prev.setVisibility(doneText.isEmpty() ? View.GONE : View.VISIBLE);
        now.setText(korean);
        src.setText(source);
        if (done) doneText = korean;
    }

    private int px(float v) { return Math.round(v * dp); }
    private TextView text(Context c, int sp, int color) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }
    private TextView button(Context c, String s, Runnable r) {
        TextView t = text(c, 14, Color.WHITE);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(px(44));
        t.setPadding(px(12), 0, px(12), 0);
        t.setOnClickListener(v -> r.run());
        return t;
    }
}
