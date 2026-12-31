package com.claude.jibunroad;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

final class Ui {
    static final int BLUE = 0xFF14509B, INK = 0xFF17212B, SUB = 0xFF586775, LINE = 0xFFD3DCE5, WARN = 0xFF9A4A00, RED = 0xFFC8201E;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
    static LinearLayout column(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    static LinearLayout row(Context c) { LinearLayout l = new LinearLayout(c); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    static GradientDrawable box(Context c, int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radius));
        g.setStroke(dp(c, 1), stroke);
        return g;
    }
    static RippleDrawable press(Context c) { return new RippleDrawable(ColorStateList.valueOf(0x33808080), box(c, Color.WHITE, LINE, 10), null); }
    static TextView text(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    static TextView button(Context c, String s, boolean primary, View.OnClickListener l) {
        TextView t = text(c, s, 16, primary ? Color.WHITE : BLUE, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 52));
        t.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080),
            box(c, primary ? BLUE : Color.WHITE, primary ? BLUE : LINE, 10), null));
        t.setOnClickListener(l);
        return t;
    }
    static EditText field(Context c, String hint, String value) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setSelection(e.length());
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setMinHeight(dp(c, 50));
        return e;
    }
    static ImageView icon(Context c, int res, int color, int size) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setColorFilter(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, size), dp(c, size)));
        return v;
    }
    /** 지도 위에 떠 있는 작은 둥근 버튼 */
    static ImageView round(Context c, int res, String desc, View.OnClickListener l) {
        ImageView v = icon(c, res, INK, 44);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int p = dp(c, 11);
        v.setPadding(p, p, p, p);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), box(c, Color.WHITE, 0x22000000, 22), null));
        v.setElevation(dp(c, 3));
        v.setContentDescription(desc);
        v.setOnClickListener(l);
        return v;
    }
    /** 테두리 없는 아이콘 버튼 */
    static ImageView plain(Context c, int res, String desc, int color, View.OnClickListener l) {
        ImageView v = icon(c, res, color, 44);
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int p = dp(c, 11);
        v.setPadding(p, p, p, p);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), null, box(c, Color.WHITE, Color.WHITE, 22)));
        v.setContentDescription(desc);
        v.setOnClickListener(l);
        return v;
    }
    /** 아이콘 아래 작은 이름이 붙은 메뉴. strong이면 아이콘을 파란 원에 담는다 */
    static LinearLayout menu(Context c, int res, String name, String desc, boolean strong, View.OnClickListener l) {
        LinearLayout v = column(c);
        v.setGravity(Gravity.CENTER);
        v.setMinimumHeight(dp(c, 54));
        ImageView i = icon(c, res, strong ? Color.WHITE : INK, strong ? 32 : 23);
        if (strong) {
            i.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int p = dp(c, 6);
            i.setPadding(p, p, p, p);
            i.setBackground(box(c, BLUE, BLUE, 16));
        }
        v.addView(i);
        TextView t = text(c, name, 12, strong ? BLUE : INK, strong);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        v.addView(t);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22808080), null, box(c, Color.WHITE, Color.WHITE, 10)));
        v.setContentDescription(desc);
        v.setOnClickListener(l);
        return v;
    }
    /** 버튼들을 같은 너비로 한 줄에 */
    static LinearLayout equal(Context c, View... vs) {
        LinearLayout r = row(c);
        for (int i = 0; i < vs.length; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) p.leftMargin = dp(c, 8);
            r.addView(vs[i], p);
        }
        return r;
    }
    static LinearLayout.LayoutParams top(Context c, int t) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(c, t);
        return p;
    }
    static View pad(Context c, View... vs) {
        LinearLayout l = column(c);
        l.setPadding(dp(c, 24), dp(c, 12), dp(c, 24), dp(c, 4));
        for (View v : vs) l.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }
    /** 폰의 음성 인식 창을 연다. 마이크 권한은 그 창이 맡는다 */
    static void listen(Activity a, int req) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "주소를 말하세요. 예: 상광길 이십사 다시 구십이");
        try { a.startActivityForResult(i, req); }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(a, "음성 인식 앱이 없어요. Play 스토어에서 Google 앱을 설치하거나 켜 주세요.", Toast.LENGTH_LONG).show();
        }
    }
    /** 여러 후보 가운데 주소로 읽히는 첫 번째. 없으면 null */
    static LabelReader.Found heard(Context c, List<String> said) {
        if (said != null) for (String s : said) {
            LabelReader.Found f = Speech.parse(s, Store.region(c));
            if (f != null) { f.sure = true; return f; }
        }
        return null;
    }
    private Ui() {}
}
