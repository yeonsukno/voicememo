package com.claude.voicememo;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaPlayer;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class EditActivity extends Activity implements RecorderService.Listener {
    private static final int REQ_SPEECH = 1;
    private static final int REQ_PERM = 2;
    private static final int REQ_PERM_STT = 3;
    private static final int REQ_CAMERA = 4;
    private static final int REQ_GALLERY = 5;
    private File pendingCamera;
    private AlertDialog ocrDialog;
    private DB.Rec pendingStt;
    private Transcriber transcriber;
    private AlertDialog sttDialog;

    private DB db;
    private long memoId;
    private EditText titleEt, bodyEt;
    private TextView dateTv, recHeader, recBtn, sttBtn, photoBtn, photoHeader;
    private LinearLayout recList, photoList;
    private HorizontalScrollView photoScroll;
    private String lastTitle = "", lastBody = "";
    private boolean deleted;

    private MediaPlayer player;
    private long playingId = -1;
    private TextView playingBtn, playingTime;
    private SeekBar playingSeek;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateRecUi();
            updatePlayUi();
            h.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        db = DB.get(this);
        UI.styleWindow(this);

        memoId = saved != null ? saved.getLong("memo", -1) : getIntent().getLongExtra("memo", -1);
        if (saved != null && saved.getString("camera") != null) pendingCamera = new File(saved.getString("camera"));
        boolean isNew = false;
        if (memoId < 0 || db.getMemo(memoId) == null) {
            memoId = db.createMemo();
            isNew = true;
        }
        getIntent().putExtra("memo", memoId);
        DB.Memo m = db.getMemo(memoId);

        buildUi();
        titleEt.setText(m.title);
        bodyEt.setText(m.body);
        lastTitle = m.title;
        lastBody = m.body;
        dateTv.setText(UI.date(m.created));

        boolean auto = saved == null && getIntent().getBooleanExtra("autoRecord", false);
        if (saved == null && getIntent().getBooleanExtra("autoTranscribe", false)) {
            final List<DB.Rec> rs = db.recs(memoId);
            if (!rs.isEmpty()) h.post(new Runnable() { public void run() { transcribe(rs.get(rs.size() - 1)); } });
        } else if (saved == null && getIntent().getBooleanExtra("autoPhoto", false)) {
            h.post(new Runnable() { public void run() { choosePhotoSource(); } });
        } else if (auto) {
            h.post(new Runnable() { public void run() { toggleRecord(); } });
        } else if (isNew && saved == null) {
            bodyEt.requestFocus();
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UI.BG);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(UI.dp(this, 6), UI.dp(this, 6), UI.dp(this, 6), 0);
        TextView back = UI.flatButton(this, "‹  목록", UI.PRIMARY);
        back.setTextSize(17);
        TextView cal = UI.flatButton(this, "📅 일정", UI.PRIMARY);
        TextView share = UI.flatButton(this, "공유", UI.PRIMARY);
        TextView del = UI.flatButton(this, "삭제", UI.RED);
        top.addView(back);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(cal);
        top.addView(share);
        cal.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickCalendarDate(); }
        });
        top.addView(del);
        root.addView(top);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareText(); }
        });
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDeleteMemo(); }
        });

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(UI.dp(this, 20), UI.dp(this, 4), UI.dp(this, 20), UI.dp(this, 20));

        titleEt = new EditText(this);
        titleEt.setHint("제목");
        titleEt.setHintTextColor(UI.HINT);
        titleEt.setTextColor(UI.TEXT);
        titleEt.setTextSize(24);
        titleEt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        titleEt.setBackground(null);
        titleEt.setPadding(0, UI.dp(this, 8), 0, UI.dp(this, 4));
        titleEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        content.addView(titleEt);

        dateTv = UI.text(this, "", 12, UI.HINT, false);
        content.addView(dateTv);

        photoHeader = UI.text(this, "", 14, UI.SUB, true);
        photoHeader.setPadding(0, UI.dp(this, 12), 0, UI.dp(this, 8));
        content.addView(photoHeader);
        photoScroll = new HorizontalScrollView(this);
        photoScroll.setHorizontalScrollBarEnabled(false);
        photoList = new LinearLayout(this);
        photoList.setOrientation(LinearLayout.HORIZONTAL);
        photoScroll.addView(photoList);
        content.addView(photoScroll);

        bodyEt = new EditText(this);
        bodyEt.setHint("내용을 입력하거나 아래 🎤 받아쓰기로 말하거나, 📷 사진으로 글자를 넣어보세요.");
        bodyEt.setHintTextColor(UI.HINT);
        bodyEt.setTextColor(UI.TEXT);
        bodyEt.setTextSize(16);
        bodyEt.setLineSpacing(UI.dp(this, 4), 1f);
        bodyEt.setBackground(null);
        bodyEt.setGravity(Gravity.TOP | Gravity.START);
        bodyEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        bodyEt.setMinHeight(UI.dp(this, 180));
        bodyEt.setPadding(0, UI.dp(this, 14), 0, UI.dp(this, 14));
        content.addView(bodyEt, new LinearLayout.LayoutParams(-1, -2));

        recHeader = UI.text(this, "", 14, UI.SUB, true);
        recHeader.setPadding(0, UI.dp(this, 12), 0, UI.dp(this, 8));
        content.addView(recHeader);
        recList = new LinearLayout(this);
        recList.setOrientation(LinearLayout.VERTICAL);
        content.addView(recList);

        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xFFFFFFFF);
        bar.setPadding(UI.dp(this, 12), UI.dp(this, 10), UI.dp(this, 12), UI.dp(this, 10));
        bar.setPadding(UI.dp(this, 10), UI.dp(this, 10), UI.dp(this, 10), UI.dp(this, 10));
        sttBtn = UI.button(this, "🎤 받아쓰기", UI.PRIMARY_LIGHT, UI.PRIMARY);
        photoBtn = UI.button(this, "📷 사진", UI.PRIMARY_LIGHT, UI.PRIMARY);
        recBtn = UI.button(this, "● 녹음", UI.RED, 0xFFFFFFFF);
        TextView[] bs = {sttBtn, photoBtn, recBtn};
        float[] ws = {1.1f, 0.9f, 1.2f};
        for (int i = 0; i < bs.length; i++) {
            bs[i].setTextSize(15);
            bs[i].setSingleLine(true);
            bs[i].setPadding(UI.dp(this, 6), UI.dp(this, 14), UI.dp(this, 6), UI.dp(this, 14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, ws[i]);
            lp.setMargins(i == 0 ? 0 : UI.dp(this, 4), 0, i == bs.length - 1 ? 0 : UI.dp(this, 4), 0);
            bar.addView(bs[i], lp);
        }
        root.addView(bar);
        photoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { choosePhotoSource(); }
        });
        sttBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startDictation(); }
        });
        recBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleRecord(); }
        });

        setContentView(root);
    }

    // ---------- saving ----------

    private void save() {
        if (deleted) return;
        String t = titleEt.getText().toString();
        String b = bodyEt.getText().toString();
        if (!t.equals(lastTitle) || !b.equals(lastBody)) {
            db.updateMemo(memoId, t, b);
            lastTitle = t;
            lastBody = b;
        }
    }

    private void cleanupIfEmpty() {
        if (deleted) return;
        boolean recordingHere = RecorderService.running && RecorderService.memoId == memoId;
        if (titleEt.getText().toString().trim().isEmpty()
                && bodyEt.getText().toString().trim().isEmpty()
                && !recordingHere
                && db.recs(memoId).isEmpty()
                && db.photos(memoId).isEmpty()) {
            db.deleteMemo(memoId);
            deleted = true;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("memo", memoId);
        if (pendingCamera != null) out.putString("camera", pendingCamera.getPath());
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecorderService.listener = this;
        refreshRecs();
        refreshPhotos();
        updateRecUi();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
        if (RecorderService.listener == this) RecorderService.listener = null;
        h.removeCallbacks(tick);
        stopPlayback();
        if (isFinishing()) {
            cleanupIfEmpty();
            if (RecorderService.running && RecorderService.memoId == memoId) {
                Toast.makeText(this, "백그라운드에서 녹음을 계속합니다. 알림에서 정지할 수 있어요.", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- recording ----------

    private void toggleRecord() {
        if (RecorderService.running) {
            RecorderService.stop(this);
            return;
        }
        List<String> need = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (need.contains(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
            return;
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERM + 100);
        startRecording();
    }

    private void startRecording() {
        stopPlayback();
        save();
        RecorderService.start(this, memoId);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_PERM_STT) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && pendingStt != null) transcribe(pendingStt);
            else Toast.makeText(this, "음성인식에는 마이크 권한이 필요합니다.", Toast.LENGTH_LONG).show();
            pendingStt = null;
            return;
        }
        if (req != REQ_PERM) return;
        for (int i = 0; i < perms.length; i++) {
            if (Manifest.permission.RECORD_AUDIO.equals(perms[i])) {
                if (res[i] == PackageManager.PERMISSION_GRANTED) startRecording();
                else Toast.makeText(this, "녹음하려면 마이크 권한이 필요합니다.", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    public void onRecordingChanged() {
        if (RecorderService.error != null) {
            Toast.makeText(this, RecorderService.error, Toast.LENGTH_LONG).show();
            RecorderService.error = null;
        }
        refreshRecs();
        updateRecUi();
    }

    private void updateRecUi() {
        if (RecorderService.running) {
            long el = SystemClock.elapsedRealtime() - RecorderService.startElapsed;
            if (RecorderService.memoId == memoId) recBtn.setText("■ 정지 " + UI.dur(el));
            else recBtn.setText("■ 다른 녹음");
            recBtn.setBackground(UI.ripple(this, UI.RED_DARK, 14));
        } else {
            recBtn.setText("● 녹음");
            recBtn.setBackground(UI.ripple(this, UI.RED, 14));
        }
    }

    // ---------- recordings list / playback ----------

    private void refreshRecs() {
        stopPlayback();
        recList.removeAllViews();
        List<DB.Rec> recs = db.recs(memoId);
        if (recs.isEmpty()) {
            recHeader.setVisibility(View.GONE);
            return;
        }
        recHeader.setVisibility(View.VISIBLE);
        recHeader.setText("녹음 파일 " + recs.size() + "개");
        for (int i = 0; i < recs.size(); i++) recList.addView(recRow(recs.get(i), i + 1));
    }

    private View recRow(final DB.Rec r, int n) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UI.shape(this, UI.CARD, 14));
        card.setPadding(UI.dp(this, 12), UI.dp(this, 10), UI.dp(this, 12), UI.dp(this, 10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.setMargins(0, 0, 0, UI.dp(this, 8));
        card.setLayoutParams(clp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView play = UI.text(this, "▶", 16, 0xFFFFFFFF, true);
        play.setGravity(Gravity.CENTER);
        play.setBackground(UI.ripple(this, UI.PRIMARY, 22));
        int sz = UI.dp(this, 44);
        row.addView(play, new LinearLayout.LayoutParams(sz, sz));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(UI.dp(this, 12), 0, UI.dp(this, 8), 0);
        info.addView(UI.text(this, "녹음 " + n, 15, UI.TEXT, true));
        final TextView sub = UI.text(this, UI.dur(r.duration) + "  ·  " + UI.date(r.created), 12, UI.SUB, false);
        info.addView(sub);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView stt = UI.flatButton(this, "글로 변환", UI.PRIMARY);
        stt.setTextSize(13);
        row.addView(stt);
        TextView del = UI.flatButton(this, "삭제", UI.SUB);
        del.setTextSize(13);
        row.addView(del);
        stt.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { transcribe(r); }
        });
        card.addView(row);

        final SeekBar seek = new SeekBar(this);
        seek.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(0, UI.dp(this, 8), 0, 0);
        card.addView(seek, sp);

        play.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (playingId == r.id && player != null) {
                    if (player.isPlaying()) {
                        player.pause();
                        play.setText("▶");
                    } else {
                        player.start();
                        play.setText("❚❚");
                    }
                } else {
                    startPlayback(r, play, seek, sub);
                }
            }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && player != null && playingId == r.id) player.seekTo(p);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(EditActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle("녹음 삭제")
                        .setMessage("이 녹음 파일을 삭제할까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                db.deleteRec(r);
                                refreshRecs();
                            }
                        }).show();
            }
        });
        return card;
    }

    private void startPlayback(final DB.Rec r, TextView btn, SeekBar seek, TextView time) {
        stopPlayback();
        if (RecorderService.running) {
            Toast.makeText(this, "녹음 중에는 재생할 수 없어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            player = new MediaPlayer();
            player.setDataSource(r.path);
            player.prepare();
            player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer mp) { stopPlayback(); }
            });
            player.start();
        } catch (Exception e) {
            Toast.makeText(this, "재생할 수 없습니다.", Toast.LENGTH_SHORT).show();
            if (player != null) player.release();
            player = null;
            return;
        }
        playingId = r.id;
        playingBtn = btn;
        playingSeek = seek;
        playingTime = time;
        playingTime.setTag(time.getText());
        btn.setText("❚❚");
        seek.setMax(player.getDuration());
        seek.setProgress(0);
        seek.setVisibility(View.VISIBLE);
    }

    private void updatePlayUi() {
        if (player == null || playingSeek == null) return;
        try {
            int pos = player.getCurrentPosition();
            playingSeek.setProgress(pos);
            playingTime.setText(UI.dur(pos) + " / " + UI.dur(player.getDuration()));
        } catch (IllegalStateException ignored) {}
    }

    private void stopPlayback() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
        if (playingBtn != null) playingBtn.setText("▶");
        if (playingSeek != null) playingSeek.setVisibility(View.GONE);
        if (playingTime != null && playingTime.getTag() != null) playingTime.setText((CharSequence) playingTime.getTag());
        playingBtn = null;
        playingSeek = null;
        playingTime = null;
        playingId = -1;
    }

    // ---------- recording file -> text ----------

    private void transcribe(final DB.Rec r) {
        if (RecorderService.running) {
            Toast.makeText(this, "녹음 중에는 변환할 수 없어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Transcriber.supported(this)) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("변환할 수 없어요")
                    .setMessage(Build.VERSION.SDK_INT < 33
                            ? "녹음 파일을 글로 바꾸는 기능은 안드로이드 13 이상에서 사용할 수 있어요."
                            : "이 폰에서 내장(온디바이스) 음성인식을 사용할 수 없어요.\n\nGoogle 앱과 'Android System Intelligence' / 'Speech Services by Google'을 최신으로 업데이트한 뒤 다시 시도해 주세요.")
                    .setPositiveButton("확인", null).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStt = r;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_STT);
            return;
        }
        stopPlayback();
        save();
        final TextView tv = UI.text(this, "녹음 파일을 읽는 중…", 15, UI.TEXT, false);
        tv.setPadding(UI.dp(this, 24), UI.dp(this, 12), UI.dp(this, 24), UI.dp(this, 8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        transcriber = new Transcriber(this);
        sttDialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("📞 글로 변환 중 (" + UI.dur(r.duration) + ")")
                .setView(sv)
                .setCancelable(false)
                .setNegativeButton("취소", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (transcriber != null) transcriber.cancel();
                        transcriber = null;
                    }
                }).show();
        transcriber.start(r.path, new Transcriber.Callback() {
            public void onProgress(String text) {
                tv.setText(text);
            }

            public void onDone(String text) {
                closeSttDialog();
                if (text.isEmpty()) {
                    Toast.makeText(EditActivity.this, "인식된 말이 없습니다.", Toast.LENGTH_LONG).show();
                    return;
                }
                String cur = bodyEt.getText().toString();
                String add = "[녹음 내용 · " + UI.date(r.created) + "]\n" + text;
                bodyEt.setText(cur.trim().isEmpty() ? add : cur.replaceAll("\\s+$", "") + "\n\n" + add);
                save();
                Toast.makeText(EditActivity.this, "변환한 글을 메모에 추가했어요.", Toast.LENGTH_SHORT).show();
            }

            public void onError(String message) {
                closeSttDialog();
                new AlertDialog.Builder(EditActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle("변환 실패").setMessage(message).setPositiveButton("확인", null).show();
            }
        });
        tv.setText("음성을 글로 바꾸는 중…\n녹음 길이만큼 걸릴 수 있어요. 화면을 켜 둔 채 기다려 주세요.");
    }

    private void closeSttDialog() {
        transcriber = null;
        if (sttDialog != null && sttDialog.isShowing()) {
            try { sttDialog.dismiss(); } catch (Exception ignored) {}
        }
        sttDialog = null;
    }

    @Override
    protected void onDestroy() {
        if (transcriber != null) transcriber.cancel();
        closeSttDialog();
        if (ocrDialog != null && ocrDialog.isShowing()) {
            try { ocrDialog.dismiss(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    // ---------- speech to text ----------

    private void startDictation() {
        if (RecorderService.running) {
            Toast.makeText(this, "녹음 중에는 받아쓰기를 사용할 수 없어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        stopPlayback();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR");
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "말씀하세요");
        try {
            startActivityForResult(i, REQ_SPEECH);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "이 기기에서 음성 인식을 사용할 수 없습니다. (Google 앱 필요)", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAMERA) { onCameraResult(res); return; }
        if (req == REQ_GALLERY) { onGalleryResult(res, data); return; }
        if (req != REQ_SPEECH || res != RESULT_OK || data == null) return;
        ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (r == null || r.isEmpty()) return;
        String said = r.get(0).trim();
        if (said.isEmpty()) return;
        int start = bodyEt.hasFocus() ? Math.max(0, bodyEt.getSelectionStart()) : bodyEt.length();
        CharSequence before = bodyEt.getText().subSequence(0, start);
        String ins = said;
        if (before.length() > 0) {
            char last = before.charAt(before.length() - 1);
            if (last != ' ' && last != '\n') ins = " " + ins;
        }
        bodyEt.getText().insert(start, ins);
        bodyEt.requestFocus();
        bodyEt.setSelection(start + ins.length());
        save();
    }

    // ---------- photos ----------

    private void choosePhotoSource() {
        // 녹음과 사진은 따로: 이 메모에서 녹음 중이면 녹음을 먼저 끝내고 저장한다.
        if (RecorderService.running && RecorderService.memoId == memoId) {
            RecorderService.stop(this);
            Toast.makeText(this, "녹음을 끝내고 저장했어요.", Toast.LENGTH_SHORT).show();
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("사진으로 입력")
                .setItems(new String[]{"📷  카메라로 촬영", "🖼  갤러리에서 선택"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) takePhoto();
                        else pickPhotos();
                    }
                }).show();
    }

    private void takePhoto() {
        save();
        stopPlayback();
        File f = PhotoHelper.newFile(this);
        Uri uri = PhotoProvider.uriFor(f);
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
        i.setClipData(ClipData.newRawUri("photo", uri));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        pendingCamera = f;
        try {
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) {
            pendingCamera = null;
            Toast.makeText(this, "카메라 앱을 찾을 수 없어요.", Toast.LENGTH_LONG).show();
        }
    }

    private void pickPhotos() {
        save();
        stopPlayback();
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(Intent.createChooser(i, "사진 선택"), REQ_GALLERY);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "사진을 고를 수 있는 앱이 없어요.", Toast.LENGTH_LONG).show();
        }
    }

    private void onCameraResult(int res) {
        final File f = pendingCamera;
        pendingCamera = null;
        if (f == null) return;
        if (res != RESULT_OK || !f.exists() || f.length() == 0) {
            f.delete();
            return;
        }
        Toast.makeText(this, "사진을 저장하는 중…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                boolean ok;
                try { PhotoHelper.normalize(f); ok = true; } catch (Throwable e) { ok = f.exists() && f.length() > 0; }
                final boolean fine = ok;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (!fine || deleted) { f.delete(); return; }
                        long id = db.addPhoto(memoId, f.getPath());
                        refreshPhotos();
                        DB.Photo p = findPhoto(id);
                        if (p != null && !isFinishing()) extractText(p, true);
                    }
                });
            }
        }).start();
    }

    private void onGalleryResult(int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<Uri>();
        if (data.getClipData() != null) {
            ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) {
                if (cd.getItemAt(i).getUri() != null) uris.add(cd.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        Toast.makeText(this, "사진을 가져오는 중…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            public void run() {
                final List<String> paths = new ArrayList<String>();
                int failed = 0;
                for (Uri u : uris) {
                    try { paths.add(PhotoHelper.importUri(EditActivity.this, u).getPath()); } catch (Throwable e) { failed++; }
                }
                final int fail = failed;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (deleted) {
                            for (String p : paths) new File(p).delete();
                            return;
                        }
                        long last = -1;
                        for (String p : paths) last = db.addPhoto(memoId, p);
                        refreshPhotos();
                        if (fail > 0) Toast.makeText(EditActivity.this, "사진 " + fail + "장을 가져오지 못했어요.", Toast.LENGTH_LONG).show();
                        if (paths.size() == 1) {
                            DB.Photo p = findPhoto(last);
                            if (p != null && !isFinishing()) extractText(p, true);
                        } else if (paths.size() > 1) {
                            Toast.makeText(EditActivity.this, "사진 " + paths.size() + "장을 추가했어요. 사진을 누르면 글자를 추출할 수 있어요.", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    private DB.Photo findPhoto(long id) {
        for (DB.Photo p : db.photos(memoId)) if (p.id == id) return p;
        return null;
    }

    private void refreshPhotos() {
        photoList.removeAllViews();
        List<DB.Photo> ps = db.photos(memoId);
        if (ps.isEmpty()) {
            photoHeader.setVisibility(View.GONE);
            photoScroll.setVisibility(View.GONE);
            return;
        }
        photoHeader.setVisibility(View.VISIBLE);
        photoScroll.setVisibility(View.VISIBLE);
        photoHeader.setText("사진 " + ps.size() + "장  ·  눌러서 크게 보기 / 글자 추출");
        int sz = UI.dp(this, 150);
        for (final DB.Photo p : ps) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(UI.shape(this, 0xFFE5E7EB, 12));
            iv.setClipToOutline(true);
            Bitmap bm = PhotoHelper.load(p.path, sz * 2);
            if (bm != null) iv.setImageBitmap(bm);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
            lp.setMargins(0, 0, UI.dp(this, 8), 0);
            iv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { viewPhoto(p); }
            });
            photoList.addView(iv, lp);
        }
    }

    private void viewPhoto(final DB.Photo p) {
        final Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF000000);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int max = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        Bitmap bm = PhotoHelper.load(p.path, Math.min(max, 2048));
        if (bm != null) iv.setImageBitmap(bm);
        box.addView(iv, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(UI.dp(this, 8), UI.dp(this, 8), UI.dp(this, 8), UI.dp(this, 12));
        TextView ocr = UI.flatButton(this, "글자 추출", 0xFFFFFFFF);
        TextView share = UI.flatButton(this, "공유", 0xFFFFFFFF);
        TextView del = UI.flatButton(this, "삭제", 0xFFFF6B6B);
        TextView close = UI.flatButton(this, "닫기", 0xFFFFFFFF);
        TextView[] bs = {ocr, share, del, close};
        for (TextView b : bs) bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(bar);
        ocr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); extractText(p, false); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sharePhoto(p); }
        });
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(EditActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle("사진 삭제")
                        .setMessage("이 사진을 삭제할까요?")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface di, int w) {
                                db.deletePhoto(p);
                                d.dismiss();
                                refreshPhotos();
                            }
                        }).show();
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        d.setContentView(box);
        d.show();
    }

    private void sharePhoto(DB.Photo p) {
        Uri uri = PhotoProvider.uriFor(new File(p.path));
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("image/jpeg");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.setClipData(ClipData.newRawUri("photo", uri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "사진 공유"));
    }

    /** 사진 속 글자를 인식해 확인 창을 띄운다. afterAdd: 방금 추가한 사진이면 글자가 없을 때 조용히 넘어간다. */
    private void extractText(final DB.Photo p, final boolean afterAdd) {
        final AlertDialog wait = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("📷 글자 인식 중")
                .setMessage("사진에서 글자를 찾고 있어요…")
                .setCancelable(false)
                .show();
        ocrDialog = wait;
        PhotoHelper.ocr(p.path, new PhotoHelper.OcrCallback() {
            public void onDone(String text) {
                if (!dismissWait(wait)) return;
                if (text.isEmpty()) {
                    Toast.makeText(EditActivity.this,
                            afterAdd ? "사진을 메모에 추가했어요. (인식된 글자 없음)" : "사진에서 글자를 찾지 못했어요.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                showOcrResult(text);
            }

            public void onError(String message) {
                if (!dismissWait(wait)) return;
                new AlertDialog.Builder(EditActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle("글자 인식 실패").setMessage(message).setPositiveButton("확인", null).show();
            }
        });
    }

    private boolean dismissWait(AlertDialog wait) {
        if (ocrDialog == wait) ocrDialog = null;
        try { wait.dismiss(); } catch (Exception ignored) {}
        return !isFinishing() && !isDestroyed() && !deleted;
    }

    private void showOcrResult(String text) {
        final EditText et = new EditText(this);
        et.setText(text);
        et.setTextSize(15);
        et.setTextColor(UI.TEXT);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMaxLines(12);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(UI.dp(this, 20), UI.dp(this, 8), UI.dp(this, 20), 0);
        wrap.addView(et, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("사진에서 찾은 글자")
                .setMessage("필요하면 고친 뒤 메모에 넣으세요.")
                .setView(wrap)
                .setNegativeButton("넣지 않기", null)
                .setPositiveButton("메모에 넣기", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String add = et.getText().toString().trim();
                        if (add.isEmpty()) return;
                        String cur = bodyEt.getText().toString();
                        bodyEt.setText(cur.trim().isEmpty() ? add : cur.replaceAll("\\s+$", "") + "\n\n" + add);
                        bodyEt.setSelection(bodyEt.length());
                        save();
                        Toast.makeText(EditActivity.this, "사진의 글자를 메모에 넣었어요.", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    // ---------- calendar ----------

    private void pickCalendarDate() {
        save();
        CalendarHelper.register(this, titleEt.getText().toString(), bodyEt.getText().toString());
    }

    // ---------- share / delete ----------

    private void shareText() {
        save();
        String t = titleEt.getText().toString().trim();
        String b = bodyEt.getText().toString().trim();
        String all = t.isEmpty() ? b : (b.isEmpty() ? t : t + "\n\n" + b);
        if (all.isEmpty()) {
            Toast.makeText(this, "공유할 텍스트가 없습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, all);
        if (!t.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, t);
        startActivity(Intent.createChooser(i, "메모 공유"));
    }

    private void confirmDeleteMemo() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("메모 삭제")
                .setMessage("이 메모와 녹음·사진을 모두 삭제할까요?")
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (RecorderService.running && RecorderService.memoId == memoId) {
                            RecorderService.discardNext = true;
                            RecorderService.stop(EditActivity.this);
                        }
                        stopPlayback();
                        db.deleteMemo(memoId);
                        deleted = true;
                        finish();
                    }
                }).show();
    }
}
