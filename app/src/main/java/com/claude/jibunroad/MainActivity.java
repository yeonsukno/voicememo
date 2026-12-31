package com.claude.jibunroad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_CAMERA = 1, REQ_GALLERY = 2, REQ_VOICE = 3;
    private static final int BLUE = 0xFF14509B, INK = 0xFF17212B, SUB = 0xFF586775, LINE = 0xFFD3DCE5, WARN = 0xFF9A4A00;
    private static final String KEY_URL = "https://business.juso.go.kr/jst/jstAddressApiList";

    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private TextRecognizer recognizer;
    private Uri photoUri;
    private int job;                       // 새 사진을 열면 이전 작업 결과는 버린다
    private String rawText = "";
    private ImageView preview;
    private TextView status, copyAll, showText;
    private LinearLayout cards;
    private View keyNotice;
    private EditText input;
    private Suggest suggest;
    private final List<Card> cardList = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) photoUri = b.getParcelable("photo");
        recognizer = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
        buildUi();
        if (b == null) handleShare(getIntent());
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putParcelable("photo", photoUri);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleShare(i);
    }
    @Override protected void onDestroy() {
        io.shutdownNow();
        recognizer.close();
        super.onDestroy();
    }
    private void handleShare(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return;
        Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u != null) process(u);
    }

    // ---------- 화면 ----------
    private void buildUi() {
        LinearLayout root = column();
        LinearLayout bar = row();
        bar.setBackgroundColor(BLUE);
        bar.setPadding(dp(20), dp(10), dp(8), dp(10));
        TextView title = text("지번→도로명", 20, Color.WHITE, true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView set = text("승인키", 15, Color.WHITE, false);
        set.setGravity(Gravity.CENTER);
        set.setPadding(dp(14), 0, dp(14), 0);
        set.setMinHeight(dp(48));
        set.setOnClickListener(v -> askKey());
        bar.addView(set);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = column();
        body.setPadding(dp(16), dp(16), dp(16), dp(32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout notice = column();
        notice.setBackground(box(Color.WHITE, LINE, 12));
        notice.setPadding(dp(16), dp(14), dp(16), dp(14));
        notice.addView(text("처음 한 번, 무료 승인키가 필요해요", 17, INK, true));
        TextView nt = text("행정안전부 주소 검색에 쓰는 키예요. 발급받아 붙여넣으면 바로 쓸 수 있어요.", 15, SUB, false);
        nt.setPadding(0, dp(4), 0, dp(12));
        notice.addView(nt);
        TextView nb = button("승인키 넣기", true);
        nb.setOnClickListener(v -> askKey());
        notice.addView(nb);
        keyNotice = notice;
        body.addView(notice, margin(0, 0, 0, 16));

        LinearLayout btns = row();
        TextView cam = button("사진 찍기", true);
        cam.setOnClickListener(v -> openCamera());
        TextView gal = button("앨범에서 선택", false);
        gal.setOnClickListener(v -> openGallery());
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
        l.rightMargin = dp(10);
        btns.addView(cam, l);
        btns.addView(gal, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(btns);

        LinearLayout typed = row();
        input = field("지번·도로명 입력");
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((v, a, e) -> { typedSearch(); return true; });
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(0, -2, 1);
        il.rightMargin = dp(10);
        typed.addView(input, il);
        TextView go = button("변환", false);
        go.setOnClickListener(v -> typedSearch());
        typed.addView(go);
        TextView mic = button("음성", false);
        mic.setOnClickListener(v -> Ui.listen(this, REQ_VOICE));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.leftMargin = dp(8);
        typed.addView(mic, ml);
        body.addView(typed, margin(0, 10, 0, 0));
        LinearLayout options = column();
        body.addView(options);
        suggest = new Suggest(this, input, options, a -> {
            suggest.setText(a.road);
            startTyped("고른 주소예요.");
            JusoApi.Result r = new JusoApi.Result();
            r.list.add(a);
            r.exact = true;
            r.total = 1;
            show(newCard(a.jibun.isEmpty() ? a.road : a.jibun), r);
        });

        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setAdjustViewBounds(true);
        preview.setMaxHeight(dp(220));
        preview.setContentDescription("선택한 사진");
        preview.setVisibility(View.GONE);
        body.addView(preview, margin(0, 16, 0, 0));

        status = text("지번주소가 보이게 찍어 주세요. 한 장에 여러 개가 있어도 됩니다.", 15, SUB, false);
        body.addView(status, margin(0, 16, 0, 0));

        cards = column();
        body.addView(cards);
        copyAll = button("도로명주소 모두 복사", false);
        copyAll.setOnClickListener(v -> copyAll());
        copyAll.setVisibility(View.GONE);
        body.addView(copyAll, margin(0, 14, 0, 0));
        showText = button("인식된 글자 보기", false);
        showText.setOnClickListener(v -> showRaw());
        showText.setVisibility(View.GONE);
        body.addView(showText, margin(0, 10, 0, 0));
        setContentView(root);
        refreshKeyNotice();
    }

    // ---------- 사진 ----------
    private void openCamera() {
        try {
            File dir = new File(getCacheDir(), "photos");
            dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete();
            File f = new File(dir, "p" + System.currentTimeMillis() + ".jpg");
            photoUri = FileProvider.getUriForFile(this, "com.claude.jibunroad.files", f);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
            i.setClipData(ClipData.newRawUri("", photoUri));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) { toast("카메라 앱을 찾을 수 없어요"); }
    }
    private void openGallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(i, REQ_GALLERY); }
        catch (ActivityNotFoundException e) { toast("사진 앱을 찾을 수 없어요"); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK) return;
        if (req == REQ_VOICE && data != null) {
            List<String> said = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (said == null || said.isEmpty()) return;
            LabelReader.Found f = Ui.heard(this, said);
            suggest.setText(f != null ? f.address : Speech.normalize(said.get(0)));
            typedSearch();
        } else if (req == REQ_CAMERA && photoUri != null) process(photoUri);
        else if (req == REQ_GALLERY && data != null && data.getData() != null) process(data.getData());
    }

    private void process(Uri uri) {
        int my = ++job;
        clearCards();
        preview.setVisibility(View.GONE);
        showText.setVisibility(View.GONE);
        status.setText("글자를 읽는 중…");
        io.execute(() -> {
            try {
                Bitmap bmp = Photos.load(this, uri, 3200);
                runOnUiThread(() -> { if (my == job && !isDestroyed()) recognize(bmp, my); });
            } catch (Exception | OutOfMemoryError e) {
                ui(my, () -> status.setText("사진을 열지 못했어요. 다른 사진으로 해 보세요."));
            }
        });
    }
    private void recognize(Bitmap bmp, int my) {
        preview.setImageBitmap(bmp);
        preview.setVisibility(View.VISIBLE);
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener(t -> { if (my == job && !isDestroyed()) onText(t); })
            .addOnFailureListener(e -> { if (my == job && !isDestroyed()) status.setText("글자를 읽지 못했어요. 다시 찍어 보세요."); });
    }
    private void onText(Text t) {
        rawText = t.getText();
        showText.setVisibility(rawText.isEmpty() ? View.GONE : View.VISIBLE);
        List<JibunExtractor.Jibun> found = JibunExtractor.extract(rawText);
        if (found.isEmpty()) found = JibunExtractor.extract(byRows(t));
        if (found.isEmpty()) {
            status.setText(rawText.isEmpty()
                ? "사진에서 글자를 찾지 못했어요. 주소에 가까이 대고 또렷하게 찍어 주세요."
                : "지번주소를 찾지 못했어요. ‘인식된 글자 보기’에서 확인하고 직접 입력해 주세요.");
            return;
        }
        status.setText("지번주소 " + found.size() + "개를 찾았어요. 사진과 같은지 확인하세요.");
        for (JibunExtractor.Jibun j : found) addCard(j.text());
    }
    /** 표처럼 칸이 나뉜 문서를 위해 같은 높이의 글자를 한 줄로 잇는다 */
    private static String byRows(Text t) {
        List<Text.Line> lines = new ArrayList<>();
        for (Text.TextBlock b : t.getTextBlocks())
            for (Text.Line l : b.getLines()) if (l.getBoundingBox() != null) lines.add(l);
        Collections.sort(lines, (a, b) -> Integer.compare(a.getBoundingBox().centerY(), b.getBoundingBox().centerY()));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); ) {
            List<Text.Line> r = new ArrayList<>();
            Text.Line first = lines.get(i);
            int limit = first.getBoundingBox().centerY() + first.getBoundingBox().height() / 2;
            while (i < lines.size() && lines.get(i).getBoundingBox().centerY() <= limit) r.add(lines.get(i++));
            Collections.sort(r, (a, b) -> Integer.compare(a.getBoundingBox().left, b.getBoundingBox().left));
            for (Text.Line l : r) out.append(l.getText()).append(' ');
            out.append('\n');
        }
        return out.toString();
    }

    // ---------- 변환 결과 ----------
    private final class Card {
        String query, road;
        int seq;
        LinearLayout box, result;
        TextView from;
    }
    private void typedSearch() {
        String q = input.getText().toString().trim();
        if (q.isEmpty()) return;
        suggest.clear();
        startTyped("입력한 주소의 변환 결과예요.");
        addCard(q);
    }
    private void startTyped(String message) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(), 0);
        job++;
        clearCards();
        preview.setVisibility(View.GONE);
        showText.setVisibility(View.GONE);
        status.setText(message);
    }
    private void clearCards() {
        cards.removeAllViews();
        cardList.clear();
        copyAll.setVisibility(View.GONE);
    }
    private void addCard(String q) { search(newCard(q)); }
    private Card newCard(String q) {
        Card c = new Card();
        c.query = q;
        c.box = column();
        c.box.setBackground(box(Color.WHITE, LINE, 12));
        c.box.setPadding(dp(16), dp(6), dp(16), dp(14));
        LinearLayout top = row();
        c.from = text(q, 15, SUB, false);
        top.addView(c.from, new LinearLayout.LayoutParams(0, -2, 1));
        TextView edit = text("수정", 15, BLUE, true);
        edit.setGravity(Gravity.CENTER);
        edit.setMinHeight(dp(48));
        edit.setPadding(dp(14), 0, dp(4), 0);
        edit.setOnClickListener(v -> editCard(c));
        top.addView(edit);
        c.box.addView(top);
        c.result = column();
        c.box.addView(c.result);
        cards.addView(c.box, margin(0, 12, 0, 0));
        cardList.add(c);
        return c;
    }
    private void editCard(Card c) {
        EditText e = field("지번주소");
        e.setText(c.query);
        e.setSelection(e.length());
        new AlertDialog.Builder(this).setTitle("지번주소 수정").setView(pad(e))
            .setPositiveButton("다시 변환", (d, w) -> {
                String q = e.getText().toString().trim();
                if (q.isEmpty()) return;
                c.query = q;
                c.from.setText(q);
                search(c);
            }).setNegativeButton("취소", null).show();
    }
    private void search(Card c) {
        int my = job, seq = ++c.seq;
        c.road = null;
        updateCopyAll();
        String key = key(), q = c.query;
        if (key.isEmpty()) { message(c, "승인키를 넣으면 변환됩니다.", "승인키 넣기", v -> askKey()); return; }
        message(c, "도로명주소를 찾는 중…", null, null);
        io.execute(() -> {
            try {
                JusoApi.Result r = JusoApi.lookup(key, q);
                ui(my, () -> { if (seq == c.seq) show(c, r); });
            } catch (JusoApi.ApiException e) {
                ui(my, () -> {
                    if (seq != c.seq) return;
                    if (e.badKey) message(c, e.getMessage(), "승인키 다시 넣기", v -> askKey());
                    else message(c, e.getMessage(), "다시 시도", v -> search(c));
                });
            } catch (Exception e) {
                ui(my, () -> { if (seq == c.seq) message(c, "주소 서버에 연결하지 못했어요. 인터넷 연결을 확인하세요.", "다시 시도", v -> search(c)); });
            }
        });
    }
    private void message(Card c, String msg, String action, View.OnClickListener l) {
        c.result.removeAllViews();
        c.result.addView(text(msg, 16, INK, false));
        if (action != null) {
            TextView b = button(action, false);
            b.setOnClickListener(l);
            c.result.addView(b, margin(0, 10, 0, 0));
        }
    }
    private void show(Card c, JusoApi.Result r) {
        if (r.list.isEmpty()) {
            message(c, "도로명주소가 없어요. 건물이 없는 땅이거나 글자가 잘못 읽혔을 수 있으니 지번을 확인하세요.", "지번 수정", v -> editCard(c));
            return;
        }
        c.result.removeAllViews();
        if (!r.exact) c.result.addView(text("똑같은 주소는 없고, 비슷한 후보예요. 맞는 것을 고르세요.", 15, WARN, true));
        else if (r.list.size() > 1) c.result.addView(text("이 주소에 해당하는 곳이 " + r.list.size() + "개예요. 맞는 것을 고르세요.", 15, WARN, true));
        int n = Math.min(r.list.size(), 10);
        for (int i = 0; i < n; i++) addAddr(c, r.list.get(i), i > 0);
        if (Math.max(r.total, r.list.size()) > n)
            c.result.addView(text("결과가 더 있어요. ‘수정’에서 시·군·구까지 넣으면 좁혀집니다.", 15, SUB, false), margin(0, 12, 0, 0));
        // 확실한 것만 ‘모두 복사’에 넣는다
        if (r.exact && r.list.size() == 1) c.road = r.list.get(0).road;
        updateCopyAll();
    }
    private void addAddr(Card c, JusoApi.Addr a, boolean line) {
        if (line) {
            View v = new View(this);
            v.setBackgroundColor(LINE);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(1));
            p.topMargin = dp(14);
            c.result.addView(v, p);
        }
        TextView road = text(a.road, 19, INK, true);
        road.setTextIsSelectable(true);
        c.result.addView(road, margin(0, line ? 14 : 4, 0, 0));
        c.result.addView(text((a.zip.isEmpty() ? "" : "우편번호 " + a.zip) + (a.jibun.isEmpty() ? "" : (a.zip.isEmpty() ? "" : "\n") + "지번 " + a.jibun), 15, SUB, false), margin(0, 4, 0, 10));
        LinearLayout act = row();
        TextView copy = button("복사", true), map = button("지도", false), share = button("공유", false);
        copy.setOnClickListener(v -> copy(a.road));
        map.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.road))), "지도 앱을 찾을 수 없어요"));
        share.setOnClickListener(v -> open(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, a.road + (a.zip.isEmpty() ? "" : " (우)" + a.zip)), "주소 공유"), "공유할 수 없어요"));
        TextView[] bs = {copy, map, share};
        for (int i = 0; i < 3; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (i < 2) p.rightMargin = dp(8);
            act.addView(bs[i], p);
        }
        c.result.addView(act);
    }
    private void updateCopyAll() {
        int n = 0;
        for (Card c : cardList) if (c.road != null) n++;
        copyAll.setText("한 곳으로 확인된 주소 " + n + "개 모두 복사");
        copyAll.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
    }
    private void copyAll() {
        StringBuilder b = new StringBuilder();
        for (Card c : cardList) if (c.road != null) b.append(b.length() > 0 ? "\n" : "").append(c.road);
        copy(b.toString());
    }
    private void showRaw() {
        TextView t = text(rawText, 16, INK, false);
        t.setTextIsSelectable(true);
        ScrollView s = new ScrollView(this);
        s.addView(pad(t));
        new AlertDialog.Builder(this).setTitle("인식된 글자").setView(s).setPositiveButton("닫기", null).show();
    }

    // ---------- 승인키 ----------
    private String key() { return getSharedPreferences("app", MODE_PRIVATE).getString("key", ""); }
    private void refreshKeyNotice() { keyNotice.setVisibility(key().isEmpty() ? View.VISIBLE : View.GONE); }
    private void askKey() {
        LinearLayout v = column();
        v.addView(text("발급 사이트에서 ‘검색API’의 개발용 승인키를 신청해 받은 키를 붙여넣으세요. 키는 이 폰에만 저장됩니다.", 15, SUB, false));
        EditText e = field("승인키 붙여넣기");
        e.setText(key());
        v.addView(e, margin(0, 12, 0, 0));
        new AlertDialog.Builder(this).setTitle("도로명주소 승인키").setView(pad(v))
            .setPositiveButton("저장", (d, w) -> {
                getSharedPreferences("app", MODE_PRIVATE).edit().putString("key", e.getText().toString().replaceAll("\\s", "")).apply();
                refreshKeyNotice();
                for (Card c : new ArrayList<>(cardList)) if (c.road == null) search(c);
            })
            .setNeutralButton("발급 사이트 열기", (d, w) -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URL)), "브라우저를 찾을 수 없어요"))
            .setNegativeButton("취소", null).show();
    }

    // ---------- 도우미 ----------
    private void ui(int my, Runnable r) { runOnUiThread(() -> { if (my == job && !isDestroyed()) r.run(); }); }
    private void open(Intent i, String fail) {
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast(fail); }
    }
    private void copy(String s) {
        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("주소", s));
        toast("복사했어요");
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout.LayoutParams margin(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }
    private View pad(View v) {
        LinearLayout l = column();
        l.setPadding(dp(24), dp(12), dp(24), dp(4));
        l.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }
    private GradientDrawable box(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), stroke);
        return g;
    }
    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private TextView button(String s, boolean primary) {
        TextView t = text(s, 16, primary ? Color.WHITE : BLUE, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(50));
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080),
            box(primary ? BLUE : Color.WHITE, primary ? BLUE : LINE, 10), null));
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }
    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setMinHeight(dp(50));
        e.setPadding(dp(12), 0, dp(12), 0);
        e.setBackground(box(Color.WHITE, LINE, 10));
        return e;
    }
}
