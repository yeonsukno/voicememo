package com.claude.voicememo;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.util.LruCache;
import android.widget.ImageView;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements RecorderService.Listener {
    private DB db;
    private EditText search;
    private TextView countTv, emptyTv, banner;
    private final List<DB.Memo> items = new ArrayList<DB.Memo>();
    private MemoAdapter adapter;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateBanner();
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        db = DB.get(this);
        UI.styleWindow(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UI.BG);

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.setPadding(UI.dp(this, 20), UI.dp(this, 20), UI.dp(this, 14), UI.dp(this, 8));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.addView(UI.text(this, "모두메모", 28, UI.TEXT, true));
        countTv = UI.text(this, "", 13, UI.SUB, false);
        header.addView(countTv);
        headRow.addView(header, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView callBtn = UI.text(this, "📞 통화 녹음", 14, UI.PRIMARY, true);
        callBtn.setBackground(UI.ripple(this, UI.PRIMARY_LIGHT, 12));
        callBtn.setPadding(UI.dp(this, 12), UI.dp(this, 9), UI.dp(this, 12), UI.dp(this, 9));
        headRow.addView(callBtn);
        root.addView(headRow);
        callBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickCallRecording(); }
        });

        search = new EditText(this);
        search.setHint("🔍  메모 검색");
        search.setHintTextColor(UI.HINT);
        search.setTextColor(UI.TEXT);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setBackground(UI.shape(this, 0xFFE9EBF1, 12));
        search.setPadding(UI.dp(this, 14), UI.dp(this, 10), UI.dp(this, 14), UI.dp(this, 10));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(UI.dp(this, 16), UI.dp(this, 4), UI.dp(this, 16), UI.dp(this, 8));
        root.addView(search, slp);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) {}
            public void afterTextChanged(Editable e) { reload(); }
        });

        banner = UI.text(this, "", 14, 0xFFFFFFFF, true);
        banner.setBackground(UI.ripple(this, UI.RED, 12));
        banner.setPadding(UI.dp(this, 16), UI.dp(this, 12), UI.dp(this, 16), UI.dp(this, 12));
        banner.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.setMargins(UI.dp(this, 16), 0, UI.dp(this, 16), UI.dp(this, 8));
        root.addView(banner, blp);
        banner.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (RecorderService.running) openMemo(RecorderService.memoId, false);
            }
        });

        FrameLayout frame = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setClipToPadding(false);
        list.setPadding(UI.dp(this, 12), 0, UI.dp(this, 12), UI.dp(this, 12));
        adapter = new MemoAdapter();
        list.setAdapter(adapter);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        emptyTv = UI.text(this, "아직 메모가 없어요.\n\n✎ 새 메모로 글을 쓰거나\n📷 사진 메모로 사진·글자를 넣거나\n🎙 바로 녹음으로 음성을 남겨보세요.", 15, UI.SUB, false);
        emptyTv.setGravity(Gravity.CENTER);
        frame.addView(emptyTv, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(emptyTv);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));

        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                openMemo(items.get(pos).id, false);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                final DB.Memo m = items.get(pos);
                new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setItems(new String[]{"📅 달력에 등록", "🗑 삭제"}, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                if (w == 0) CalendarHelper.register(MainActivity.this, m.title, m.body);
                                else confirmDelete(m);
                            }
                        }).show();
                return true;
            }
        });

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xFFFFFFFF);
        bar.setPadding(UI.dp(this, 12), UI.dp(this, 10), UI.dp(this, 12), UI.dp(this, 10));
        bar.setPadding(UI.dp(this, 10), UI.dp(this, 10), UI.dp(this, 10), UI.dp(this, 10));
        TextView newBtn = UI.button(this, "✎ 새 메모", UI.PRIMARY, 0xFFFFFFFF);
        TextView photoBtn = UI.button(this, "📷 사진 메모", UI.PRIMARY_LIGHT, UI.PRIMARY);
        TextView recBtn = UI.button(this, "🎙 바로 녹음", UI.RED, 0xFFFFFFFF);
        TextView[] bs = {newBtn, photoBtn, recBtn};
        for (int i = 0; i < bs.length; i++) {
            bs[i].setTextSize(15);
            bs[i].setSingleLine(true);
            bs[i].setPadding(UI.dp(this, 4), UI.dp(this, 14), UI.dp(this, 4), UI.dp(this, 14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(i == 0 ? 0 : UI.dp(this, 4), 0, i == bs.length - 1 ? 0 : UI.dp(this, 4), 0);
            bar.addView(bs[i], lp);
        }
        root.addView(bar);
        newBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openMemo(-1, false); }
        });
        photoBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, EditActivity.class);
                i.putExtra("memo", -1L);
                i.putExtra("autoPhoto", true);
                startActivity(i);
            }
        });
        recBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (RecorderService.running) openMemo(RecorderService.memoId, false);
                else openMemo(-1, true);
            }
        });

        setContentView(root);
    }

    private static final int REQ_PICK_AUDIO = 10;

    private void pickCallRecording() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            // 삼성 통화 녹음 기본 위치(Recordings/Call)에서 열리도록 힌트
            i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    android.net.Uri.parse("content://com.android.externalstorage.documents/document/primary%3ARecordings%2FCall"));
        }
        try {
            startActivityForResult(i, REQ_PICK_AUDIO);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, "파일 선택기를 열 수 없습니다.", android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK_AUDIO || res != RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        final android.widget.Toast t = android.widget.Toast.makeText(this, "통화 녹음을 가져오는 중…", android.widget.Toast.LENGTH_SHORT);
        t.show();
        new Thread(new Runnable() {
            public void run() {
                final long memo = importAudio(uri);
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (memo < 0) {
                            android.widget.Toast.makeText(MainActivity.this, "파일을 가져올 수 없습니다.", android.widget.Toast.LENGTH_LONG).show();
                            return;
                        }
                        Intent i = new Intent(MainActivity.this, EditActivity.class);
                        i.putExtra("memo", memo);
                        i.putExtra("autoTranscribe", true);
                        startActivity(i);
                    }
                });
            }
        }).start();
    }

    /** 고른 오디오를 앱 저장소로 복사하고 새 메모에 첨부한다. 실패 시 -1. */
    private long importAudio(android.net.Uri uri) {
        String name = "통화 녹음";
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        String ext = ".m4a";
        int dot = name.lastIndexOf('.');
        if (dot > 0 && name.length() - dot <= 5) {
            ext = name.substring(dot).toLowerCase(java.util.Locale.US);
            name = name.substring(0, dot);
        }
        java.io.File dir = new java.io.File(getFilesDir(), "recordings");
        dir.mkdirs();
        java.io.File out = new java.io.File(dir, "call_" + System.currentTimeMillis() + ext);
        try {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            java.io.OutputStream os = new java.io.FileOutputStream(out);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.close();
            in.close();
        } catch (Exception e) {
            out.delete();
            return -1;
        }
        long dur = 0;
        android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
        try {
            mr.setDataSource(out.getAbsolutePath());
            String d = mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) dur = Long.parseLong(d);
        } catch (Exception ignored) {
        } finally {
            try { mr.release(); } catch (Exception ignored) {}
        }
        long memo = db.createMemo();
        db.updateMemo(memo, "📞 " + name, "");
        db.addRec(memo, out.getAbsolutePath(), dur);
        return memo;
    }

    private void openMemo(long id, boolean autoRecord) {
        Intent i = new Intent(this, EditActivity.class);
        i.putExtra("memo", id);
        i.putExtra("autoRecord", autoRecord);
        startActivity(i);
    }

    private void confirmDelete(final DB.Memo m) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("메모 삭제")
                .setMessage("이 메모와 녹음 파일을 삭제할까요?")
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (RecorderService.running && RecorderService.memoId == m.id) {
                            RecorderService.discardNext = true;
                            RecorderService.stop(MainActivity.this);
                        }
                        db.deleteMemo(m.id);
                        reload();
                    }
                }).show();
    }

    private void reload() {
        items.clear();
        items.addAll(db.list(search.getText().toString().trim()));
        adapter.notifyDataSetChanged();
        String ver = "";
        try { ver = "  ·  v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        countTv.setText("메모 " + items.size() + "개" + ver);
    }

    private void updateBanner() {
        if (RecorderService.running) {
            banner.setVisibility(View.VISIBLE);
            banner.setText("● 녹음 중  " + UI.dur(SystemClock.elapsedRealtime() - RecorderService.startElapsed) + "   ·  탭하여 이동");
        } else {
            banner.setVisibility(View.GONE);
        }
    }

    @Override
    public void onRecordingChanged() {
        reload();
        updateBanner();
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecorderService.listener = this;
        reload();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (RecorderService.listener == this) RecorderService.listener = null;
        h.removeCallbacks(tick);
    }

    private final class MemoAdapter extends BaseAdapter {
        public int getCount() { return items.size(); }
        public Object getItem(int p) { return items.get(p); }
        public long getItemId(int p) { return items.get(p).id; }

        public View getView(int pos, View cv, ViewGroup parent) {
            Holder hd;
            if (cv == null) {
                FrameLayout wrap = new FrameLayout(MainActivity.this);
                wrap.setPadding(UI.dp(MainActivity.this, 4), UI.dp(MainActivity.this, 5), UI.dp(MainActivity.this, 4), UI.dp(MainActivity.this, 5));
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(UI.shape(MainActivity.this, UI.CARD, 16));
                card.setElevation(UI.dp(MainActivity.this, 1));
                int p = UI.dp(MainActivity.this, 16);
                card.setPadding(p, UI.dp(MainActivity.this, 14), p, UI.dp(MainActivity.this, 14));
                hd = new Holder();
                hd.title = UI.text(MainActivity.this, "", 17, UI.TEXT, true);
                hd.title.setSingleLine(true);
                hd.title.setEllipsize(TextUtils.TruncateAt.END);
                hd.body = UI.text(MainActivity.this, "", 14, UI.SUB, false);
                hd.body.setMaxLines(2);
                hd.body.setEllipsize(TextUtils.TruncateAt.END);
                hd.body.setPadding(0, UI.dp(MainActivity.this, 4), 0, 0);
                LinearLayout meta = new LinearLayout(MainActivity.this);
                meta.setOrientation(LinearLayout.HORIZONTAL);
                meta.setPadding(0, UI.dp(MainActivity.this, 8), 0, 0);
                hd.date = UI.text(MainActivity.this, "", 12, UI.HINT, false);
                hd.rec = UI.text(MainActivity.this, "", 12, UI.PRIMARY, true);
                hd.rec.setBackground(UI.shape(MainActivity.this, UI.PRIMARY_LIGHT, 8));
                hd.rec.setPadding(UI.dp(MainActivity.this, 8), UI.dp(MainActivity.this, 2), UI.dp(MainActivity.this, 8), UI.dp(MainActivity.this, 2));
                meta.setGravity(Gravity.CENTER_VERTICAL);
                meta.addView(hd.date, new LinearLayout.LayoutParams(0, -2, 1f));
                meta.addView(hd.rec);
                hd.cal = UI.text(MainActivity.this, "📅 달력", 12, UI.PRIMARY, true);
                hd.cal.setBackground(UI.ripple(MainActivity.this, UI.PRIMARY_LIGHT, 8));
                hd.cal.setPadding(UI.dp(MainActivity.this, 10), UI.dp(MainActivity.this, 5), UI.dp(MainActivity.this, 10), UI.dp(MainActivity.this, 5));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.setMargins(UI.dp(MainActivity.this, 8), 0, 0, 0);
                meta.addView(hd.cal, clp);
                col.addView(hd.title);
                col.addView(hd.body);
                col.addView(meta);
                card.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                hd.thumb = new ImageView(MainActivity.this);
                hd.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                hd.thumb.setBackground(UI.shape(MainActivity.this, 0xFFE5E7EB, 12));
                hd.thumb.setClipToOutline(true);
                int ts = UI.dp(MainActivity.this, 72);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ts, ts);
                tlp.setMargins(UI.dp(MainActivity.this, 12), 0, 0, 0);
                card.addView(hd.thumb, tlp);
                wrap.addView(card, new FrameLayout.LayoutParams(-1, -2));
                wrap.setTag(hd);
                cv = wrap;
            } else {
                hd = (Holder) cv.getTag();
            }
            final DB.Memo m = items.get(pos);
            hd.cal.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { CalendarHelper.register(MainActivity.this, m.title, m.body); }
            });
            String title = m.title.trim();
            String body = m.body.trim();
            if (title.isEmpty()) {
                if (!body.isEmpty()) {
                    int nl = body.indexOf('\n');
                    title = nl > 0 ? body.substring(0, nl) : body;
                } else if (m.recCount > 0) {
                    title = "음성 메모";
                } else if (m.photoCount > 0) {
                    title = "사진 메모";
                } else {
                    title = "제목 없음";
                }
            }
            hd.title.setText(title);
            hd.body.setText(body);
            hd.body.setVisibility(body.isEmpty() ? View.GONE : View.VISIBLE);
            hd.date.setText(UI.date(m.updated));
            Bitmap tb = m.firstPhoto == null ? null : thumb(m.firstPhoto);
            if (tb != null) {
                hd.thumb.setImageBitmap(tb);
                hd.thumb.setVisibility(View.VISIBLE);
            } else {
                hd.thumb.setImageDrawable(null);
                hd.thumb.setVisibility(View.GONE);
            }
            if (m.recCount > 0 || m.photoCount > 0) {
                hd.rec.setVisibility(View.VISIBLE);
                String badge = m.recCount > 0 ? "🎙 " + m.recCount : "";
                if (m.photoCount > 0) badge += (badge.isEmpty() ? "" : "  ") + "📷 " + m.photoCount;
                hd.rec.setText(badge);
            } else {
                hd.rec.setVisibility(View.GONE);
            }
            return cv;
        }
    }

    private static final class Holder {
        TextView title, body, date, rec, cal;
        ImageView thumb;
    }

    private final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private Bitmap thumb(String path) {
        Bitmap b = thumbs.get(path);
        if (b == null) {
            b = PhotoHelper.load(path, UI.dp(this, 72) * 2);
            if (b != null) thumbs.put(path, b);
        }
        return b;
    }
}
