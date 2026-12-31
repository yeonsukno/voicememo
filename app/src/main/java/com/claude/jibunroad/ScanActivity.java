package com.claude.jibunroad;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 송장을 비추면 자동으로 읽어 지도에 추가하고, 바로 다음 송장을 기다린다. */
public class ScanActivity extends ComponentActivity {
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private Ocr ocr;
    private PreviewView preview;
    private TextView title, message, again;
    private View torch;
    private Camera camera;
    private int added;
    // 아래는 분석 스레드에서만 쓴다
    private int turn, misses;
    private String lastKey = "", doneKey = "";
    private long doneSeen;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ocr = new Ocr();
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        root.addView(preview);

        torch = Ui.round(this, R.drawable.ic_torch, "손전등", v -> toggleTorch());
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.TOP | Gravity.END);
        tp.setMargins(0, Ui.dp(this, 16), Ui.dp(this, 16), 0);
        root.addView(torch, tp);

        LinearLayout panel = Ui.column(this);
        panel.setBackgroundColor(Color.WHITE);
        int p = Ui.dp(this, 16);
        panel.setPadding(p, p, p, p);
        title = Ui.text(this, "송장의 ‘받는분’ 주소를 비춰 주세요", 18, Ui.INK, true);
        message = Ui.text(this, "눕혀져 있어도 읽어요. 삑 소리가 나면 다음 송장으로 넘어가세요.", 15, Ui.SUB, false);
        panel.addView(title);
        panel.addView(message, Ui.top(this, 4));
        again = Ui.button(this, "같은 주소 1개 더", false, null);
        again.setVisibility(View.GONE);
        panel.addView(again, Ui.top(this, 12));
        panel.addView(Ui.button(this, "지도 보기", true, v -> finish()), Ui.top(this, 12));
        root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) { start(); return; }
        title.setText("카메라 권한이 필요해요");
        message.setText("설정에서 카메라를 허용한 뒤 다시 열어 주세요.");
        again.setText("설정 열기");
        again.setVisibility(View.VISIBLE);
        again.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        work.execute(() -> ocr.close());
        work.shutdown();
    }

    private void start() {
        ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            try {
                ProcessCameraProvider cp = f.get();
                if (isDestroyed()) return;
                Preview pv = new Preview.Builder().build();
                pv.setSurfaceProvider(preview.getSurfaceProvider());
                ImageAnalysis ia = new ImageAnalysis.Builder().setTargetResolution(new Size(1080, 1920))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                ia.setAnalyzer(work, this::analyze);
                cp.unbindAll();
                camera = cp.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ia);
                torch.setVisibility(camera.getCameraInfo().hasFlashUnit() ? View.VISIBLE : View.GONE);
            } catch (Exception e) {
                title.setText("카메라를 열지 못했어요");
                message.setText("지도 화면의 ‘사진’으로 송장 사진을 고를 수 있어요.");
            }
        }, ContextCompat.getMainExecutor(this));
    }
    private void toggleTorch() {
        if (camera == null || camera.getCameraInfo().getTorchState().getValue() == null) return;
        camera.getCameraControl().enableTorch(camera.getCameraInfo().getTorchState().getValue() == 0);
    }

    private void analyze(ImageProxy image) {
        try {
            Bitmap b;
            int base;
            try { b = image.toBitmap(); base = image.getImageInfo().getRotationDegrees(); }
            finally { image.close(); }
            LabelReader.Found f = ocr.read(b, base + Ocr.TURNS[turn]);
            if (f == null || !f.sure) {
                if (++misses >= 2) { turn = (turn + 1) % Ocr.TURNS.length; misses = 0; lastKey = ""; }
                return;
            }
            misses = 0;
            String key = f.address + "|" + f.detail;
            long now = SystemClock.elapsedRealtime();
            if (key.equals(doneKey) && now - doneSeen < 4000) { doneSeen = now; return; }
            // 두 번 연속 똑같이 읽혀야 받아들인다
            if (!key.equals(lastKey)) { lastKey = key; return; }
            lastKey = "";
            doneKey = key;
            doneSeen = now;
            runOnUiThread(() -> accept(f));
        } catch (Exception ignored) { }
    }
    private void accept(LabelReader.Found f) {
        if (isDestroyed()) return;
        Store.Item old = Store.find(this, f.address, f.detail);
        signal(old == null);
        if (old != null) {
            title.setText("이미 있는 주소예요 (" + old.count + "개)");
            message.setText(old.full());
            again.setVisibility(View.VISIBLE);
            again.setOnClickListener(v -> {
                old.count++;
                Store.save();
                again.setVisibility(View.GONE);
                title.setText("같은 주소 " + old.count + "개로 늘렸어요");
            });
            return;
        }
        Store.Item x = Store.add(this, f);
        Locator.locate(this, x);
        again.setVisibility(View.GONE);
        title.setText("추가했어요 · 이번에 " + (++added) + "곳");
        message.setText(x.full());
    }
    private void signal(boolean fresh) {
        try {
            ToneGenerator t = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
            t.startTone(fresh ? ToneGenerator.TONE_PROP_BEEP : ToneGenerator.TONE_PROP_BEEP2, 150);
            preview.postDelayed(t::release, 400);
        } catch (RuntimeException ignored) { }
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(fresh ? 80 : 250, VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(fresh ? 80 : 250);
    }
}
