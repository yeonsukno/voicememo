package com.claude.livecaption;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import com.google.mlkit.nl.translate.Translator;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private Spinner langs;
    private Button start;
    private TextView status;
    private ProgressBar bar;
    private SeekBar sizeBar, clearBar;
    private boolean busy, waitingOverlay;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("s", MODE_PRIVATE);
        float d = getResources().getDisplayMetrics().density;
        int p = Math.round(24 * d);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(p, p, p, p);

        v.addView(label("실시간 통역 자막", 26));
        v.addView(gap(label("유튜브 같은 앱의 외국어 소리를 듣고 한국어 자막을 화면 위에 띄워요.", 16), 8));

        v.addView(gap(label("영상의 언어", 14), 28));
        langs = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item);
        for (Lang l : Lang.values()) a.add(l.label);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        langs.setAdapter(a);
        langs.setSelection(Lang.of(prefs.getString("lang", "EN")).ordinal());
        langs.setMinimumHeight(Math.round(48 * d));
        langs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> x, View y, int i, long id) {
                prefs.edit().putString("lang", Lang.values()[i].name()).apply();
                if (!busy) refresh();
            }
            @Override public void onNothingSelected(AdapterView<?> x) { }
        });
        v.addView(langs);

        start = new Button(this);
        start.setTextSize(18);
        start.setMinHeight(Math.round(56 * d));
        start.setOnClickListener(x -> {
            if (CaptionService.running) {
                stopService(new Intent(this, CaptionService.class));
                start.postDelayed(this::refresh, 300);
            } else begin();
        });
        v.addView(gap(start, 24));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setVisibility(View.GONE);
        v.addView(gap(bar, 8));
        status = label("", 14);
        v.addView(gap(status, 8));

        v.addView(toggle("한국어 음성으로 읽어주기", "voice", false));
        v.addView(toggle("원문도 함께 보기", "source", true));

        TextView sample = new Overlay.Outlined(this, 3 * d);
        sample.setText("자막은 이렇게 보여요");
        sample.setTextSize(prefs.getInt("size", 20));
        sample.setTextColor(Color.WHITE);
        sample.setPadding(p / 2, p / 2, p / 2, p / 2);
        sample.setBackgroundColor(Overlay.shade(prefs.getInt("clear", Overlay.DEFAULT_CLEAR)));
        v.addView(gap(label("글자 크기", 14), 16));
        v.addView(gap(sizeBar = slider("size", Overlay.MIN_SP, Overlay.MAX_SP, 20, sample::setTextSize), 8));
        v.addView(gap(label("바탕 투명도 (오른쪽으로 갈수록 투명)", 14), 16));
        v.addView(gap(clearBar = slider("clear", 0, 100, Overlay.DEFAULT_CLEAR, n -> sample.setBackgroundColor(Overlay.shade(n))), 8));
        v.addView(gap(sample, 8));
        Button reset = new Button(this);
        reset.setText("자막 위치와 영역 처음대로");
        reset.setOnClickListener(x -> {
            prefs.edit().remove("box_port").remove("box_land").apply();
            Toast.makeText(this, "처음 위치와 크기로 돌렸어요", Toast.LENGTH_SHORT).show();
        });
        v.addView(gap(reset, 8));

        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.addView(v);
        setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume();
        // 자막 상자에서 바꾼 값을 여기에도 보여준다
        sizeBar.setProgress(prefs.getInt("size", 20));
        clearBar.setProgress(prefs.getInt("clear", Overlay.DEFAULT_CLEAR));
        if (waitingOverlay) {
            waitingOverlay = false;
            if (Settings.canDrawOverlays(this)) { begin(); return; }
        }
        if (!busy) refresh();
    }

    private Lang lang() { return Lang.values()[langs.getSelectedItemPosition()]; }

    private void refresh() {
        start.setText(CaptionService.running ? "통역 끝내기" : "통역 시작");
        Lang l = lang();
        status.setText(Models.ready(this, l) ? ""
                : "처음 한 번은 " + l.label + " 인식 파일(약 " + l.mb + "MB)과 번역 파일을 내려받아요. 와이파이를 권해요.");
    }

    /** 권한 → 파일 준비 → 화면 공유 동의 순서. 빠진 것부터 차례로 처리한다. */
    private void begin() {
        if (busy) return;
        if (!Settings.canDrawOverlays(this)) {
            waitingOverlay = true;
            Toast.makeText(this, "목록에서 '실시간 통역 자막'을 켜고 돌아와 주세요", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        prepare();
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin();
        else status.setText("영상 소리를 받으려면 '녹음' 권한이 필요해요. 설정 > 앱 > 실시간 통역 자막에서 켤 수 있어요.");
    }

    private void prepare() {
        final Lang l = lang();
        busy(true);
        new Thread(() -> {
            try {
                if (!Models.ready(this, l)) Models.download(this, l, pc -> runOnUiThread(() -> {
                    bar.setIndeterminate(false);
                    bar.setProgress(pc);
                    status.setText(l.label + " 인식 파일 내려받는 중 " + pc + "%");
                }));
                runOnUiThread(() -> translation(l));
            } catch (Exception e) {
                runOnUiThread(() -> fail("내려받지 못했어요. 인터넷을 확인하고 다시 눌러 주세요. (" + e.getMessage() + ")"));
            }
        }).start();
    }

    private void translation(Lang l) {
        bar.setIndeterminate(true);
        status.setText("번역 파일 준비하는 중…");
        Translator t = Interpreter.translator(l);
        t.downloadModelIfNeeded(Interpreter.anyNetwork()).addOnCompleteListener(r -> {
            t.close();
            if (isDestroyed()) return;
            if (!r.isSuccessful()) { fail("번역 파일을 내려받지 못했어요. 인터넷을 확인하고 다시 눌러 주세요."); return; }
            busy(false);
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            startActivityForResult(Build.VERSION.SDK_INT >= 34
                    ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                    : m.createScreenCaptureIntent(), 2);
        });
    }

    @Override protected void onActivityResult(int q, int code, Intent data) {
        if (q != 2) return;
        if (code != RESULT_OK || data == null) {
            status.setText("소리를 받으려면 화면 공유에 동의해야 해요. 화면은 저장하거나 보내지 않아요.");
            return;
        }
        startForegroundService(new Intent(this, CaptionService.class)
                .putExtra(CaptionService.CODE, code).putExtra(CaptionService.DATA, data));
        Intent yt = getPackageManager().getLaunchIntentForPackage("com.google.android.youtube");
        if (yt != null) startActivity(yt); else moveTaskToBack(true);
    }

    private void busy(boolean on) {
        busy = on;
        start.setEnabled(!on);
        langs.setEnabled(!on);
        bar.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) refresh();
    }
    private void fail(String s) { busy(false); status.setText(s); }

    private TextView label(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        return t;
    }
    private View gap(View v, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.topMargin = Math.round(top * getResources().getDisplayMetrics().density);
        v.setLayoutParams(l);
        return v;
    }
    private SeekBar slider(String key, int min, int max, int def, java.util.function.IntConsumer show) {
        SeekBar b = new SeekBar(this);
        b.setMin(min);
        b.setMax(max);
        b.setProgress(prefs.getInt(key, def));
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int n, boolean user) {
                if (user) prefs.edit().putInt(key, n).apply();
                show.accept(n);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return b;
    }
    private View toggle(String s, String key, boolean def) {
        Switch w = new Switch(this);
        w.setText(s);
        w.setTextSize(16);
        w.setGravity(Gravity.CENTER_VERTICAL);
        w.setMinHeight(Math.round(48 * getResources().getDisplayMetrics().density));
        w.setChecked(prefs.getBoolean(key, def));
        w.setOnCheckedChangeListener((x, on) -> prefs.edit().putBoolean(key, on).apply());
        return gap(w, 8);
    }
}
