package kr.jungdo.video;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 1/1 여러 명 찍은 영상 나누기 (자르기 화면을 이어받아 만들었어요)
 * HEAD 맨 앞 아이가 끝나는 곳에서 분할 → 이름 → "또 나오나요?" → FIND 찾아서 앞·뒤 자르기(없을 때까지)
 * → EDIT 그 아이 것만 모아 편집 → 완료(저장) → 그 아이가 빠진 나머지가 다시 처음부터 → 남은 게 없으면 끝
 */
public class KidSplitActivity extends ClipEditActivity {
    static final String EX_SRC = "splitUri", EX_PID = "pid", EX_KIND = "kind", EX_NAMES = "names";
    private static final int HEAD = 0, FIND = 1, EDIT = 2, DONE = 3;

    private KidSplit.Project p;
    private final List<String> names = new ArrayList<>();
    private int stage = HEAD;
    private long mA = -1, mB = -1;      // FIND 에서 찍은 앞 · 뒤 (이어 보이는 시간)
    private LinearLayout chips, headBar, findBar;
    private HorizontalScrollView chipScroll;
    private TextView headBtn, findA, findB, findAdd, findNo, findCancel;
    private Dialog dlg;
    private boolean ready = false;
    private final Paint tint = new Paint(), edge = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ---------------------------------------------------------------- 시작
    @Override protected void onCreate(Bundle b) {
        Intent in = getIntent();
        String why = "";
        try {
            JSONArray a = new JSONArray(in.getStringExtra(EX_NAMES) == null ? "[]" : in.getStringExtra(EX_NAMES));
            for (int i = 0; i < a.length(); i++) { String n = a.optString(i, "").trim(); if (!n.isEmpty() && !names.contains(n)) names.add(n); }
            Collections.sort(names);
            // 화면이 새로 만들어져도(폰이 메모리를 비운 뒤 등) 하던 것을 이어요
            String pid = b != null ? b.getString(EX_PID) : in.getStringExtra(EX_PID);
            p = pid != null ? KidSplit.get(this, pid) : KidSplit.open(this, Uri.parse(in.getStringExtra(EX_SRC)), in.getStringExtra(EX_KIND));
            if (p == null) why = "하던 것을 못 찾았어요";
            else try (android.os.ParcelFileDescriptor f = getContentResolver().openFileDescriptor(Uri.parse(p.uri), "r")) { if (f == null) why = "원본 영상을 못 찾았어요"; }
        } catch (Exception e) { why = p == null ? "이 영상을 열 수 없어요: " + e.getMessage() : "원본 영상을 못 찾았어요. 지웠거나 옮겼는지 봐 주세요"; }
        if (why.isEmpty()) { in.putExtra(EX_ID, p.id); in.putExtra(EX_URI, p.uri); in.putExtra(EX_DUR, p.dur); }
        else in.removeExtra(EX_URI);   // 바탕 화면이 바로 닫히게
        in.putExtra(EX_CUTS, "[]"); in.putExtra(EX_S, 0L); in.putExtra(EX_E, 0L); in.putExtra(EX_ALL, false); in.putExtra(EX_NAV, ""); in.putExtra(EX_CROP, "");
        super.onCreate(b);
        if (!why.isEmpty()) { android.widget.Toast.makeText(this, why, android.widget.Toast.LENGTH_LONG).show(); if (!isFinishing()) finish(); return; }
        if (isFinishing() || tl == null) return;
        setResult(RESULT_OK);
        ready = true;
        KidSplit.onEdit = this::fillChips;
        KidSplit.next(this);
        tint.setColor(0x4DFEE500); edge.setColor(ACCENT); edge.setStrokeWidth(dp(3));
        if (p.draft != null) { stageFind(0); askMore(); }
        else if (p.remain.isEmpty()) stageDone();
        else stageHead(0);
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); if (p != null) o.putString(EX_PID, p.id); }

    @Override protected void onDestroy() {
        if (ready) KidSplit.onEdit = null;
        if (dlg != null) { try { dlg.dismiss(); } catch (Exception ignored) {} dlg = null; }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 화면
    @Override void buildUi(boolean applyAll, String nav) {
        super.buildUi(applyAll, nav);
        // 위: 나눈 아이들
        chips = new LinearLayout(this); chips.setGravity(Gravity.CENTER_VERTICAL); chips.setPadding((int) dp(12), 0, (int) dp(12), (int) dp(8));
        chipScroll = new HorizontalScrollView(this); chipScroll.setHorizontalScrollBarEnabled(false); chipScroll.addView(chips);
        rootBox.addView(chipScroll, 1);
        hintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f); hintText.setTextColor(0xFFD8D8D8);

        headBar = new LinearLayout(this); headBar.setPadding((int) dp(14), (int) dp(8), (int) dp(14), (int) dp(18)); headBar.setBackgroundColor(PANEL);
        headBtn = big("분할", ACCENT, 0xFF191919); headBtn.setOnClickListener(v -> splitHead());
        headBar.addView(headBtn, new LinearLayout.LayoutParams(0, (int) dp(60), 1));
        rootBox.addView(headBar);

        findBar = new LinearLayout(this); findBar.setOrientation(LinearLayout.VERTICAL); findBar.setPadding((int) dp(14), (int) dp(8), (int) dp(14), (int) dp(14)); findBar.setBackgroundColor(PANEL);
        findA = big("여기부터", 0xFF3A3A3A, Color.WHITE); findA.setOnClickListener(v -> markA());
        findB = big("여기까지", 0xFF3A3A3A, Color.WHITE); findB.setOnClickListener(v -> markB());
        findAdd = big("", ACCENT, 0xFF191919); findAdd.setOnClickListener(v -> addFound());
        findNo = big("더 없어요", 0xFF2C2C2C, Color.WHITE); findNo.setOnClickListener(v -> stageEdit());
        findCancel = big("표시 지우기", 0xFF2C2C2C, Color.WHITE); findCancel.setOnClickListener(v -> { mA = mB = -1; paintFind(); });
        findBar.addView(row(findA, 1, findB, 1), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(54)));
        LinearLayout r2 = row(findNo, 1, findAdd, 1.7f); r2.addView(findCancel, 0, lp(1, 8));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(54)); p2.topMargin = (int) dp(8);
        findBar.addView(r2, p2);
        rootBox.addView(findBar);
        squeeze(okBtn); squeeze(bSplit); squeeze(bDel);
    }

    private LinearLayout.LayoutParams lp(float w, float right) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w); l.rightMargin = (int) dp(right); return l; }
    private LinearLayout row(View a, float wa, View b, float wb) { LinearLayout r = new LinearLayout(this); r.addView(a, lp(wa, 8)); r.addView(b, lp(wb, 0)); return r; }

    private TextView big(String t, int bg, int fg) {
        TextView v = label(t, 17, fg, true); v.setGravity(Gravity.CENTER); v.setMaxLines(2); v.setEllipsize(TextUtils.TruncateAt.END); v.setPadding((int) dp(8), 0, (int) dp(8), 0);
        paint(v, bg, fg); squeeze(v); return v;
    }
    private void paint(TextView v, int bg, int fg) { GradientDrawable d = new GradientDrawable(); d.setColor(bg); d.setCornerRadius(dp(18)); v.setBackground(d); v.setTextColor(fg); }

    /** 누르면 말랑하게 들어갔다 나오고, 톡 소리 */
    @SuppressLint("ClickableViewAccessibility")
    private void squeeze(View v) {
        v.setSoundEffectsEnabled(true);
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN && x.isEnabled()) { x.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start(); x.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); x.playSoundEffect(SoundEffectConstants.CLICK); }
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) x.animate().scaleX(1).scaleY(1).setDuration(220).setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            return false;
        });
    }

    private static String len(long ms) { long s = Math.max(ms > 0 ? 1 : 0, Math.round(ms / 1000.0)); return s >= 60 ? (s / 60) + "분 " + (s % 60) + "초" : s + "초"; }

    private void fillChips() {
        if (!ready || p == null) return;
        chips.removeAllViews();
        for (KidSplit.Kid k : p.kids) {
            boolean drop = k.name.isEmpty(), err = "err".equals(k.st);
            TextView c = pill(drop ? "버린 장면 " + len(KidCut.total(k.pieces)) : k.name + "  " + (err ? "저장 실패" : "ok".equals(k.st) ? len(KidCut.total(k.segs)) : "저장 중"), err ? 0xFF7A2230 : drop ? 0xFF242424 : 0xFF333333, drop ? SUB : Color.WHITE);
            c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14); c.setSingleLine(true); squeeze(c);
            c.setOnClickListener(v -> kidSheet(k));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) dp(40)); l.rightMargin = (int) dp(7);
            chips.addView(c, l);
        }
        chipScroll.setVisibility(p.kids.isEmpty() ? View.GONE : View.VISIBLE);
        chipScroll.post(() -> chipScroll.fullScroll(View.FOCUS_RIGHT));
        if (stage == DONE) paintDone();
    }

    private void show(int st) {
        stage = st;
        headBar.setVisibility(st == HEAD ? View.VISIBLE : View.GONE);
        findBar.setVisibility(st == FIND ? View.VISIBLE : View.GONE);
        toolsBar.setVisibility(st == EDIT ? View.VISIBLE : View.GONE);
        okBtn.setVisibility(st == EDIT ? View.VISIBLE : View.INVISIBLE);
        int un = st == EDIT ? View.VISIBLE : View.INVISIBLE; bUndo.setVisibility(un); bRedo.setVisibility(un);
        undo.clear(); redo.clear(); sel = -1; mA = mB = -1;
        cropView.editing = false; cropBar.setVisibility(View.GONE);
        fillChips();
    }

    /** 조각들을 띠에 올리고, 화면 폭에 몇 초가 보일지 맞춰요 */
    private void put(List<long[]> s, long at, long spanMs) {
        segs = KidCut.copy(s);
        applyChange(at);
        tl.post(() -> { long span = Math.min(spanMs, Math.max(3000, editedDur() * 5 / 4)); tl.ppm = Math.min(dp(60) / 100f, tl.getWidth() / (float) span); tl.invalidate(); });
    }

    // ---------------------------------------------------------------- ① 맨 앞 아이
    private void stageHead(long at) {
        crop.set(0, 0, 1, 1); cropStart.set(crop);
        show(HEAD);
        titleView.setText("여러 명 나누기");
        hintText.setText(p.kids.isEmpty() ? "맨 앞 아이가 끝나는 곳에 빨간 선을 두고 분할을 누르세요" : "남은 영상이에요. 맨 앞 아이가 끝나는 곳에서 분할을 누르세요");
        put(p.remain, at, 24000);
    }

    @Override void onCursor() {
        if (!ready || tl == null) return;
        if (stage == HEAD) { boolean all = editedDur() - tl.cur < 300; headBtn.setText(all ? "끝까지 한 아이" : tl.cur < 300 ? "분할" : "분할 (앞에서 " + len(tl.cur) + ")"); }
    }

    private void splitHead() {
        if (player != null) player.pause();
        long t = tl.cur, tot = editedDur();
        if (tot - t < 300) t = tot;
        else if (t < 300) { toast("띠를 밀어서 맨 앞 아이가 끝나는 곳에 맞춰 주세요"); return; }
        final List<long[]> got = KidCut.slice(segs, 0, t); final long back = t;
        nameSheet(n -> {
            if (n == null) { KidSplit.drop(this, p, got); nextHead(); return; }
            KidSplit.Kid d = new KidSplit.Kid(); d.name = n; d.pieces = got; p.draftOld = -1;
            KidSplit.Kid old = p.find(n);
            if (old != null) {   // 앞에서 저장한 아이가 또 나온 것 → 이어 붙여요
                p.draftOld = p.kids.indexOf(old); d.pieces = KidCut.join(old.pieces, got); d.segs = KidCut.join(old.segs, got); d.crop = old.crop;
            }
            p.draft = d; KidSplit.save(this, p);
            headBack = back;
            stageFind(0); askMore();
        });
    }
    private long headBack = 0;

    private void nextHead() { if (p.remain.isEmpty()) stageDone(); else stageHead(0); }

    // ---------------------------------------------------------------- ② 또 나오는지 찾기
    private List<long[]> others() { return KidCut.minus(p.remain, p.draft.pieces); }

    private void stageFind(long at) {
        show(FIND);
        titleView.setText(p.draft.name + " 찾는 중");
        List<long[]> o = others();
        if (!o.isEmpty()) put(o, at, 40000);
        paintFind();
    }

    private void paintFind() {
        if (stage != FIND) return;
        boolean both = mA >= 0 && mB > mA;
        findA.setText(mA >= 0 ? "여기부터  " + fmt(mA) : "여기부터"); findB.setText(mB >= 0 ? "여기까지  " + fmt(mB) : "여기까지");
        paint(findA, mA >= 0 ? 0xFF5A5200 : 0xFF3A3A3A, Color.WHITE); paint(findB, mB >= 0 ? 0xFF5A5200 : 0xFF3A3A3A, Color.WHITE);
        findAdd.setText(both ? p.draft.name + "에 추가 (" + len(mB - mA) + ")" : p.draft.name + "에 추가");
        findAdd.setEnabled(both); paint(findAdd, both ? ACCENT : 0xFF242424, both ? 0xFF191919 : 0xFF6A6A6A);
        findNo.setVisibility(mA >= 0 ? View.GONE : View.VISIBLE); findCancel.setVisibility(mA >= 0 ? View.VISIBLE : View.GONE);
        hintText.setText(both ? "노랗게 칠한 곳이 맞으면 추가를 누르세요" : mA >= 0 ? "이제 " + p.draft.name + " 나오는 게 끝나는 곳에서 여기까지를 누르세요" : "영상을 옮기다가 " + p.draft.name + " 나오기 시작하면 여기부터를 누르세요");
        tl.invalidate();
    }

    private void markA() { if (player != null) player.pause(); mA = Math.min(tl.cur, editedDur() - 1); if (mB <= mA + 300) mB = -1; paintFind(); }
    private void markB() {
        if (player != null) player.pause();
        if (mA < 0) { toast("시작하는 곳에서 여기부터를 먼저 눌러 주세요"); return; }
        if (tl.cur < mA + 300) { toast("시작한 곳보다 뒤로 옮겨서 눌러 주세요"); return; }
        mB = editedDur() - tl.cur < 300 ? editedDur() : tl.cur; paintFind();
    }

    private void addFound() {
        if (mA < 0 || mB <= mA) return;
        if (player != null) player.pause();
        List<long[]> got = KidCut.slice(segs, mA, mB); long at = mA;
        KidSplit.Kid d = p.draft;
        if (!d.segs.isEmpty()) d.segs = KidCut.join(d.segs, got);
        d.pieces = KidCut.join(d.pieces, got);
        KidSplit.save(this, p);
        stageFind(at); askMore();
    }

    private void askMore() {
        List<long[]> o = others(); String n = p.draft.name; int c = p.draft.pieces.size();
        if (o.isEmpty()) { stageEdit(); return; }
        LinearLayout b = sheet(true, () -> { });   // 바깥을 누르면 그대로 찾기 화면
        head(b, n + ", 뒤에 또 나오나요?", "지금까지 " + (c > 1 ? c + "군데, " : "") + len(KidCut.total(p.draft.pieces)) + " 모았어요. 남은 영상을 한번 찾아보세요.");
        TextView y = big("찾아볼게요", 0xFF3A3A3A, Color.WHITE), no = big("없어요, 편집하기", ACCENT, 0xFF191919);
        y.setOnClickListener(v -> close()); no.setOnClickListener(v -> { close(); stageEdit(); });
        b.addView(row(y, 1, no, 1.25f), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(60)));
        dlg.show();
    }

    // ---------------------------------------------------------------- ③ 그 아이 것만 편집
    private void stageEdit() {
        KidSplit.Kid d = p.draft;
        crop.set(0, 0, 1, 1);
        if (!d.crop.isEmpty()) try { String[] q = d.crop.split(","); float x = Float.parseFloat(q[0]), y = Float.parseFloat(q[1]); crop.set(x, y, x + Float.parseFloat(q[2]), y + Float.parseFloat(q[3])); } catch (Exception ignored) {}
        cropStart.set(crop);
        show(EDIT);
        titleView.setText(d.name + " 편집");
        hintText.setText("자르고 싶은 게 있으면 자르고, 다 됐으면 위의 완료를 누르세요");
        put(KidCut.clean(d.segs.isEmpty() ? d.pieces : d.segs), 0, 24000);
        begun = KidCut.copy(segs);
        cropView.invalidate();
    }

    /** 편집에서는 그 아이 몫 안에서만 늘일 수 있어요 (옆 아이가 섞이지 않게) */
    @Override long[] srcLimit(long[] g) {
        if (p != null && p.draft != null) for (long[] q : p.draft.pieces) if (g[0] >= q[0] && g[1] <= q[1]) return q;
        return new long[]{g[0], g[1]};
    }
    @Override boolean canSelect() { return stage == EDIT; }

    /** 위의 완료 */
    @Override void done(String mode) {
        if (stage != EDIT || p.draft == null) return;
        if (cropView.editing) setCropMode(false);
        if (editedDur() < 300) { toast("남는 부분이 너무 짧아요"); return; }
        if (player != null) player.pause();
        // 편집하다 지운 곳: 다른 아이가 나오는 곳일 수도 있어서 물어봐요
        List<long[]> cut = KidCut.minus(begun, segs); long ms = KidCut.total(cut);
        if (ms < 500) { finishKid(false); return; }
        LinearLayout b = sheet(true, () -> { });
        head(b, "지운 장면 " + len(ms) + "는 어떻게 할까요?", "다른 아이가 나오는 장면이면 돌려놓으세요. 남은 영상에 다시 들어가요.");
        TextView back = big("돌려놓기", 0xFF3A3A3A, Color.WHITE), no = big("필요 없어요, 버리기", ACCENT, 0xFF191919);
        back.setOnClickListener(v -> { close(); finishKid(true); }); no.setOnClickListener(v -> { close(); finishKid(false); });
        b.addView(row(back, 1, no, 1.4f), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(60)));
        dlg.show();
    }
    /** 편집을 시작할 때의 조각들 */
    private List<long[]> begun = new ArrayList<>();

    private void finishKid(boolean giveBack) {
        String n = p.draft.name;
        if (giveBack) p.draft.pieces = KidCut.minus(p.draft.pieces, KidCut.minus(begun, segs));
        KidSplit.commit(this, p, segs, isFullCrop() ? "" : String.format(java.util.Locale.US, "%.4f,%.4f,%.4f,%.4f", crop.left, crop.top, crop.width(), crop.height()));
        if (!p.remain.isEmpty()) toast(n + " 저장하고 있어요");
        nextHead();
    }

    // ---------------------------------------------------------------- ④ 다 나눴을 때
    private LinearLayout doneList; private TextView doneSub;

    private void stageDone() {
        if (player != null) player.pause();
        show(DONE);
        titleView.setText("다 나눴어요");
        int n = 0; for (KidSplit.Kid k : p.kids) if (!k.name.isEmpty()) n++;
        LinearLayout b = sheet(true, () -> { doneList = null; doneSub = null; });
        head(b, "남은 영상이 없어요", " ");
        doneSub = (TextView) b.getChildAt(1);
        doneList = new LinearLayout(this); doneList.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this); sc.addView(doneList);
        b.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) Math.min(dp(48) * n, dp(300))));
        TextView ok = big("끝내기", ACCENT, 0xFF191919); ok.setOnClickListener(v -> { close(); finish(); });
        add(b, ok);
        paintDone();
        dlg.show();
    }

    /** 뒤에서 저장이 끝날 때마다 글씨만 바꿔요 */
    private void paintDone() {
        int kids = 0, wait = KidSplit.waiting(p), err = 0;
        for (KidSplit.Kid k : p.kids) if (!k.name.isEmpty()) { kids++; if ("err".equals(k.st)) err++; }
        String m = kids == 0 ? "이름을 붙인 아이가 없어요. 위에서 버린 장면을 눌러 다시 넣을 수 있어요." : err > 0 ? err + "명은 저장하지 못했어요. 이름을 눌러 다시 저장해 주세요." : wait > 0 ? "저장하는 중이에요 (" + (kids - wait) + " / " + kids + "). 이 화면을 닫아도 계속 저장돼요." : kids + "명 모두 이름대로 저장했어요. 원본 영상은 그대로 있어요.";
        hintText.setText(m);
        if (doneList == null || dlg == null) return;
        doneSub.setText(m);
        doneList.removeAllViews();
        for (KidSplit.Kid k : p.kids) if (!k.name.isEmpty()) {
            LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding((int) dp(4), 0, (int) dp(4), 0);
            boolean bad = "err".equals(k.st);
            r.addView(label(k.name, 17, Color.WHITE, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(label(bad ? "저장 실패" : "ok".equals(k.st) ? len(KidCut.total(k.segs)) : "저장 중", 15, bad ? 0xFFFF7A8A : 0xFFBDBDBD, false));
            r.setOnClickListener(v -> kidSheet(k));
            doneList.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(48)));
        }
    }

    // ---------------------------------------------------------------- 아이 하나 눌렀을 때
    private void kidSheet(KidSplit.Kid k) {
        if (stage == FIND || stage == EDIT) { toast(p.draft.name + "부터 끝내 주세요"); return; }
        if (player != null) player.pause();
        boolean drop = k.name.isEmpty(), err = "err".equals(k.st);
        LinearLayout b = sheet(true, () -> { if (stage == DONE) stageDone(); });
        head(b, drop ? "버린 장면" : k.name, err ? k.err : drop ? "다시 남은 영상에 넣을 수 있어요." : "이름이 틀렸거나 잘못 잘랐으면 되돌리세요. 저장한 " + k.name + " 영상을 지우고 남은 영상에 다시 넣어요.");
        if (err) { TextView r = big("다시 저장", ACCENT, 0xFF191919); r.setOnClickListener(v -> { close(); KidSplit.retry(this, p, k); }); add(b, r); }
        TextView u = big(drop ? "다시 넣기" : "되돌리기", 0xFF7A2230, Color.WHITE);
        u.setOnClickListener(v -> { close(); stage = HEAD; KidSplit.undo(this, p, k); stageHead(0); }); add(b, u);
        TextView c = big("그대로 두기", 0xFF3A3A3A, Color.WHITE); c.setOnClickListener(v -> { close(); if (stage == DONE) stageDone(); }); add(b, c);
        dlg.show();
    }
    private void add(LinearLayout b, View v) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(56)); l.topMargin = (int) dp(8); b.addView(v, l); }

    // ---------------------------------------------------------------- 이름 고르기
    interface Got { void on(String name); }

    private void nameSheet(Got got) {
        LinearLayout b = sheet(true, () -> { });
        head(b, "누구예요?", null);
        EditText q = new EditText(this);
        q.setHint("이름 찾기 (ㄱㄷㅇ 처럼 첫소리만 써도 돼요)"); q.setHintTextColor(0xFF8A8A8A); q.setTextColor(Color.WHITE); q.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        q.setSingleLine(true); q.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); q.setPadding((int) dp(16), 0, (int) dp(16), 0);
        GradientDrawable d = new GradientDrawable(); d.setColor(0xFF2C2C2C); d.setCornerRadius(dp(16)); q.setBackground(d);
        b.addView(q, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(52)));
        LinearLayout list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this); sc.addView(list);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1); sl.topMargin = (int) dp(10); sl.bottomMargin = (int) dp(4);
        b.addView(sc, sl);
        Runnable fill = () -> {
            list.removeAllViews();
            String t = q.getText().toString().trim(); LinearLayout r = null; int n = 0; boolean same = false;
            for (String nm : names) {
                if (nm.equals(t)) same = true;
                if (!KidCut.match(nm, t)) continue;
                if (n % 3 == 0) { r = new LinearLayout(this); LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(54)); l.bottomMargin = (int) dp(7); list.addView(r, l); }
                boolean had = p.find(nm) != null;
                TextView c = big(had ? nm + "\n이어 붙이기" : nm, had ? 0xFF5A5200 : 0xFF2C2C2C, Color.WHITE); c.setTextSize(TypedValue.COMPLEX_UNIT_SP, had || nm.length() > 5 ? 13.5f : 16.5f);
                c.setOnClickListener(v -> { close(); got.on(nm); });
                r.addView(c, lp(1, n % 3 == 2 ? 0 : 7)); n++;
            }
            if (r != null) for (; n % 3 != 0; n++) r.addView(new View(this), lp(1, n % 3 == 2 ? 0 : 7));
            if (t.length() >= 2 && !same && t.matches(".*[가-힣a-zA-Z].*")) {
                TextView c = big("명단에 없는 '" + t + "' 이름으로 저장", 0xFF3A3A3A, Color.WHITE); c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                c.setOnClickListener(v -> { close(); got.on(t); });
                list.addView(c, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(54)));
            }
        };
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int e) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int e) {}
            @Override public void afterTextChanged(Editable e) { fill.run(); sc.scrollTo(0, 0); }
        });
        fill.run();
        TextView no = big("아무도 안 나와요. 이 장면은 버리기", 0xFF242424, 0xFFD8D8D8); no.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15); no.setOnClickListener(v -> { close(); got.on(null); });
        add(b, no);
        dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        dlg.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (int) (getResources().getDisplayMetrics().heightPixels * 0.78f));
        b.setLayoutParams(new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dlg.show();
    }

    // ---------------------------------------------------------------- 아래에서 올라오는 창
    private void close() { doneList = null; doneSub = null; if (dlg != null) { Dialog d = dlg; dlg = null; d.setOnCancelListener(null); d.dismiss(); } }

    private LinearLayout sheet(boolean cancel, Runnable onCancel) {
        close();
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout b = new LinearLayout(this); b.setOrientation(LinearLayout.VERTICAL); b.setPadding((int) dp(18), (int) dp(22), (int) dp(18), (int) dp(22));
        GradientDrawable g = new GradientDrawable(); g.setColor(0xFF1C1C1C); g.setCornerRadii(new float[]{dp(26), dp(26), dp(26), dp(26), 0, 0, 0, 0}); b.setBackground(g);
        d.setContentView(b);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); w.setGravity(Gravity.BOTTOM); w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setWindowAnimations(android.R.style.Animation_InputMethod); w.setDimAmount(0.45f); w.setNavigationBarColor(0xFF1C1C1C);
        d.setCancelable(cancel); d.setCanceledOnTouchOutside(cancel);
        d.setOnCancelListener(x -> { dlg = null; onCancel.run(); });
        dlg = d;
        return b;
    }
    private void head(LinearLayout b, String t, String s) {
        TextView a = label(t, 21, Color.WHITE, true); a.setPadding((int) dp(4), 0, (int) dp(4), (int) dp(s == null ? 14 : 6)); b.addView(a);
        if (s != null) { TextView c = label(s, 15.5f, 0xFFC4C4C4, false); c.setLineSpacing(0, 1.2f); c.setPadding((int) dp(4), 0, (int) dp(4), (int) dp(18)); b.addView(c); }
    }

    // ---------------------------------------------------------------- 띠에 칠하기
    @Override void drawOver(Canvas c, TimelineView v, float top, float h) {
        long a = -1, z = -1;
        if (stage == HEAD) { a = 0; z = v.cur; }
        else if (stage == FIND && mA >= 0) { a = mA; z = mB > mA ? mB : Math.max(mA, v.cur); }
        if (a < 0) return;
        float x0 = Math.max(0, v.xOf(a)), x1 = Math.min(v.getWidth(), v.xOf(z));
        if (x1 > x0) c.drawRect(x0, top, x1, top + h, tint);
        if (stage == FIND) { c.drawLine(v.xOf(a), top - dp(4), v.xOf(a), top + h + dp(4), edge); if (mB > mA) c.drawLine(v.xOf(mB), top - dp(4), v.xOf(mB), top + h + dp(4), edge); }
    }

    // ---------------------------------------------------------------- 뒤로
    @Override public void onBackPressed() {
        if (!ready) { finish(); return; }
        if (stage == EDIT) {
            if (cropView.editing) { setCropMode(false); return; }
            if (others().isEmpty()) cancelDraft(); else { stageFind(0); askMore(); }
            return;
        }
        if (stage == FIND) { if (mA >= 0) { mA = mB = -1; paintFind(); } else cancelDraft(); return; }
        if (stage == HEAD && !p.kids.isEmpty()) toast("나눈 데까지 남겨 뒀어요. 언제든 이어서 할 수 있어요");
        finish();
    }

    private void cancelDraft() {
        String n = p.draft.name;
        LinearLayout b = sheet(true, () -> { });
        head(b, n + " 나누기를 취소할까요?", "이름과 자른 곳을 처음부터 다시 정해요. 앞에서 저장한 아이들은 그대로예요.");
        TextView y = big("취소하기", 0xFF7A2230, Color.WHITE), c = big("계속하기", ACCENT, 0xFF191919);
        y.setOnClickListener(v -> { close(); p.draft = null; p.draftOld = -1; KidSplit.save(this, p); stageHead(headBack); });
        c.setOnClickListener(v -> close());
        b.addView(row(y, 1, c, 1.25f), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(60)));
        dlg.show();
    }
}
