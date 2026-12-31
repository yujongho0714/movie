package kr.jungdo.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 12/8 영상 자르기 화면 (편집 앱 방식)
 * 위: 영상 · 가운데: 재생/시간 · 아래: 장면 띠(가운데 빨간 선 고정, 밀면 영상이 바로 따라옴, 두 손가락으로 확대)
 * 자르기(빨간 선 위치에서 나누기) · 삭제(고른 조각 지우기) · 조각 양끝 손잡이로 길이 조절 · 되돌리기/다시하기
 * 결과: s(시작) e(끝) cuts(중간에 빠진 구간들) → MainActivity → 화면(JS) 로 돌려줌
 */
public class ClipEditActivity extends Activity {

    /* 1/1 여러 명 나누기(KidSplitActivity)가 이 화면을 이어받아 써요 */
    LinearLayout rootBox, toolsBar; TextView titleView, okBtn;
    /** 띠에서 조각을 눌러 고르거나 양끝을 끌 수 있는지 */
    boolean canSelect() { return true; }
    /** 손잡이로 늘일 수 있는 원본 범위 */
    long[] srcLimit(long[] seg) { return new long[]{0, dur}; }
    /** 띠 위에 더 그릴 것 */
    void drawOver(Canvas c, TimelineView v, float top, float h) {}
    /** 빨간 선이 움직였을 때 */
    void onCursor() {}


    static final String EX_CROP = "crop", EX_NAV = "nav", EX_URI = "uri", EX_ID = "id", EX_DUR = "dur", EX_S = "s", EX_E = "e", EX_CUTS = "cuts", EX_ALL = "all", EX_MODE = "mode";

    static final int BG = 0xFF141414, PANEL = 0xFF1E1E1E, LINE = 0xFFFF3355, ACCENT = 0xFFFEE500, SUB = 0xFF9A9A9A;

    ExoPlayer player;
    SurfaceView surface;
    FrameLayout videoBox;
    TextView timeText;
    PlayButton playBtn;
    TimelineView tl;
    ToolButton bUndo, bRedo, bSplit, bDel;

    String id; private long dur;
    Uri src;
    /** 남길 조각들 (원본 영상 기준 ms) */
    List<long[]> segs = new ArrayList<>();
    final List<List<long[]>> undo = new ArrayList<>(), redo = new ArrayList<>();
    int sel = -1;
    /** 12/9 화면 크롭 (영상 화면 기준 0~1: 왼쪽, 위, 너비, 높이) */
    final RectF crop = new RectF(0, 0, 1, 1);
    final RectF cropStart = new RectF();
    CropView cropView;
    LinearLayout cropBar;
    TextView hintText;
    int vw = 0, vh = 0;
    float density;
    final Handler main = new Handler(Looper.getMainLooper());

    // 장면 사진
    final ConcurrentHashMap<Long, Bitmap> thumbs = new ConcurrentHashMap<>();
    long thumbStep = 1000;
    volatile boolean alive = true;
    float thumbAspect = 9f / 16f;

    // 밀 때 영상 따라오기 (한 번에 한 장면만 요청 → 밀리지 않고 부드럽게)
    boolean seeking = false;
    long pendingSeek = -1;
    /** 손잡이 끄는 동안엔 원본 전체를 열어 두고 원본 시간으로 바로 이동 */
    boolean rawMode = false;
    final Runnable seekTimeout = () -> { seeking = false; flushSeek(); };

    float dp(float v) { return v * density; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        density = getResources().getDisplayMetrics().density;

        Intent in = getIntent();
        id = in.getStringExtra(EX_ID);
        dur = in.getLongExtra(EX_DUR, 0);
        String us = in.getStringExtra(EX_URI);
        if (us == null) { finish(); return; }
        src = Uri.parse(us);
        long s0 = in.getLongExtra(EX_S, 0), e0 = in.getLongExtra(EX_E, 0);
        readDuration();
        if (dur <= 0) { finish(); return; }
        if (e0 <= s0 || e0 > dur) e0 = dur;
        s0 = Math.max(0, Math.min(s0, e0 - 300));
        // 시작~끝에서 빠진 구간을 뺀 나머지 = 남길 조각들
        List<long[]> cuts = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(in.getStringExtra(EX_CUTS) == null ? "[]" : in.getStringExtra(EX_CUTS));
            for (int i = 0; i < a.length(); i++) { JSONArray c = a.getJSONArray(i); cuts.add(new long[]{c.getLong(0), c.getLong(1)}); }
        } catch (Exception ignored) {}
        cuts.sort((p, q) -> Long.compare(p[0], q[0]));
        long cur = s0;
        for (long[] c : cuts) {
            long a = Math.max(c[0], s0), z = Math.min(c[1], e0);
            if (z - a < 100) continue;
            if (a - cur >= 100) segs.add(new long[]{cur, a});
            cur = Math.max(cur, z);
        }
        if (e0 - cur >= 100) segs.add(new long[]{cur, e0});
        if (segs.isEmpty()) segs.add(new long[]{0, dur});

