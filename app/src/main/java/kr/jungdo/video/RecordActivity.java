/*
  © 2026 유종호 (용인대 정도 태권도 2관). All rights reserved.
  심사 영상 촬영 화면 — 앱 안에서 직접 찍어요 (노래를 같이 틀 수 있게)
  · 녹화를 누르면 고른 노래도 같이 시작 (블루투스 스피커로 나가요)
  · 다 찍고 [완료 · 저장]을 눌러야만 저장 · 취소 · 뒤로 가기 · 화면 꺼짐은 저장 안 함
  · 여러 명(2~4명) 같이 찍기: 아이마다 칸(이름 표시)을 끌어서 옮기고 모서리로 크기 조절 → 저장할 때 칸마다 따로 잘라서 저장
*/
package kr.jungdo.video;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.camera.core.AspectRatio;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;

import java.io.File;
import java.util.Locale;

public class RecordActivity extends ComponentActivity {
    public static final String EX_PATH = "path", EX_NAME = "name", EX_MODE = "mode", EX_SONG = "song", EX_SONGNAME = "songName", EX_NAMES = "names", EX_RECTS = "rects", EX_IMPORT = "import", EX_JUDGE = "judge", EX_MISS = "miss", EX_SONGOFS = "songOfs";

    private PreviewView preview;
    private TextView title, timer, songBtn, recBtn, flipBtn, hint;
    private LinearLayout doneBar;
    private VideoCapture<Recorder> videoCapture;
    private Recording recording;
    private ProcessCameraProvider provider;
    private boolean back = true, discard = false, hasClip = false, songOn = true;
    private File out;
    private String songUri, songName;
    private MediaPlayer player;
    private AudioManager am;
    private AudioFocusRequest focusReq;
    private long startMs;
    // 12/7 노래가 끝나기 전에 멈추면 (아이가 틀려서 멈춘 것) 자동으로 지우고 다시 찍기 · 5초 안에 되살리기
    private long trimS2 = 0, trimE2 = 0, songDurMs = 0;
    private boolean midStop = false;
    private File prevOut;
    private String[] names = new String[0];
    private Grid grid;
    private String importUri;
    private String modeKey = "tkd";        // tkd 태권도 · jump 줄넘기 (칸 위치는 심사 종류별로 따로 기억)
    private boolean gridRestored = false;
    private RopeJudge judge;
    private TextView judgePill;
    private final java.util.concurrent.ExecutorService anEx = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (recording == null) return;
            long s = (System.currentTimeMillis() - startMs) / 1000;
            timer.setText(String.format(Locale.KOREA, "● %02d:%02d", s / 60, s % 60));
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        Intent it = getIntent();
        out = new File(it.getStringExtra(EX_PATH));
        songUri = it.getStringExtra(EX_SONG);
        songName = it.getStringExtra(EX_SONGNAME);
        modeKey = it.getStringExtra(EX_MODE) == null ? "tkd" : it.getStringExtra(EX_MODE);
        trimS2 = it.getLongExtra("trimS", 0); trimE2 = it.getLongExtra("trimE", 0);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        try { JSONArray a = new JSONArray(it.getStringExtra(EX_NAMES) == null ? "[]" : it.getStringExtra(EX_NAMES));
            importUri = it.getStringExtra(EX_IMPORT);
            if (a.length() > (importUri != null ? 0 : 1)) { names = new String[Math.min(4, a.length())]; for (int k = 0; k < names.length; k++) names[k] = a.getString(k); } } catch (Exception ignored) {}
        // 12/4 한 명 찍을 때도 칸 (아이 둘레만 잘라서 저장) — 칸을 화면 가득 두면 자르지 않고 그대로
        if (importUri == null && names.length == 0 && it.getStringExtra(EX_NAME) != null && !it.getStringExtra(EX_NAME).isEmpty()) names = new String[]{it.getStringExtra(EX_NAME)};
        if (importUri != null) {
            buildImportUi(it.getStringExtra(EX_MODE));
            getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) { @Override public void handleOnBackPressed() { setResult(RESULT_CANCELED); finish(); } });
            return;
        }
        if (it.getBooleanExtra(EX_JUDGE, false)) {
            final int kn = Math.max(1, names.length);
            judge = new RopeJudge(kn, () -> grid != null ? grid.rectsArr(!back) : new float[][]{{0, 0, 1, 1}}, (m, j) -> {
                final String slow = judge != null && judge.fps > 0 && judge.fps < 12 ? " · 폰이 느려요(" + judge.fps + ")" : "";
                if (grid != null) { for (int k = 0; k < kn && k < grid.extra.length; k++) grid.extra[k] = "걸림 " + m[k] + " · " + j[k] + "개" + slow; grid.invalidate(); }
                if (judgePill != null && grid == null) judgePill.setText("실시간 판정 · 걸림 " + m[0] + "번 · " + j[0] + "개" + slow);
            });
        }
        buildUi(it.getStringExtra(EX_NAME), it.getStringExtra(EX_MODE));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { askCancel(); }
        });
        String[] need = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};
        boolean ok = true;
        for (String p : need) if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) startCamera(); else requestPermissions(need, 7);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        boolean ok = res.length > 0;
        for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (ok) startCamera();
        else { Toast.makeText(this, "카메라 · 마이크 권한이 있어야 찍을 수 있어요", Toast.LENGTH_LONG).show(); cancelOut(); }
    }

    /* ---------------- 화면 ---------------- */
    private TextView pill(String t, int bg, float size) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextColor(Color.WHITE); v.setTextSize(size); v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER); v.setPadding(dp(16), dp(10), dp(16), dp(10));
        GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(14)); g.setStroke(dp(2), 0xFF0B1020);
        v.setBackground(g);
        return v;
    }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void buildUi(String name, String mode) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        if (names.length >= 1) preview.setScaleType(PreviewView.ScaleType.FIT_CENTER);   // 화면에 보이는 그대로 = 녹화되는 그대로 (칸 위치가 정확하게)
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        if (names.length >= 1) {
            grid = new Grid(this, names, savedGrid()); gridOri = orientKey();
            grid.onTouch = () -> hint.setVisibility(View.GONE);
            root.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(12), dp(12), dp(12), dp(12));
        title = pill(("jump".equals(mode) ? "줄넘기 심사 · " : "태권도 심사 · ") + (names.length > 1 ? names.length + "명 같이" : name), 0xCC14213D, 16);
        top.addView(title);
        View sp = new View(this); top.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
        timer = pill("대기", 0xCC14213D, 15);
        top.addView(timer);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        hint = pill(names.length == 1 ? (gridRestored ? "저장해 둔 칸 위치를 불러왔어요 · " : "") + "칸을 아이에게 맞추면 그 부분만 잘라서 저장돼요 · 끌어서 옮기고 점으로 크기 조절 · 화면 가득 두면 자르지 않아요" : names.length > 1 ? "왼쪽부터 " + android.text.TextUtils.join(", ", names) + " 순서예요. 서 있는 자리와 같은지 봐 주세요 · " + "폰을 가로로 돌려도 돼요 · 칸은 끌어서 옮기고 점으로 크기 조절 · 위아래는 모든 칸 같이" : "빨간 버튼을 누르면 녹화" + (songUri != null ? "와 노래가 같이 시작돼요" : "가 시작돼요"), 0x99000000, 13);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP); hl.topMargin = dp(70);
        root.addView(hint, hl);
        if (judge != null && grid == null) {
            judgePill = pill("실시간 판정 · 녹화하면 걸린 횟수를 세요", 0xCC8B55E0, 15);
            FrameLayout.LayoutParams jl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP); jl.topMargin = dp(118);
            root.addView(judgePill, jl);
        }

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL); bot.setGravity(Gravity.CENTER); bot.setPadding(dp(12), dp(12), dp(12), dp(22));
        songBtn = pill(songUri != null ? "노래 켬 · " + shorten(songName) : "노래 없음", songUri != null ? 0xFF8B55E0 : 0xFF55607A, 13);
        songBtn.setOnClickListener(v -> {
            if (songUri == null) { Toast.makeText(this, "촬영 목록 화면에서 노래를 먼저 골라 주세요", Toast.LENGTH_SHORT).show(); return; }
            if (recording != null) return;
            songOn = !songOn;
            songBtn.setText(songOn ? "노래 켬 · " + shorten(songName) : "노래 끔");
            ((GradientDrawable) songBtn.getBackground()).setColor(songOn ? 0xFF8B55E0 : 0xFF55607A);
        });
        recBtn = pill("녹화", 0xFFE24850, 20);
        recBtn.setPadding(dp(30), dp(16), dp(30), dp(16));
        recBtn.setOnClickListener(v -> { if (recording == null) startRec(); else stopRec(); });
        flipBtn = pill("카메라 전환", 0xFF55607A, 13);
        flipBtn.setOnClickListener(v -> { if (recording != null) return; back = !back; startCamera(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(8), 0, dp(8), 0);
        bot.addView(songBtn, lp); bot.addView(recBtn, lp); bot.addView(flipBtn, lp);
        if (grid != null) {
            TextView reset = pill("칸 다시 나누기", 0xFF55607A, 13);
            reset.setOnClickListener(v -> { if (recording == null) grid.reset(); });
            LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL); col.setGravity(Gravity.CENTER);
            bot.removeView(flipBtn); col.addView(flipBtn); LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(-2, -2); l2.topMargin = dp(6); col.addView(reset, l2);
            bot.addView(col, lp);
        }
        root.addView(bot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        doneBar = new LinearLayout(this);
        doneBar.setOrientation(LinearLayout.HORIZONTAL); doneBar.setGravity(Gravity.CENTER); doneBar.setPadding(dp(12), dp(12), dp(12), dp(22));
        doneBar.setBackgroundColor(0xDD0B1020);
        TextView ok = pill("완료 · 저장", 0xFF38B75C, 18), again = pill("다시 찍기", 0xFF3A8FE0, 15), cancel = pill("취소", 0xFF55607A, 15);
        ok.setOnClickListener(v -> finishOk());
        again.setOnClickListener(v -> { deleteOut(); hasClip = false; showDone(false); hint.setText("다시 찍어요 · 빨간 버튼을 누르세요"); hint.setVisibility(View.VISIBLE); });
        cancel.setOnClickListener(v -> askCancel());
        doneBar.addView(ok, lp); doneBar.addView(again, lp); doneBar.addView(cancel, lp);
        doneBar.setVisibility(View.GONE);
        root.addView(doneBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
    }
    private static String shorten(String s) { if (s == null) return ""; s = s.replaceAll("\\.[A-Za-z0-9]+$", ""); return s.length() > 12 ? s.substring(0, 12) + "…" : s; }
    private void showDone(boolean on) {
        doneBar.setVisibility(on ? View.VISIBLE : View.GONE);
        ((View) recBtn.getParent()).setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) timer.setText("다 찍었어요");
        else timer.setText("대기");
    }

    /* ---------------- 이미 찍은 영상 가져오기 ----------------
       영상을 보면서 ① 아이마다 칸(1~4) 잡기 ② 줄넘기 시작한 곳에서 [시작점] · 끝난 곳에서 [끝점]
       ③ [노래랑 같이 보기]로 노래가 맞는지 확인 → [완료 · 저장]하면 칸마다 잘라 아이별로 저장 (원래 소리는 빼고 노래만) */
    private android.widget.VideoView vv;
    private long durMs = 0, impStart = 0, impEnd = 0, trimS = 0;
    private boolean previewing = false;
    private TextView impInfo, playBtn;
    private android.widget.SeekBar impSb;
    private static String tfmt(long ms) { long s = ms / 1000; return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60) + "." + (ms % 1000) / 100; }
    private void buildImportUi(String mode) {
        trimS = getIntent().getLongExtra("trimS", 0);
        int vw = 16, vh = 9;
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try { r.setDataSource(this, Uri.parse(importUri));
            vw = Integer.parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            vh = Integer.parseInt(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String ro = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if (ro != null && (Integer.parseInt(ro) % 180) != 0) { int t = vw; vw = vh; vh = t; }
            durMs = Long.parseLong(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
        impEnd = durMs;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        vv = new android.widget.VideoView(this);
        root.addView(vv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        grid = new Grid(this, names, null);
        grid.aspect = vw / (float) Math.max(1, vh);
        { String sv = gridPrefs().getString(importGridKey(), null); if (sv != null) grid.load(sv); }
        root.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(12), dp(12), dp(12), dp(12));
        title = pill(("jump".equals(mode) ? "줄넘기 심사 · " : "태권도 심사 · ") + "가져온 영상 · " + names.length + "명", 0xCC14213D, 15);
        top.addView(title);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        hint = pill("① 칸 맞추기 ② 줄넘기 시작한 곳에서 [시작점] ③ [노래랑 같이 보기]로 확인", 0x99000000, 13);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP); hl.topMargin = dp(66);
        root.addView(hint, hl);
        grid.onTouch = () -> hint.setVisibility(View.GONE);

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.VERTICAL); bot.setPadding(dp(12), dp(6), dp(12), dp(16)); bot.setBackgroundColor(0xCC0B1020);
        impInfo = new TextView(this); impInfo.setTextColor(Color.WHITE); impInfo.setTextSize(13); impInfo.setGravity(Gravity.CENTER);
        bot.addView(impInfo);
        impSb = new android.widget.SeekBar(this); impSb.setMax(1000);
        bot.addView(impSb, new LinearLayout.LayoutParams(-1, dp(36)));
        LinearLayout r1 = new LinearLayout(this); r1.setGravity(Gravity.CENTER);
        TextView setS = pill("여기가 시작점", 0xFF3A8FE0, 14), setE = pill("여기가 끝점", 0xFF8B55E0, 14);
        playBtn = pill(songUri != null ? "▶ 노래랑 같이 보기" : "▶ 시작점부터 보기", 0xFF55607A, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(4), dp(4), dp(4), 0);
        r1.addView(setS, lp); r1.addView(playBtn, lp); r1.addView(setE, lp);
        bot.addView(r1);
        LinearLayout r2 = new LinearLayout(this); r2.setGravity(Gravity.CENTER);
        TextView ok = pill("완료 · " + names.length + "명 저장", 0xFF38B75C, 17), reset = pill("칸 다시 나누기", 0xFF55607A, 13), cancel = pill("취소", 0xFF55607A, 14);
        r2.addView(ok, lp); r2.addView(reset, lp); r2.addView(cancel, lp);
        bot.addView(r2);
        root.addView(bot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setContentView(root);
        paintImp();

        vv.setVideoURI(Uri.parse(importUri));
        vv.setOnPreparedListener(mp -> {
            mp.setVolume(0f, 0f);   // 원래 소리는 안 들려요 (저장할 때도 빼요)
            if (durMs <= 0) { durMs = mp.getDuration(); impEnd = durMs; paintImp(); }
            vv.start(); vv.postDelayed(() -> { if (!previewing) vv.pause(); }, 120);   // 첫 장면 보이게
        });
        vv.setOnCompletionListener(mp -> stopPreview());
        impSb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int pg, boolean u) { if (u && durMs > 0) { if (previewing) stopPreview(); vv.seekTo((int) (durMs * pg / 1000)); paintImp(); } }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        setS.setOnClickListener(v -> { impStart = vv.getCurrentPosition(); if (impEnd <= impStart) impEnd = durMs; paintImp(); Toast.makeText(this, "시작점 " + tfmt(impStart), Toast.LENGTH_SHORT).show(); });
        setE.setOnClickListener(v -> { long e = vv.getCurrentPosition(); if (e <= impStart + 1000) { Toast.makeText(this, "끝점은 시작점보다 뒤여야 해요", Toast.LENGTH_SHORT).show(); return; } impEnd = e; paintImp(); Toast.makeText(this, "끝점 " + tfmt(impEnd), Toast.LENGTH_SHORT).show(); });
        playBtn.setOnClickListener(v -> { if (previewing) stopPreview(); else startPreview(); });
        ok.setOnClickListener(v -> {
            stopPreview();
            gridPrefs().edit().putString(importGridKey(), grid.save()).apply();
            setResult(RESULT_OK, new Intent().putExtra(EX_RECTS, grid.videoRects(false)).putExtra("impStart", impStart).putExtra("impEnd", impEnd >= durMs - 200 ? 0 : impEnd));
            finish();
        });
        reset.setOnClickListener(v -> grid.reset());
        cancel.setOnClickListener(v -> { stopPreview(); setResult(RESULT_CANCELED); finish(); });
        h.post(impTick);
    }
    private final Runnable impTick = new Runnable() { @Override public void run() {
        if (vv == null) return;
        if (previewing && impEnd > 0 && vv.getCurrentPosition() >= impEnd) stopPreview();
        if (previewing && durMs > 0) impSb.setProgress((int) (vv.getCurrentPosition() * 1000L / durMs));
        if (previewing) paintImp();
        h.postDelayed(this, 150);
    } };
    private void paintImp() {
        if (impInfo == null) return;
        long cur = vv != null ? vv.getCurrentPosition() : 0;
        impInfo.setText("지금 " + tfmt(cur) + "   ·   시작점 " + tfmt(impStart) + "  →  끝점 " + tfmt(impEnd) + "   (" + tfmt(Math.max(0, impEnd - impStart)) + ")"
                + (songUri != null ? "\n시작점에 노래 " + tfmt(trimS) + " 부분이 붙어요 (전주 자른 곳)" : "\n노래 없이 저장돼요 (원래 소리는 빼요)"));
    }
    private void startPreview() {
        previewing = true; playBtn.setText("■ 멈춤");
        vv.seekTo((int) impStart); vv.start();
        if (songUri != null) { songOn = true; prepSong(); if (player != null && prepared) { try { am.requestAudioFocus(focusReq); player.seekTo((int) trimS); player.start(); } catch (Exception ignored) {} } }
    }
    private void stopPreview() {
        if (!previewing) return;
        previewing = false; if (playBtn != null) playBtn.setText(songUri != null ? "▶ 노래랑 같이 보기" : "▶ 시작점부터 보기");
        try { vv.pause(); } catch (Exception ignored) {}
        if (player != null) { try { player.pause(); } catch (Exception ignored) {} }
        paintImp();
    }

    /* ---------------- 카메라 ---------------- */
    private void startCamera() {
        final ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            try {
                provider = f.get();
                provider.unbindAll();
                @SuppressWarnings("deprecation") Preview pv = new Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_16_9).build();
                pv.setSurfaceProvider(preview.getSurfaceProvider());
                Recorder rec = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                        .build();
                videoCapture = VideoCapture.withOutput(rec);
                CameraSelector cs = back ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                boolean bound = false;
                if (judge != null) {
                    try {
                        ImageAnalysis an = new ImageAnalysis.Builder()
                                .setResolutionSelector(new androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                                        .setAspectRatioStrategy(androidx.camera.core.resolutionselector.AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                                        .setResolutionStrategy(new androidx.camera.core.resolutionselector.ResolutionStrategy(new android.util.Size(1280, 720),
                                                androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                                .build();
                        an.setAnalyzer(anEx, judge);
                        provider.bindToLifecycle(this, cs, pv, videoCapture, an);
                        bound = true;
                    } catch (Exception e2) {
                        provider.unbindAll();
                        Toast.makeText(this, "이 폰은 찍으면서 판정을 같이 못 해요 · 판정 없이 찍어요", Toast.LENGTH_LONG).show();
                        judge = null; if (judgePill != null) judgePill.setVisibility(View.GONE);
                    }
                }
                if (!bound) provider.bindToLifecycle(this, cs, pv, videoCapture);
                h.post(this::prepSong);
            } catch (Exception e) {
                Toast.makeText(this, "카메라를 열 수 없어요: " + e.getMessage(), Toast.LENGTH_LONG).show();
                cancelOut();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    @SuppressWarnings("MissingPermission")
    private void startRec() {
        if (videoCapture == null) return;
        deleteOut();
        discard = false;
        // 12/31 가로에서 반대쪽 가로로 뒤집으면 화면과 녹화 방향이 달라져서 칸이 좌우로 바뀔 수 있어요 → 찍기 직전에 맞춤
        try { android.view.Display dp0 = preview.getDisplay(); if (dp0 != null) videoCapture.setTargetRotation(dp0.getRotation()); } catch (Exception ignored) {}
        FileOutputOptions o = new FileOutputOptions.Builder(out).build();
        try {
            recording = videoCapture.getOutput().prepareRecording(this, o).withAudioEnabled()
                    .start(ContextCompat.getMainExecutor(this), ev -> {
                        if (ev instanceof VideoRecordEvent.Start) {
                            startMs = System.currentTimeMillis();
                            if (judge != null) judge.start();
                            h.post(tick);
                            startSong();
                        } else if (ev instanceof VideoRecordEvent.Finalize) {
                            VideoRecordEvent.Finalize fz = (VideoRecordEvent.Finalize) ev;
                            recording = null;
                            h.removeCallbacks(tick);
                            stopSong();
                            if (discard) { deleteOut(); return; }
                            if (fz.hasError() && fz.getError() != VideoRecordEvent.Finalize.ERROR_NONE && !out.exists()) {
                                Toast.makeText(this, "녹화가 저장되지 않았어요 (" + fz.getError() + ")", Toast.LENGTH_LONG).show();
                                showDone(false); return;
                            }
                            hasClip = out.exists() && out.length() > 0;
                            if (hasClip && midStop) { autoDiscard(); return; }
                            if (hasClip) { showDone(true); hint.setText("[완료 · 저장]을 눌러야 저장돼요"); hint.setVisibility(View.VISIBLE); }
                            else showDone(false);
                        }
                    });
            if (grid != null) { grid.locked = true; grid.invalidate(); }
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
            recBtn.setText("멈춤");
            ((GradientDrawable) recBtn.getBackground()).setColor(0xFF2A3044);
            flipBtn.setVisibility(View.INVISIBLE);
            hint.setVisibility(View.GONE);
        } catch (Exception e) {
            Toast.makeText(this, "녹화를 시작할 수 없어요: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
    /** 노래 한 번(앞·뒤 자르기 반영)이 다 나오기 전에 멈췄나 */
    private boolean stoppedEarly() {
        if (songUri == null || !songOn || songAt <= 0 || startMs <= 0) return false;
        long full = trimE2 > 0 ? trimS2 + trimE2 : songDurMs;
        if (full <= 3000) return false;
        return System.currentTimeMillis() - startMs < full - 2000;
    }
    private void stopRec() {
        midStop = recording != null && stoppedEarly();
        if (recording != null) recording.stop();
        if (judge != null) judge.stop();
        if (grid != null) { grid.locked = false; grid.invalidate(); }
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        recBtn.setText("녹화");
        ((GradientDrawable) recBtn.getBackground()).setColor(0xFFE24850);
        flipBtn.setVisibility(View.VISIBLE);
    }

    /* ---------------- 노래 (블루투스 스피커로도 나가요) ---------------- */
    /* 노래는 미리 준비해 두고 녹화가 시작되는 순간 바로 틀어요 · 실제로 틀어진 시각을 재서 저장할 때 영상과 맞춰요 */
    private long songAt = 0, prepMs = 0;
    private boolean prepared = false;
    private void prepSong() {
        if (songUri == null || !songOn || (player != null && prepared)) return;
        try {
            stopSong();
            player = new MediaPlayer();
            AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            player.setAudioAttributes(aa);
            focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(aa).build();
            if (songUri.startsWith("asset:")) {
                android.content.res.AssetFileDescriptor fd = getAssets().openFd(songUri.substring(6));
                player.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                fd.close();
            } else player.setDataSource(this, Uri.parse(songUri));
            player.setLooping(true);
            long t0 = System.currentTimeMillis();
            player.prepare();
            prepMs = System.currentTimeMillis() - t0;
            try { songDurMs = player.getDuration(); } catch (Exception ignored) {}
            prepared = true;
        } catch (Exception e) {
            prepared = false;
            Toast.makeText(this, "노래를 틀 수 없어요: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
    private void startSong() {
        songAt = 0;
        if (songUri == null || !songOn) return;
        prepSong();
        if (player == null || !prepared) return;
        try { am.requestAudioFocus(focusReq); player.seekTo(0); player.start(); songAt = System.currentTimeMillis(); } catch (Exception ignored) {}
    }
    /** 노래가 영상보다 몇 ms 늦게 들렸는지 (틀기까지 걸린 시간 + 스피커 지연, 블루투스는 더 늦어요) */
    private long songOffset() {
        if (songAt <= 0 || startMs <= 0) return 0;
        long lat = 60;
        try { for (android.media.AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) { int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 26 /* BLE 스피커 */ || t == 27) { lat = 250; break; } } } catch (Exception ignored) {}
        return Math.max(0, Math.min(3000, songAt - startMs + lat));
    }
    /** 예전 버전(녹화 누른 뒤에 노래를 열던 때)에 노래가 늦게 들렸던 시간 추정: 노래 여는 시간 + 틀기 + 스피커 지연 */
    private long oldOffset() {
        long lat = songOffset() - Math.max(0, songAt - startMs);
        return Math.max(0, Math.min(3000, prepMs + 60 + Math.max(60, lat)));
    }
    private void stopSong() {
        prepared = false;
        if (player != null) { try { player.stop(); } catch (Exception ignored) {} player.release(); player = null; }
        if (focusReq != null) { am.abandonAudioFocusRequest(focusReq); focusReq = null; }
    }

    /* 중간에 멈춘 영상: 바로 지우지 않고 5초 동안 되살릴 수 있게 옆에 두었다가 지워요 */
    private void autoDiscard() {
        midStop = false; hasClip = false;
        prevOut = new File(out.getAbsolutePath() + ".prev");
        if (prevOut.exists()) prevOut.delete();
        if (!out.renameTo(prevOut)) { deleteOut(); prevOut = null; }
        showDone(false);
        hint.setText("노래가 끝나기 전에 멈춰서 이 영상은 지웠어요 · 다시 찍어요\n(5초 안에 여기를 누르면 되살려요)");
        hint.setVisibility(View.VISIBLE);
        hint.setOnClickListener(v -> {
            if (prevOut == null || !prevOut.exists()) return;
            deleteOut(); prevOut.renameTo(out); prevOut = null; hint.setOnClickListener(null);
            hasClip = out.exists() && out.length() > 0;
            if (hasClip) { showDone(true); hint.setText("되살렸어요 · [완료 · 저장]을 눌러야 저장돼요"); }
        });
        final File p = prevOut;
        h.postDelayed(() -> { if (p != null && p.exists()) p.delete(); if (prevOut == p) { prevOut = null; hint.setOnClickListener(null); hint.setText("빨간 버튼을 누르면 다시 녹화돼요"); } }, 5000);
    }

    /* ---------------- 끝내기 ---------------- */
    private void deleteOut() { if (out != null && out.exists()) out.delete(); }
    private void finishOk() {
        if (!hasClip) return;
        Intent r = new Intent().putExtra(EX_PATH, out.getAbsolutePath()).putExtra(EX_SONG, songUri != null && songOn ? songUri : "");
        if (judge != null) r.putExtra(EX_MISS, judge.json());
        r.putExtra(EX_SONGOFS, songOffset());
        if (songAt > 0) r.putExtra("oldOfs", oldOffset());
        if (grid != null) { r.putExtra(EX_RECTS, grid.videoRects(!back)); gridPrefs().edit().putString(gridKey(), grid.save()).putString(gridKeyMode(), grid.save()).apply(); }
        setResult(RESULT_OK, r);
        finish();
    }
    private void cancelOut() {
        discard = true;
        if (recording != null) recording.stop();
        stopSong();
        deleteOut();
        setResult(RESULT_CANCELED);
        finish();
    }
    private void askCancel() {
        if (recording == null && !hasClip) { cancelOut(); return; }
        new AlertDialog.Builder(this).setMessage("촬영을 취소할까요?\n찍은 영상은 저장되지 않아요.")
                .setPositiveButton("취소하기", (d, w) -> cancelOut())
                .setNegativeButton("계속 찍기", null).show();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 찍는 도중 다른 앱으로 나가거나 화면이 꺼지면 → 그 영상은 버려요
        if (recording != null) {
            discard = true; recording.stop(); recording = null; stopSong(); deleteOut();
            hasClip = false;
            h.post(() -> { if (grid != null) { grid.locked = false; grid.invalidate(); } setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR); showDone(false); recBtn.setText("녹화"); ((GradientDrawable) recBtn.getBackground()).setColor(0xFFE24850); flipBtn.setVisibility(View.VISIBLE);
                hint.setText("화면을 벗어나서 녹화를 취소했어요 · 다시 찍어요"); hint.setVisibility(View.VISIBLE); });
        }
    }
    private String gridOri = ""; private final java.util.HashMap<String, String> gridNow = new java.util.HashMap<>();
    private SharedPreferences gridPrefs() { return getSharedPreferences("grid", MODE_PRIVATE); }

    /* ---------------- 여러 명 칸 (끌어서 옮기기 · 모서리로 크기 조절) ---------------- */
    private String orientKey() { return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? "L" : "P"; }
    /** 이 아이들(이름 · 선 순서)·심사 종류·가로/세로 그대로의 칸 위치 — 같은 아이들이 다시 찍으면 그대로 불러와요 */
    private String gridKey() { return "g|" + modeKey + "|" + orientKey() + "|" + android.text.TextUtils.join(",", names); }
    /** 이름 조합이 처음일 때 시작점: 그 심사 종류에서 같은 인원수로 마지막에 쓴 칸 위치 */
    private String gridKeyMode() { return "g|" + modeKey + "|" + orientKey() + "|#" + names.length; }
    /** (예전 버전) 인원수만으로 저장하던 칸 위치 */
    private String gridKeyOld() { return "g" + names.length + orientKey(); }
    private String savedGrid() {
        SharedPreferences p = gridPrefs();
        String v = p.getString(gridKey(), null);
        gridRestored = v != null;
        if (v == null) v = p.getString(gridKeyMode(), null);
        if (v == null) v = p.getString(gridKeyOld(), null);
        return v;
    }
    /** 찍어 둔 영상 가져오기 화면의 칸 위치 (영상 크기 기준이라 촬영 화면과 따로) */
    private String importGridKey() { return "gi|" + modeKey + "|" + android.text.TextUtils.join(",", names); }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        // 폰을 돌리면 화면도 같이 돌고, 카메라를 다시 연결해서 영상 방향을 맞춰요 (칸은 가로·세로 따로 기억)
        if (importUri != null) { if (grid != null) grid.invalidate(); return; }
        if (recording == null && !hasClip) {
            startCamera();
            // 12/31 폰을 기울였다 돌아와도 방금 맞춘 칸이 그대로 (예전엔 저장해 둔 칸으로 되돌아가서 자리가 바뀌었어요)
            if (grid != null) { String now = orientKey(); if (!now.equals(gridOri)) { gridNow.put(gridOri, grid.save()); gridOri = now; String s = gridNow.get(now);
                if (s == null || !grid.load(s)) { if (grid.load(savedGrid())) grid.inOrder(); else grid.reset(); } } }
        }
    }

    /* ---------------- 여러 명 칸 ----------------
       · 칸은 세로로 길게 나란히 (아이들이 옆으로 나란히 서요)
       · 칸 가운데를 끌면: 그 칸은 옆으로, 위아래는 4칸이 한꺼번에 움직여요
       · 왼쪽 위 점: 그 칸 왼쪽 끝 + 모든 칸 위쪽 / 오른쪽 아래 점: 그 칸 오른쪽 끝 + 모든 칸 아래쪽 */
    static class Grid extends View {
        static final int[] COL = {0xFFE24850, 0xFF3A8FE0, 0xFF38B75C, 0xFFF2B233};
        final String[] names; final float[][] r; final RectF box = new RectF(); final float d;
        float top = 0.10f, bot = 0.80f, aspect = 0;   // aspect: 가져온 영상 가로/세로 (0이면 카메라 16:9)
        boolean locked = false; int drag = -1, mode = 0; float lx, ly;
        Runnable onTouch;
        String[] extra;
        float[][] rectsArr(boolean mirror) {
            float[][] o = new float[r.length][];
            for (int i = 0; i < r.length; i++) { float x0 = mirror ? 1 - r[i][1] : r[i][0], x1 = mirror ? 1 - r[i][0] : r[i][1]; o[i] = new float[]{x0, top, x1, bot}; }
            return o;
        }
        final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), tx = new Paint(Paint.ANTI_ALIAS_FLAG), shade = new Paint();
        Grid(android.content.Context c, String[] names, String saved) {
            super(c); this.names = names; d = c.getResources().getDisplayMetrics().density;
            r = new float[names.length][2];
            extra = new String[names.length];
            st.setStyle(Paint.Style.STROKE); st.setStrokeWidth(3 * d);
            tx.setColor(Color.WHITE); tx.setTypeface(Typeface.DEFAULT_BOLD);
            shade.setColor(0x55000000);
            if (!load(saved)) reset(); else inOrder();
        }
        /** 12/31 저장해 둔 칸은 늘 왼쪽부터 이름 순서대로. 지난번에 칸을 엇갈려 놓은 것이 남아서 이름과 자리가 뒤바뀌던 것 */
        void inOrder() { java.util.Arrays.sort(r, (a, b) -> Float.compare(a[0] + a[1], b[0] + b[1])); invalidate(); }
        boolean ordered() { for (int i = 1; i < r.length; i++) if (r[i][0] + r[i][1] < r[i - 1][0] + r[i - 1][1]) return false; return true; }
        void reset() {
            int n = names.length; float g = 0.012f, w = (1f - g * (n + 1)) / n;
            for (int i = 0; i < n; i++) { r[i][0] = g + i * (w + g); r[i][1] = r[i][0] + w; }
            top = 0.10f; bot = 0.80f;
            if (n == 1) { r[0][0] = 0f; r[0][1] = 1f; top = 0f; bot = 1f; }
            invalidate();
        }
        boolean load(String s) {
            if (s == null) return false;
            try { String[] p = s.split(";"); if (p.length != r.length + 1) return false;
                String[] tb = p[0].split(","); top = Float.parseFloat(tb[0]); bot = Float.parseFloat(tb[1]);
                for (int i = 0; i < r.length; i++) { String[] q = p[i + 1].split(","); r[i][0] = Float.parseFloat(q[0]); r[i][1] = Float.parseFloat(q[1]); }
                invalidate(); return true; } catch (Exception e) { return false; }
        }
        String save() { StringBuilder b = new StringBuilder().append(top).append(',').append(bot); for (float[] q : r) b.append(';').append(q[0]).append(',').append(q[1]); return b.toString(); }
        /** 녹화된 영상 기준 칸 위치 (0~1). 앞 카메라는 화면이 거울처럼 보여서 좌우를 뒤집어요 */
        String videoRects(boolean mirror) {
            JSONArray a = new JSONArray();
            try { for (float[] q : r) { JSONArray o = new JSONArray(); float x0 = mirror ? 1 - q[1] : q[0], x1 = mirror ? 1 - q[0] : q[1];
                o.put((double) x0).put((double) top).put((double) x1).put((double) bot); a.put(o); } } catch (Exception ignored) {}
            return a.toString();
        }
        private void calc() {
            float vw = getWidth(), vh = getHeight(); if (vw <= 0 || vh <= 0) return;
            float ar = aspect > 0 ? aspect : vw < vh ? 9f / 16f : 16f / 9f, cw, ch;
            if (vw / vh > ar) { ch = vh; cw = vh * ar; } else { cw = vw; ch = vw / ar; }
            box.set((vw - cw) / 2, (vh - ch) / 2, (vw + cw) / 2, (vh + ch) / 2);
        }
        private RectF px(int i) { return new RectF(box.left + r[i][0] * box.width(), box.top + top * box.height(), box.left + r[i][1] * box.width(), box.top + bot * box.height()); }
        @Override protected void onDraw(Canvas c) {
            calc();
            // 칸 밖(잘려 나가는 부분)은 살짝 어둡게
            float yt = box.top + top * box.height(), yb = box.top + bot * box.height();
            c.drawRect(box.left, box.top, box.right, yt, shade); c.drawRect(box.left, yb, box.right, box.bottom, shade);
            for (int i = 0; i < r.length; i++) {
                RectF p = px(i); int col = COL[i % COL.length];
                st.setColor(col); c.drawRect(p, st);
                // 이름: 칸 너비에 맞게 글자 크기를 줄여요
                String t = (i + 1) + " " + names[i];
                if (extra[i] != null) {   // 실시간 판정: 칸 아래쪽에 걸림 · 개수
                    float es = 15 * d; tx.setTextSize(es);
                    float ew = tx.measureText(extra[i]); while (ew > p.width() - 8 * d && es > 9 * d) { es -= d; tx.setTextSize(es); ew = tx.measureText(extra[i]); }
                    float eh = es * 1.6f;
                    fill.setColor(0xCC0B1020); c.drawRoundRect(new RectF(p.left + 2 * d, p.bottom - eh - 4 * d, p.left + ew + 12 * d, p.bottom - 4 * d), 5 * d, 5 * d, fill);
                    c.drawText(extra[i], p.left + 7 * d, p.bottom - 4 * d - eh / 2 - (tx.descent() + tx.ascent()) / 2, tx);
                }
                float ts = 16 * d; tx.setTextSize(ts);
                float maxW = p.width() - 10 * d;
                while (tx.measureText(t) > maxW && ts > 10 * d) { ts -= d; tx.setTextSize(ts); }
                while (tx.measureText(t) > maxW && t.length() > 3) t = t.substring(0, t.length() - 2) + "…";
                float ph = ts * 1.6f;
                fill.setColor(col); c.drawRoundRect(new RectF(p.left, p.top, p.left + tx.measureText(t) + 10 * d, p.top + ph), 5 * d, 5 * d, fill);
                c.drawText(t, p.left + 5 * d, p.top + ph / 2 - (tx.descent() + tx.ascent()) / 2, tx);
                if (!locked) {
                    fill.setColor(col); c.drawCircle(p.left, p.top, 10 * d, fill); c.drawCircle(p.right, p.bottom, 10 * d, fill);
                    fill.setColor(Color.WHITE); c.drawCircle(p.left, p.top, 4 * d, fill); c.drawCircle(p.right, p.bottom, 4 * d, fill);
                }
            }
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (locked) return false;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    calc(); drag = -1;
                    for (int i = r.length - 1; i >= 0 && drag < 0; i--) { RectF p = px(i);
                        if (Math.hypot(x - p.right, y - p.bottom) < 30 * d) { drag = i; mode = 2; }
                        else if (Math.hypot(x - p.left, y - p.top) < 30 * d) { drag = i; mode = 1; } }
                    for (int i = r.length - 1; i >= 0 && drag < 0; i--) { if (px(i).contains(x, y)) { drag = i; mode = 0; } }
                    lx = x; ly = y; if (drag >= 0 && onTouch != null) onTouch.run(); return drag >= 0;
                case MotionEvent.ACTION_MOVE:
                    if (drag < 0 || box.width() <= 0) return false;
                    float dx = (x - lx) / box.width(), dy = (y - ly) / box.height(); lx = x; ly = y;
                    float[] q = r[drag];
                    if (mode == 0) {           // 옮기기: 이 칸은 옆으로, 위아래는 모든 칸 같이
                        float w = q[1] - q[0]; q[0] = Math.max(0f, Math.min(1f - w, q[0] + dx)); q[1] = q[0] + w;
                        float hh = bot - top; top = Math.max(0f, Math.min(1f - hh, top + dy)); bot = top + hh;
                    } else if (mode == 1) {    // 왼쪽 위 점
                        q[0] = Math.max(0f, Math.min(q[1] - 0.06f, q[0] + dx)); top = Math.max(0f, Math.min(bot - 0.1f, top + dy));
                    } else {                   // 오른쪽 아래 점
                        q[1] = Math.min(1f, Math.max(q[0] + 0.06f, q[1] + dx)); bot = Math.min(1f, Math.max(top + 0.1f, bot + dy));
                    }
                    invalidate(); return true;
                default: drag = -1; return true;
            }
        }
    }

    @Override
    protected void onDestroy() { super.onDestroy(); vv = null; if (judge != null) judge.close(); anEx.shutdown(); stopSong(); h.removeCallbacksAndMessages(null); }
}
