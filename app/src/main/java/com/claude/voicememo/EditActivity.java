package com.claude.voicememo;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class EditActivity extends Activity implements RecorderService.Listener {
    private static final int REQ_SPEECH = 1;
    private static final int REQ_PERM = 2;

    private DB db;
    private long memoId;
    private EditText titleEt, bodyEt;
    private TextView dateTv, recHeader, recBtn, sttBtn;
    private LinearLayout recList;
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
        if (auto) {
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

        bodyEt = new EditText(this);
        bodyEt.setHint("내용을 입력하거나 아래 🎤 받아쓰기를 눌러 말해보세요.");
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
        sttBtn = UI.button(this, "🎤  받아쓰기", UI.PRIMARY_LIGHT, UI.PRIMARY);
        recBtn = UI.button(this, "●  녹음", UI.RED, 0xFFFFFFFF);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1f);
        l1.setMargins(0, 0, UI.dp(this, 6), 0);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1f);
        l2.setMargins(UI.dp(this, 6), 0, 0, 0);
        bar.addView(sttBtn, l1);
        bar.addView(recBtn, l2);
        root.addView(bar);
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
                && db.recs(memoId).isEmpty()) {
            db.deleteMemo(memoId);
            deleted = true;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("memo", memoId);
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecorderService.listener = this;
        refreshRecs();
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
            if (RecorderService.memoId == memoId) recBtn.setText("■  정지  " + UI.dur(el));
            else recBtn.setText("■  다른 메모 녹음 정지");
            recBtn.setBackground(UI.ripple(this, UI.RED_DARK, 14));
        } else {
            recBtn.setText("●  녹음");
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

        TextView del = UI.flatButton(this, "삭제", UI.SUB);
        del.setTextSize(13);
        row.addView(del);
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

    // ---------- calendar ----------

    private void pickCalendarDate() {
        save();
        final java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.HOUR_OF_DAY, 1);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        android.app.DatePickerDialog dp = new android.app.DatePickerDialog(this,
                android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                new android.app.DatePickerDialog.OnDateSetListener() {
                    public void onDateSet(android.widget.DatePicker v, int y, int m, int d) {
                        c.set(y, m, d);
                        pickCalendarTime(c);
                    }
                }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH));
        dp.setTitle("일정 날짜 선택");
        dp.show();
    }

    private void pickCalendarTime(final java.util.Calendar c) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("시간 설정")
                .setItems(new String[]{"시간 지정", "종일 일정"}, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 1) {
                            addToCalendar(c, true);
                            return;
                        }
                        android.app.TimePickerDialog tp = new android.app.TimePickerDialog(EditActivity.this,
                                android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                                new android.app.TimePickerDialog.OnTimeSetListener() {
                                    public void onTimeSet(android.widget.TimePicker v, int hh, int mm) {
                                        c.set(java.util.Calendar.HOUR_OF_DAY, hh);
                                        c.set(java.util.Calendar.MINUTE, mm);
                                        addToCalendar(c, false);
                                    }
                                }, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), false);
                        tp.show();
                    }
                }).show();
    }

    private void addToCalendar(java.util.Calendar c, boolean allDay) {
        String t = titleEt.getText().toString().trim();
        String b = bodyEt.getText().toString().trim();
        if (t.isEmpty()) {
            int nl = b.indexOf('\n');
            t = b.isEmpty() ? "메모 일정" : (nl > 0 ? b.substring(0, nl) : b);
            if (t.length() > 50) t = t.substring(0, 50);
        }
        long begin = c.getTimeInMillis();
        Intent i = new Intent(Intent.ACTION_INSERT);
        i.setData(android.provider.CalendarContract.Events.CONTENT_URI);
        i.putExtra(android.provider.CalendarContract.Events.TITLE, t);
        i.putExtra(android.provider.CalendarContract.Events.DESCRIPTION, b);
        i.putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, allDay);
        i.putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin);
        i.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME,
                allDay ? begin + 24L * 3600 * 1000 : begin + 3600L * 1000);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "캘린더 앱을 찾을 수 없습니다.", Toast.LENGTH_LONG).show();
        }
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
                .setMessage("이 메모와 녹음 파일을 모두 삭제할까요?")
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