        try {
            String cs = in.getStringExtra(EX_CROP);
            if (cs != null && !cs.isEmpty()) { String[] q = cs.split(","); float x = Float.parseFloat(q[0]), y = Float.parseFloat(q[1]), w = Float.parseFloat(q[2]), h = Float.parseFloat(q[3]); crop.set(x, y, x + w, y + h); }
        } catch (Exception ignored) {}
        cropStart.set(crop);
        buildUi(in.getBooleanExtra(EX_ALL, false), in.getStringExtra(EX_NAV));
        startPlayer();
        startThumbs();
    }

    void readDuration() {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, src);
            long d = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if (d > 0) dur = d;
            int w = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rot = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rot == 90 || rot == 270) { int t = w; w = h; h = t; }
            if (w > 0 && h > 0) { vw = w; vh = h; thumbAspect = (float) w / h; }
        } catch (Exception ignored) {
        } finally { try { r.release(); } catch (Exception ignored) {} }
    }

    // ---------------------------------------------------------------- 화면
    TextView label(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    TextView pill(String t, int bg, int fg) {
        TextView v = label(t, 15, fg, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding((int) dp(16), (int) dp(8), (int) dp(16), (int) dp(8));
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(bg); d.setCornerRadius(dp(8));
        v.setBackground(d);
        return v;
    }

    void buildUi(boolean applyAll, String nav) {
        // nav: "2/5" = 5개 중 2번째 (마지막이 아니면 '다음' 버튼)
        int navI = 0, navN = 0;
        try { if (nav != null && nav.contains("/")) { navI = Integer.parseInt(nav.split("/")[0]); navN = Integer.parseInt(nav.split("/")[1]); } } catch (Exception ignored) {}
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        rootBox = root;

        // 위 줄: 닫기 · 제목 · 완료
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding((int) dp(8), (int) dp(6), (int) dp(10), (int) dp(6));
        TextView close = label("닫기", 15, Color.WHITE, false);
        close.setPadding((int) dp(10), (int) dp(8), (int) dp(10), (int) dp(8));
        close.setOnClickListener(v -> onBackPressed());
        top.addView(close);
        TextView title = label(navN > 1 ? ("영상 자르기  " + navI + " / " + navN) : "영상 자르기", 16, Color.WHITE, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        title.setGravity(Gravity.CENTER);
        titleView = title;
        top.addView(title, tp);
        if (applyAll) {
            TextView all = pill("모두 적용", 0xFF3A3A3A, Color.WHITE);
            all.setOnClickListener(v -> done("all"));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ap.rightMargin = (int) dp(8);
            top.addView(all, ap);
        }
        TextView ok = pill("완료", navN > 1 && navI < navN ? 0xFF3A3A3A : ACCENT, navN > 1 && navI < navN ? Color.WHITE : 0xFF191919);
        ok.setOnClickListener(v -> done("one"));
        top.addView(ok);
        okBtn = ok;
        if (navN > 1 && navI < navN) {
            // 저장하고 다음 영상 바로 열기
            TextView nx = pill("다음 영상", ACCENT, 0xFF191919);
            nx.setOnClickListener(v -> done("next"));
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            np.leftMargin = (int) dp(8);
            top.addView(nx, np);
        }
        root.addView(top);

        // 영상
        videoBox = new FrameLayout(this) {
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); post(ClipEditActivity.this::fitVideo); }
        };
        videoBox.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this);
        videoBox.addView(surface, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
        cropView = new CropView(this);
        videoBox.addView(cropView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        videoBox.setOnClickListener(v -> togglePlay());
        root.addView(videoBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 재생 · 시간
        LinearLayout ctl = new LinearLayout(this);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        ctl.setPadding((int) dp(12), (int) dp(4), (int) dp(12), (int) dp(4));
        playBtn = new PlayButton(this);
        playBtn.setOnClickListener(v -> togglePlay());
        ctl.addView(playBtn, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));
        timeText = label("0:00.0 / 0:00.0", 14, Color.WHITE, true);
        timeText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        timeText.setGravity(Gravity.CENTER);
        ctl.addView(timeText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bUndo = new ToolButton(this, ToolButton.UNDO, null);
        bUndo.setOnClickListener(v -> doUndo());
        ctl.addView(bUndo, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));
        bRedo = new ToolButton(this, ToolButton.REDO, null);
        bRedo.setOnClickListener(v -> doRedo());
        ctl.addView(bRedo, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));
        root.addView(ctl);

        // 장면 띠
        tl = new TimelineView(this);
        root.addView(tl, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(132)));

        // 크롭 고르는 줄 (크롭 모드에서만 보임)
        cropBar = new LinearLayout(this);
        cropBar.setGravity(Gravity.CENTER_VERTICAL);
        cropBar.setPadding((int) dp(10), (int) dp(4), (int) dp(10), (int) dp(4));
        cropBar.setVisibility(View.GONE);
        String[][] ratios = {{"자유", "0"}, {"9:16", "0.5625"}, {"1:1", "1"}, {"4:5", "0.8"}, {"16:9", "1.7778"}, {"원래대로", "-1"}};
        for (String[] rt : ratios) {
            TextView ch = pill(rt[0], 0xFF2C2C2C, Color.WHITE);
            ch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            ch.setPadding((int) dp(10), (int) dp(7), (int) dp(10), (int) dp(7));
            final float ar = Float.parseFloat(rt[1]);
            ch.setOnClickListener(v -> cropView.setAspect(ar));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            cp.rightMargin = (int) dp(5);
            cropBar.addView(ch, cp);
        }
        TextView cdone = pill("적용", ACCENT, 0xFF191919);
        cdone.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cdone.setOnClickListener(v -> setCropMode(false));
        cropBar.addView(cdone);
        root.addView(cropBar);

        TextView hint = label("빨간 선을 원하는 곳에 두고 분할 → 지울 조각을 눌러 고르고 삭제 · 두 손가락으로 벌리면 확대", 12, SUB, false);
        hint.setGravity(Gravity.CENTER);
        hintText = hint;
        hint.setPadding((int) dp(14), (int) dp(2), (int) dp(14), (int) dp(6));
        root.addView(hint);

        // 아래 도구
        LinearLayout tools = new LinearLayout(this);
        tools.setBackgroundColor(PANEL);
        tools.setPadding(0, (int) dp(6), 0, (int) dp(10));
        bSplit = new ToolButton(this, ToolButton.SPLIT, "분할");
        bSplit.setOnClickListener(v -> split());
        bDel = new ToolButton(this, ToolButton.TRASH, "삭제");
        bDel.setOnClickListener(v -> deleteSel());
        ToolButton bFront = new ToolButton(this, ToolButton.FRONT, "앞부분 지우기");
        bFront.setOnClickListener(v -> trimHere(true));
        ToolButton bBack = new ToolButton(this, ToolButton.BACK, "뒷부분 지우기");
        bBack.setOnClickListener(v -> trimHere(false));
        ToolButton bCrop = new ToolButton(this, ToolButton.CROP, "화면 크롭");
        bCrop.setOnClickListener(v -> setCropMode(!cropView.editing));
        for (View t : new View[]{bSplit, bDel, bFront, bBack, bCrop})
            tools.addView(t, new LinearLayout.LayoutParams(0, (int) dp(62), 1));
        root.addView(tools);
        toolsBar = tools;

        setContentView(root);
        refreshButtons();
    }

    void fitVideo() {
        int W = videoBox.getWidth(), H = videoBox.getHeight();
        if (W <= 0 || H <= 0 || vw <= 0 || vh <= 0) return;
        float r = Math.min((float) W / vw, (float) H / vh);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surface.getLayoutParams();
        lp.width = Math.round(vw * r); lp.height = Math.round(vh * r); lp.gravity = Gravity.CENTER;
        surface.setLayoutParams(lp);
        if (cropView != null) cropView.post(cropView::invalidate);
    }

    // ---------------------------------------------------------------- 재생기
    void startPlayer() {
        player = new ExoPlayer.Builder(this).build();
        // 12/17 줄넘기 노래가 아닌 영상은 편집 화면에서도 소리 끄고 (원래 소리는 결과 영상에 안 들어가요)
        if (getIntent().getBooleanExtra("mute", false)) player.setVolume(0f);
        player.setVideoSurfaceView(surface);
        player.setSeekParameters(SeekParameters.EXACT);
        player.addListener(new Player.Listener() {
            @Override public void onVideoSizeChanged(VideoSize s) {
                if (s.width <= 0 || s.height <= 0) return;
                int w = Math.round(s.width * s.pixelWidthHeightRatio), h = s.height;
                if (s.unappliedRotationDegrees == 90 || s.unappliedRotationDegrees == 270) { int t = w; w = h; h = t; }
                vw = w; vh = h; fitVideo();
            }
            @Override public void onRenderedFirstFrame() { main.removeCallbacks(seekTimeout); seeking = false; flushSeek(); }
            @Override public void onIsPlayingChanged(boolean p) {
                playBtn.setPlaying(p);
                if (p) Choreographer.getInstance().postFrameCallback(follow);
            }
            @Override public void onPlaybackStateChanged(int st) {
                if (st == Player.STATE_ENDED) { player.pause(); tl.setCur(editedDur()); updateTime(); }
                if (st == Player.STATE_READY && seeking) { main.removeCallbacks(seekTimeout); main.postDelayed(seekTimeout, 60); }
            }
        });
        loadSegments(segs.isEmpty() ? 0 : 0);
    }

    /** 조각들을 이어서 재생 목록으로 (각 조각 = 원본의 한 구간) */
    void loadSegments(long atEdited) {
        List<MediaItem> items = new ArrayList<>();
        for (long[] g : segs) {
            items.add(new MediaItem.Builder().setUri(src)
                    .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(g[0]).setEndPositionMs(g[1]).build())
                    .build());
        }
        long[] p = locate(atEdited);
        player.setMediaItems(items, (int) p[0], p[1]);
        player.prepare();
    }

    long editedDur() { long t = 0; for (long[] g : segs) t += g[1] - g[0]; return t; }

    long segStart(int i) { long t = 0; for (int k = 0; k < i; k++) t += segs.get(k)[1] - segs.get(k)[0]; return t; }

    /** 편집된 시간 → {조각 번호, 조각 안 위치} */
    long[] locate(long t) {
        long acc = 0;
        for (int i = 0; i < segs.size(); i++) {
            long len = segs.get(i)[1] - segs.get(i)[0];
            if (t < acc + len || i == segs.size() - 1) return new long[]{i, Math.max(0, Math.min(len - 1, t - acc))};
            acc += len;
        }
        return new long[]{0, 0};
    }

    long playerEdited() {
        int i = player.getCurrentMediaItemIndex();
        if (i < 0 || i >= segs.size()) return 0;
        return segStart(i) + Math.max(0, player.getCurrentPosition());
    }

    final Choreographer.FrameCallback follow = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            if (player == null || !player.isPlaying()) return;
            if (!tl.touching) { tl.setCur(playerEdited()); updateTime(); }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    void togglePlay() {
        if (player == null) return;
        if (player.isPlaying()) { player.pause(); return; }
        long t = tl.cur;
        if (t >= editedDur() - 50) t = 0;
        long[] p = locate(t);
        player.setSeekParameters(SeekParameters.EXACT);
        player.seekTo((int) p[0], p[1]);
        player.play();
    }

    /** 띠를 밀 때: 영상을 그 장면으로 (앞 요청이 끝나야 다음 요청 → 손가락을 바로 따라옴) */
    void scrubTo(long t, boolean fast) {
        if (player == null) return;
        if (player.isPlaying()) player.pause();
        player.setSeekParameters(fast ? SeekParameters.CLOSEST_SYNC : SeekParameters.EXACT);
        pendingSeek = t;
        if (!seeking) flushSeek();
    }

    void flushSeek() {
        if (pendingSeek < 0 || player == null) return;
        long t = pendingSeek; pendingSeek = -1;
        seeking = true;
        if (rawMode) player.seekTo(t);
        else { long[] p = locate(t); player.seekTo((int) p[0], p[1]); }
        main.removeCallbacks(seekTimeout);
        main.postDelayed(seekTimeout, 250);
    }

    /** 손을 뗐을 때: 정확한 장면으로 한 번 더 */
    void scrubEnd() {
        if (player == null) return;
        player.setSeekParameters(SeekParameters.EXACT);
        pendingSeek = tl.cur;
        if (!seeking) flushSeek();
    }

    void updateTime() {
        timeText.setText(fmt(tl.cur) + " / " + fmt(editedDur()));
        onCursor();
    }

    static String fmt(long ms) {
        long t = Math.max(0, Math.round(ms / 100.0));
        long m = t / 600, s = (t / 10) % 60, d = t % 10;
        return m + ":" + (s < 10 ? "0" : "") + s + "." + d;
    }

    // ---------------------------------------------------------------- 편집
    List<long[]> copy(List<long[]> a) { List<long[]> o = new ArrayList<>(); for (long[] g : a) o.add(new long[]{g[0], g[1]}); return o; }

    void push() { undo.add(copy(segs)); if (undo.size() > 50) undo.remove(0); redo.clear(); }

    void applyChange(long keepEdited) {
        if (sel >= segs.size()) sel = -1;
        long t = Math.max(0, Math.min(editedDur(), keepEdited));
        tl.setCur(t);
        loadSegments(t);
        updateTime(); refreshButtons(); tl.invalidate();
    }

    void refreshButtons() {
        bUndo.setEnabled(!undo.isEmpty()); bRedo.setEnabled(!redo.isEmpty());
        bDel.setEnabled(sel >= 0 && segs.size() > 1);
        bUndo.invalidate(); bRedo.invalidate(); bDel.invalidate();
    }

    void split() {
        long[] p = locate(tl.cur);
        int i = (int) p[0]; long off = p[1];
        long[] g = segs.get(i);
        if (off < 150 || (g[1] - g[0]) - off < 150) { toast("조각 끝과 너무 가까워요. 조금 옮겨서 눌러 주세요"); return; }
        push();
        segs.set(i, new long[]{g[0], g[0] + off});
        segs.add(i + 1, new long[]{g[0] + off, g[1]});
        sel = i + 1;
        applyChange(tl.cur);
    }

    void deleteSel() {
        if (sel < 0) { toast("지울 조각을 먼저 눌러서 골라 주세요"); return; }
        if (segs.size() <= 1) { toast("조각이 하나뿐이라 지울 수 없어요. 먼저 분할로 나눠 주세요"); return; }
        push();
        long at = segStart(sel);
        segs.remove(sel);
        sel = -1;
        applyChange(at);
    }

    /** 빨간 선 기준으로 앞부분/뒷부분 한 번에 지우기 */
    void trimHere(boolean front) {
        long[] p = locate(tl.cur);
        int i = (int) p[0]; long off = p[1];
        long[] g = segs.get(i);
        push();
        if (front) {
            if ((g[1] - g[0]) - off < 300) { undo.remove(undo.size() - 1); toast("남는 부분이 너무 짧아요"); return; }
            List<long[]> n = new ArrayList<>();
            n.add(new long[]{g[0] + off, g[1]});
            for (int k = i + 1; k < segs.size(); k++) n.add(segs.get(k));
            segs = n; sel = -1; applyChange(0);
        } else {
            if (off < 300) { undo.remove(undo.size() - 1); toast("남는 부분이 너무 짧아요"); return; }
            List<long[]> n = new ArrayList<>();
            for (int k = 0; k < i; k++) n.add(segs.get(k));
            n.add(new long[]{g[0], g[0] + off});
            segs = n; sel = -1; applyChange(editedDur());
        }
    }

    void doUndo() {
        if (undo.isEmpty()) return;
        redo.add(copy(segs)); segs = undo.remove(undo.size() - 1); sel = -1; applyChange(tl.cur);
    }

    void doRedo() {
        if (redo.isEmpty()) return;
        undo.add(copy(segs)); segs = redo.remove(redo.size() - 1); sel = -1; applyChange(tl.cur);
    }

    void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    void done(String mode) {
        if (editedDur() < 300) { toast("남는 부분이 너무 짧아요"); return; }
        long s = segs.get(0)[0], e = segs.get(segs.size() - 1)[1];
        JSONArray cuts = new JSONArray();
        for (int i = 0; i + 1 < segs.size(); i++) {
            long a = segs.get(i)[1], z = segs.get(i + 1)[0];
            if (z - a >= 100) { JSONArray c = new JSONArray(); c.put(a); c.put(z); cuts.put(c); }
        }
        Intent r = new Intent();
        r.putExtra(EX_ID, id); r.putExtra(EX_S, s); r.putExtra(EX_E, e); r.putExtra(EX_CUTS, cuts.toString()); r.putExtra(EX_MODE, mode);
        r.putExtra(EX_CROP, isFullCrop() ? "" : String.format(java.util.Locale.US, "%.4f,%.4f,%.4f,%.4f", crop.left, crop.top, crop.width(), crop.height()));
        setResult(RESULT_OK, r);
        finish();
    }

    boolean isFullCrop() { return crop.left <= 0.002f && crop.top <= 0.002f && crop.right >= 0.998f && crop.bottom >= 0.998f; }

    void setCropMode(boolean on) {
        cropView.editing = on;
        cropBar.setVisibility(on ? View.VISIBLE : View.GONE);
        hintText.setText(on ? "네 모서리를 끌어 남길 화면을 정하고, 가운데를 끌면 위치가 옮겨져요" : "빨간 선을 원하는 곳에 두고 분할 → 지울 조각을 눌러 고르고 삭제 · 두 손가락으로 벌리면 확대");
        if (on && player != null) player.pause();
        cropView.invalidate();
    }

    @Override public void onBackPressed() {
        if (cropView != null && cropView.editing) { setCropMode(false); return; }
        if (undo.isEmpty() && cropStart.equals(crop)) { super.onBackPressed(); return; }
        new AlertDialog.Builder(this).setMessage("자른 내용을 저장할까요?")
                .setPositiveButton("저장", (d, w) -> done("one"))
                .setNegativeButton("버리기", (d, w) -> { setResult(RESULT_CANCELED); finish(); })
                .setNeutralButton("계속 편집", null).show();
    }

    @Override protected void onPause() { super.onPause(); if (player != null) player.pause(); }

    @Override protected void onDestroy() {
        alive = false;
        main.removeCallbacksAndMessages(null);
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 장면 사진 (대충 → 촘촘하게 채움)
    void startThumbs() {
        thumbStep = Math.max(500, (dur / 300 / 100) * 100);
        new Thread(() -> {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(this, src);
                int th = (int) dp(56);
                int tw = Math.max(1, Math.round(th * thumbAspect));
                long[] passes = {thumbStep * 8, thumbStep * 4, thumbStep * 2, thumbStep};
                for (long step : passes) {
                    for (long t = 0; t < dur && alive; t += step) {
                        long key = (t / thumbStep) * thumbStep;
                        if (thumbs.containsKey(key)) continue;
                        Bitmap b = null;
                        try { b = r.getScaledFrameAtTime((key + thumbStep / 2) * 1000, MediaMetadataRetriever.OPTION_CLOSEST, tw * 2, th * 2); } catch (Exception ignored) {}
                        if (b == null) try { b = r.getScaledFrameAtTime(key * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw * 2, th * 2); } catch (Exception ignored) {}
                        if (b != null) {
                            Bitmap s = Bitmap.createScaledBitmap(b, tw, th, true);
                            if (s != b) b.recycle();
                            thumbs.put(key, s);
                            main.post(() -> { if (tl != null) tl.invalidate(); });
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally { try { r.release(); } catch (Exception ignored) {} }
        }).start();
    }

    /** 가장 가까운 장면 사진 (아직 없으면 주변 것) */
    Bitmap thumbFor(long srcMs) {
        long key = Math.max(0, (srcMs / thumbStep) * thumbStep);
        Bitmap b = thumbs.get(key);
        if (b != null) return b;
        for (long d = thumbStep; d <= thumbStep * 8; d += thumbStep) {
            b = thumbs.get(key - d); if (b != null) return b;
            b = thumbs.get(key + d); if (b != null) return b;
        }
        return null;
    }

    // ================================================================ 장면 띠
    class TimelineView extends View {
        long cur = 0;              // 빨간 선 = 편집된 시간 ms
        float ppm;                 // 1ms 당 화면 픽셀
        boolean touching = false;
        private final OverScroller scroller;
        private final GestureDetector gd;
        private final ScaleGestureDetector sg;
        private final Paint pThumb = new Paint(Paint.FILTER_BITMAP_FLAG), pTick = new Paint(Paint.ANTI_ALIAS_FLAG), pTxt = new Paint(Paint.ANTI_ALIAS_FLAG),
                pLine = new Paint(Paint.ANTI_ALIAS_FLAG), pSel = new Paint(Paint.ANTI_ALIAS_FLAG), pHandle = new Paint(Paint.ANTI_ALIAS_FLAG),
                pDim = new Paint(), pPh = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float stripTop, stripH, rulerH;
        private int drag = 0;      // 0 없음, -1 왼손잡이, 1 오른손잡이
        private float lastX;
        private boolean scaling = false, moved = false, flinging = false, gdOn = false;
        private long lastScrubAt = 0;

        TimelineView(Context c) {
            super(c);
            scroller = new OverScroller(c);
            rulerH = dp(26); stripTop = dp(36); stripH = dp(56);
            ppm = dp(60) / 1000f;  // 1초 = 60dp
            pTick.setColor(0xFF6A6A6A); pTick.setStrokeWidth(dp(1));
            pTxt.setColor(SUB); pTxt.setTextSize(dp(10.5f));
            pLine.setColor(LINE); pLine.setStrokeWidth(dp(2));
            pSel.setColor(Color.WHITE); pSel.setStyle(Paint.Style.STROKE); pSel.setStrokeWidth(dp(2.5f));
            pHandle.setColor(Color.WHITE);
            pDim.setColor(0x55000000);
            pPh.setColor(0xFF2A2A2A);
            setBackgroundColor(BG);

            sg = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; scroller.forceFinished(true); return true; }
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float min = Math.min(dp(60) / 1000f, (getWidth() * 0.8f) / Math.max(1, editedDur()));
                    float max = dp(60) / 100f;   // 0.1초 = 60dp
                    ppm = Math.max(min, Math.min(max, ppm * d.getScaleFactor()));
                    invalidate();
                    return true;
                }
            });
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) { tap(e.getX(), e.getY()); return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                    if (drag != 0 || scaling) return false;
                    int sx = Math.round(cur * ppm);
                    scroller.fling(sx, 0, Math.round(-vx), 0, 0, Math.round(editedDur() * ppm), 0, 0);
                    flinging = true;
                    postInvalidateOnAnimation();
                    return true;
                }
            });
        }

        void setCur(long t) { cur = Math.max(0, Math.min(editedDur(), t)); invalidate(); }

        float xOf(long edited) { return getWidth() / 2f + (edited - cur) * ppm; }

        private void tap(float x, float y) {
            if (!canSelect() || y < stripTop - dp(6) || y > stripTop + stripH + dp(6)) return;
            long t = cur + Math.round((x - getWidth() / 2f) / ppm);
            int hit = -1;
            if (t >= 0 && t <= editedDur()) hit = (int) locate(t)[0];
            sel = (hit == sel) ? -1 : hit;
            refreshButtons();
            invalidate();
        }

        @Override public void computeScroll() {
            if (scroller.computeScrollOffset()) {
                cur = Math.max(0, Math.min(editedDur(), Math.round(scroller.getCurrX() / ppm)));
                scrubTo(cur, true);
                updateTime();
                postInvalidateOnAnimation();
            } else if (flinging) { flinging = false; scrubEnd(); }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            sg.onTouchEvent(e);
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                touching = true; scaling = false; moved = false; flinging = false;
                scroller.forceFinished(true);
                if (player != null && player.isPlaying()) player.pause();
                lastX = e.getX();
                drag = 0;
                if (sel >= 0 && sel < segs.size()) {
                    float a = xOf(segStart(sel)), z = xOf(segStart(sel) + segs.get(sel)[1] - segs.get(sel)[0]);
                    float slop = dp(24), y = e.getY();
                    if (y > stripTop - dp(12) && y < stripTop + stripH + dp(12)) {
                        if (Math.abs(e.getX() - (a - dp(6))) < slop) drag = -1;
                        else if (Math.abs(e.getX() - (z + dp(6))) < slop) drag = 1;
                    }
                }
                if (drag != 0) {
                    push();
                    long[] g = segs.get(sel);
                    enterRaw(drag < 0 ? g[0] : Math.max(g[0], g[1] - 1));
                }
                gdOn = drag == 0;
            }
            if (act == MotionEvent.ACTION_POINTER_DOWN) { scaling = true; gdOn = false; }
            if (act == MotionEvent.ACTION_MOVE && !scaling && e.getPointerCount() == 1) {
                float dx = e.getX() - lastX; lastX = e.getX();
                if (drag != 0) { if (sel >= 0 && sel < segs.size()) dragHandle(dx); }
                else if (dx != 0) {
                    long nt = Math.max(0, Math.min(editedDur(), cur - Math.round(dx / ppm)));
                    long jump = Math.abs(nt - cur);
                    cur = nt;
                    long now = System.currentTimeMillis();
                    // 빠르게 훑을 땐 가까운 장면, 천천히 볼 땐 정확한 장면
                    scrubTo(cur, jump > 400 && now - lastScrubAt < 40);
                    lastScrubAt = now;
                    updateTime();
                    invalidate();
                }
            }
            if (gdOn) gd.onTouchEvent(e);
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                touching = false;
                if (drag != 0) {
                    drag = 0;
                    if (!moved && !undo.isEmpty()) undo.remove(undo.size() - 1);
                    exitRaw(); refreshButtons(); updateTime();
                } else if (!flinging) scrubEnd();
                scaling = false; gdOn = false;
            }
            return true;
        }

        /** 고른 조각의 양끝 끌기 (원본에서 앞뒤로 늘이거나 줄이기) */
        private void dragHandle(float dx) {
            long[] g = segs.get(sel);
            long dms = Math.round(dx / ppm);
            if (drag < 0) {
                long lo = Math.max(srcLimit(g)[0], sel > 0 ? segs.get(sel - 1)[1] : 0), hi = g[1] - 300;
                long na = Math.max(lo, Math.min(hi, g[0] + dms));
                long real = na - g[0];
                if (real == 0) return;
                g[0] = na;
                // 손잡이가 손가락을 따라오게 화면을 같이 옮김
                cur = Math.max(0, Math.min(editedDur(), cur - real));
                moved = true;
                previewSrc(na);
            } else {
                long lo = g[0] + 300, hi = Math.min(srcLimit(g)[1], sel + 1 < segs.size() ? segs.get(sel + 1)[0] : dur);
                long nb = Math.max(lo, Math.min(hi, g[1] + dms));
                if (nb == g[1]) return;
                g[1] = nb;
                cur = Math.min(cur, editedDur());
                moved = true;
                previewSrc(Math.max(g[0], nb - 1));
            }
            updateTime();
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            int W = getWidth();
            float cx = W / 2f;
            long total = editedDur();

            // 눈금
            long[] steps = {100, 200, 500, 1000, 2000, 5000, 10000, 30000, 60000, 120000};
            long major = steps[steps.length - 1];
            for (long s : steps) if (s * ppm >= dp(56)) { major = s; break; }
            long minor = major / 5 > 0 ? major / 5 : major;
            long from = Math.max(0, ((cur - (long) (cx / ppm)) / minor) * minor), to = Math.min(total, cur + (long) (cx / ppm) + minor);
            for (long t = from; t <= to; t += minor) {
                float x = xOf(t);
                boolean mj = t % major == 0;
                c.drawLine(x, rulerH - (mj ? dp(8) : dp(4)), x, rulerH, pTick);
                if (mj) {
                    String s = major < 1000 ? fmt(t) : fmtS(t);
                    c.drawText(s, x - pTxt.measureText(s) / 2, rulerH - dp(11), pTxt);
                }
            }

            // 조각들
            float tw = stripH * thumbAspect;
            long acc = 0;
            for (int i = 0; i < segs.size(); i++) {
                long[] g = segs.get(i);
                long len = g[1] - g[0];
                float a = xOf(acc), z = xOf(acc + len);
                acc += len;
                if (z < 0 || a > W) continue;
                float gap = dp(1.5f);
                RectF r = new RectF(a + gap, stripTop, z - gap, stripTop + stripH);
                c.save();
                c.clipRect(r);
                c.drawRect(r, pPh);
                // 사진 칸: 화면 기준으로 고정 간격, 각 칸 가운데 시간의 장면
                float startX = Math.max(r.left, 0);
                float firstX = r.left + (float) Math.floor((startX - r.left) / tw) * tw;
                for (float x = firstX; x < Math.min(r.right, W); x += tw) {
                    long srcMs = g[0] + Math.round((x + tw / 2 - r.left) / ppm);
                    Bitmap b = thumbFor(Math.min(g[1], srcMs));
                    if (b != null) c.drawBitmap(b, null, new RectF(x, stripTop, x + tw, stripTop + stripH), pThumb);
                }
                c.restore();
                if (i == sel) {
                    c.drawRoundRect(r, dp(4), dp(4), pSel);
                    float hw = dp(12);
                    RectF lh = new RectF(r.left - hw, stripTop - dp(1), r.left, stripTop + stripH + dp(1));
                    RectF rh = new RectF(r.right, stripTop - dp(1), r.right + hw, stripTop + stripH + dp(1));
                    c.drawRoundRect(lh, dp(4), dp(4), pHandle);
                    c.drawRoundRect(rh, dp(4), dp(4), pHandle);
                    Paint ar = new Paint(Paint.ANTI_ALIAS_FLAG); ar.setColor(0xFF191919); ar.setStrokeWidth(dp(2)); ar.setStrokeCap(Paint.Cap.ROUND);
                    float my = stripTop + stripH / 2;
                    c.drawLine(lh.centerX() + dp(2), my - dp(5), lh.centerX() - dp(2), my, ar); c.drawLine(lh.centerX() - dp(2), my, lh.centerX() + dp(2), my + dp(5), ar);
                    c.drawLine(rh.centerX() - dp(2), my - dp(5), rh.centerX() + dp(2), my, ar); c.drawLine(rh.centerX() + dp(2), my, rh.centerX() - dp(2), my + dp(5), ar);
                    String lab = fmt(len);
                    float lw = pTxt.measureText(lab);
                    Paint bg = new Paint(); bg.setColor(0xCC000000);
                    c.drawRect(r.left + dp(4), stripTop + dp(3), r.left + dp(10) + lw, stripTop + dp(17), bg);
                    Paint wt = new Paint(pTxt); wt.setColor(Color.WHITE);
                    c.drawText(lab, r.left + dp(7), stripTop + dp(14), wt);
                }
            }
            // 조각 개수 · 길이
            String info = segs.size() > 1 ? ("조각 " + segs.size() + "개 · 남는 길이 " + fmt(total)) : ("남는 길이 " + fmt(total) + " / 원본 " + fmt(dur));
            c.drawText(info, dp(12), stripTop + stripH + dp(22), pTxt);

            drawOver(c, this, stripTop, stripH);

            // 가운데 빨간 선
            c.drawLine(cx, dp(4), cx, stripTop + stripH + dp(8), pLine);
            Path tri = new Path();
            tri.moveTo(cx - dp(6), dp(2)); tri.lineTo(cx + dp(6), dp(2)); tri.lineTo(cx, dp(10)); tri.close();
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG); tp.setColor(LINE);
            c.drawPath(tri, tp);
        }

        private String fmtS(long ms) { long s = ms / 1000; return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60); }
    }

    /** 손잡이 잡았을 때: 원본 전체를 열어서 앞뒤로 늘여도 장면이 보이게 */
    void enterRaw(long srcMs) {
        if (player == null) return;
        rawMode = true; pendingSeek = -1; seeking = false;
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        player.setMediaItem(MediaItem.fromUri(src), srcMs);
        player.prepare();
    }

    /** 손잡이 끌 때 원본의 그 장면 보여주기 */
    void previewSrc(long srcMs) {
        if (player == null || !rawMode) return;
        pendingSeek = srcMs;
        if (!seeking) flushSeek();
    }

    void exitRaw() {
        rawMode = false; pendingSeek = -1; seeking = false;
        player.setSeekParameters(SeekParameters.EXACT);
        loadSegments(tl.cur);
    }

    // ================================================================ 화면 크롭 틀
    class CropView extends View {
        boolean editing = false;
        float aspect = 0;          // 0 = 자유, 그 밖 = 너비/높이 (화면 픽셀 기준)
        private int grab = 0;      // 1 왼위 2 오위 3 왼아래 4 오아래 5 옮기기
        private float lx, ly;
        private final Paint dim = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(), corner = new Paint(Paint.ANTI_ALIAS_FLAG);
        CropView(Context c) {
            super(c);
            dim.setColor(0x99000000);
            line.setColor(Color.WHITE); line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(dp(1.5f));
            grid.setColor(0x66FFFFFF); grid.setStrokeWidth(dp(1));
            corner.setColor(Color.WHITE); corner.setStrokeWidth(dp(4)); corner.setStrokeCap(Paint.Cap.ROUND);
        }
        /** 영상이 실제로 보이는 칸 */
        private RectF box() { return new RectF(surface.getLeft(), surface.getTop(), surface.getRight(), surface.getBottom()); }
        private RectF scr() { RectF b = box(); return new RectF(b.left + crop.left * b.width(), b.top + crop.top * b.height(), b.left + crop.right * b.width(), b.top + crop.bottom * b.height()); }

        void setAspect(float ar) {
            if (ar < 0) { crop.set(0, 0, 1, 1); aspect = 0; invalidate(); return; }
            aspect = ar;
            if (ar > 0) {
                // 가운데 기준으로 가장 크게 그 비율로
                RectF b = box(); float W = b.width(), H = b.height();
                float w = W, h = W / ar; if (h > H) { h = H; w = H * ar; }
                float cx = crop.centerX() * W, cy = crop.centerY() * H;
                float l = Math.max(0, Math.min(W - w, cx - w / 2)), t = Math.max(0, Math.min(H - h, cy - h / 2));
                crop.set(l / W, t / H, (l + w) / W, (t + h) / H);
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            RectF b = box(); if (b.width() <= 1) return;
            if (isFullCrop() && !editing) return;
            RectF r = scr();
            c.drawRect(b.left, b.top, b.right, r.top, dim); c.drawRect(b.left, r.bottom, b.right, b.bottom, dim);
            c.drawRect(b.left, r.top, r.left, r.bottom, dim); c.drawRect(r.right, r.top, b.right, r.bottom, dim);
            c.drawRect(r, line);
            if (!editing) return;
            for (int k = 1; k < 3; k++) {
                c.drawLine(r.left + r.width() * k / 3, r.top, r.left + r.width() * k / 3, r.bottom, grid);
                c.drawLine(r.left, r.top + r.height() * k / 3, r.right, r.top + r.height() * k / 3, grid);
            }
            float L = dp(16);
            float[][] cs = {{r.left, r.top, 1, 1}, {r.right, r.top, -1, 1}, {r.left, r.bottom, 1, -1}, {r.right, r.bottom, -1, -1}};
            for (float[] q : cs) { c.drawLine(q[0], q[1], q[0] + q[2] * L, q[1], corner); c.drawLine(q[0], q[1], q[0], q[1] + q[3] * L, corner); }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!editing) return false;
            RectF b = box(), r = scr();
            float x = e.getX(), y = e.getY(), sl = dp(30);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    grab = 0;
                    if (Math.hypot(x - r.left, y - r.top) < sl) grab = 1;
                    else if (Math.hypot(x - r.right, y - r.top) < sl) grab = 2;
                    else if (Math.hypot(x - r.left, y - r.bottom) < sl) grab = 3;
                    else if (Math.hypot(x - r.right, y - r.bottom) < sl) grab = 4;
                    else if (r.contains(x, y)) grab = 5;
                    lx = x; ly = y;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (grab == 0) return true;
                    float W = b.width(), H = b.height(), min = dp(60);
                    float l = r.left - b.left, t = r.top - b.top, rr = r.right - b.left, bb = r.bottom - b.top;
                    float dx = x - lx, dy = y - ly; lx = x; ly = y;
                    if (grab == 5) {
                        float w = rr - l, h = bb - t;
                        l = Math.max(0, Math.min(W - w, l + dx)); t = Math.max(0, Math.min(H - h, t + dy)); rr = l + w; bb = t + h;
                    } else {
                        float px = x - b.left, py = y - b.top;
                        boolean left = grab == 1 || grab == 3, top = grab == 1 || grab == 2;
                        float ax = left ? rr : l, ay = top ? bb : t;           // 반대쪽 모서리는 고정
                        float nw = Math.max(min, Math.abs(Math.max(0, Math.min(W, px)) - ax));
                        float nh = Math.max(min, Math.abs(Math.max(0, Math.min(H, py)) - ay));
                        if (aspect > 0) {
                            if (nw / nh > aspect) nw = nh * aspect; else nh = nw / aspect;
                            float maxW = left ? ax : W - ax, maxH = top ? ay : H - ay;
                            if (nw > maxW) { nw = maxW; nh = nw / aspect; }
                            if (nh > maxH) { nh = maxH; nw = nh * aspect; }
                        } else {
                            nw = Math.min(nw, left ? ax : W - ax); nh = Math.min(nh, top ? ay : H - ay);
                        }
                        l = left ? ax - nw : ax; rr = l + nw; t = top ? ay - nh : ay; bb = t + nh;
                    }
                    crop.set(l / W, t / H, rr / W, bb / H);
                    invalidate();
                    return true;
                }
                default: grab = 0; return true;
            }
        }
    }

    // ================================================================ 버튼 그림
    static class PlayButton extends View {
        private boolean playing = false;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PlayButton(Context c) { super(c); p.setColor(Color.WHITE); }
        void setPlaying(boolean v) { playing = v; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), s = Math.min(w, h) * 0.36f, cx = w / 2, cy = h / 2;
            if (playing) {
                c.drawRoundRect(new RectF(cx - s * 0.75f, cy - s, cx - s * 0.2f, cy + s), s * 0.15f, s * 0.15f, p);
                c.drawRoundRect(new RectF(cx + s * 0.2f, cy - s, cx + s * 0.75f, cy + s), s * 0.15f, s * 0.15f, p);
            } else {
                Path t = new Path(); t.moveTo(cx - s * 0.6f, cy - s); t.lineTo(cx + s, cy); t.lineTo(cx - s * 0.6f, cy + s); t.close();
                c.drawPath(t, p);
            }
        }
    }

    static class ToolButton extends View {
        static final int UNDO = 0, REDO = 1, SPLIT = 2, TRASH = 3, FRONT = 4, BACK = 5, CROP = 6;
        private final int kind; private final String text;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        ToolButton(Context c, int kind, String text) {
            super(c); this.kind = kind; this.text = text;
            float d = c.getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            t.setTextSize(11.5f * d); t.setTextAlign(Paint.Align.CENTER);
        }
        @Override protected void onDraw(Canvas c) {
            int col = isEnabled() ? Color.WHITE : 0xFF5A5A5A;
            p.setColor(col); t.setColor(isEnabled() ? 0xFFD8D8D8 : 0xFF5A5A5A);
            float w = getWidth(), h = getHeight();
            float d = getResources().getDisplayMetrics().density;
            float cx = w / 2, cy = text == null ? h / 2 : h * 0.38f, s = 9 * d;
            Path path = new Path();
            switch (kind) {
                case UNDO: case REDO: {
                    float dir = kind == UNDO ? -1 : 1;
                    RectF o = new RectF(cx - s, cy - s * 0.7f, cx + s, cy + s * 0.9f);
                    path.addArc(o, kind == UNDO ? 200 : -20, kind == UNDO ? 230 : -230);
                    c.drawPath(path, p);
                    float ax = cx + dir * s * 0.95f, ay = cy - s * 0.2f;
                    c.drawLine(ax, ay, ax - dir * s * 0.55f, ay - s * 0.35f, p);
                    c.drawLine(ax, ay, ax + dir * s * 0.05f, ay - s * 0.75f, p);
                    break;
                }
                case SPLIT:
                    c.drawRoundRect(new RectF(cx - s * 1.2f, cy - s * 0.7f, cx - s * 0.25f, cy + s * 0.7f), 2 * d, 2 * d, p);
                    c.drawRoundRect(new RectF(cx + s * 0.25f, cy - s * 0.7f, cx + s * 1.2f, cy + s * 0.7f), 2 * d, 2 * d, p);
                    c.drawLine(cx, cy - s * 1.1f, cx, cy + s * 1.1f, p);
                    break;
                case TRASH:
                    c.drawLine(cx - s, cy - s * 0.6f, cx + s, cy - s * 0.6f, p);
                    c.drawLine(cx - s * 0.35f, cy - s, cx + s * 0.35f, cy - s, p);
                    path.moveTo(cx - s * 0.75f, cy - s * 0.6f); path.lineTo(cx - s * 0.6f, cy + s); path.lineTo(cx + s * 0.6f, cy + s); path.lineTo(cx + s * 0.75f, cy - s * 0.6f);
                    c.drawPath(path, p);
                    break;
                case CROP:
                    c.drawLine(cx - s * 0.6f, cy - s * 1.2f, cx - s * 0.6f, cy + s * 0.6f, p);
                    c.drawLine(cx - s * 0.6f, cy + s * 0.6f, cx + s * 1.2f, cy + s * 0.6f, p);
                    c.drawLine(cx - s * 1.2f, cy - s * 0.6f, cx + s * 0.6f, cy - s * 0.6f, p);
                    c.drawLine(cx + s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 1.2f, p);
                    break;
                case FRONT: case BACK: {
                    float dir = kind == FRONT ? -1 : 1;
                    c.drawLine(cx, cy - s, cx, cy + s, p);
                    c.drawRoundRect(new RectF(dir < 0 ? cx - s * 1.3f : cx + s * 0.3f, cy - s * 0.6f, dir < 0 ? cx - s * 0.3f : cx + s * 1.3f, cy + s * 0.6f), 2 * d, 2 * d, p);
                    float lx1 = dir < 0 ? cx - s * 1.3f : cx + s * 0.3f, lx2 = dir < 0 ? cx - s * 0.3f : cx + s * 1.3f;
                    c.drawLine(lx1, cy - s * 0.6f, lx2, cy + s * 0.6f, p);
                    break;
                }
            }
            if (text != null) c.drawText(text, cx, h * 0.82f, t);
        }
    }
}
