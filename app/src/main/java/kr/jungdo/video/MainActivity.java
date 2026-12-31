package kr.jungdo.video;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Size;
import android.Manifest;
import android.os.Build;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;
import android.provider.OpenableColumns;

import androidx.core.content.FileProvider;
import androidx.media3.common.MediaItem;
import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.common.Effect;
import androidx.media3.effect.BitmapOverlay;
import androidx.media3.effect.Crop;
import androidx.media3.effect.Presentation;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.OverlaySettings;
import androidx.media3.effect.TextureOverlay;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import com.google.android.gms.tasks.Tasks;
import com.google.common.collect.ImmutableList;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_VIDEO = 1;
    private static final int REQ_PICK = 2;
    private static final int REQ_MEDIA = 3;
    private static final int REQ_FILE = 4;
    private static final int REQ_SONG = 5;
    private static final int REQ_IMPORT_PICK = 6;
    private static final int REQ_IMPORT = 7;
    private static final int REQ_RESYNC = 8;
    private static final int REQ_TRASH = 9;
    private static final int REQ_OWN = 61;
    private static final int REQ_CLIP = 10;   // 12/8 자르기 화면   // 12/7 보관함에서 고른 영상 휴지통으로
    private android.webkit.ValueCallback<Uri[]> fileCb;
    private static final String KAKAO = "com.kakao.talk";

    // 카톡 보내기용으로 보여준 영상들 (id -> uri, 종류)
    private final Map<String, Uri> shareUris = new HashMap<>();
    private final Map<String, String> shareMime = new HashMap<>();
    private static final String ROOT = "정도태권도2관";

    private WebView web;
    private SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService lister = Executors.newSingleThreadExecutor(); // 카톡 보내기 목록 읽기 (저장 작업과 따로)
    private FaceDetector detector;

    // 분류용으로 가져온 영상들 (id -> uri)
    private final Map<String, Uri> picked = new HashMap<>();
    private final Map<String, Long> pickedDate = new HashMap<>();
    private int pickSeq = 0;

    // 날짜를 넣어서 저장하는 작업 줄 (한 번에 하나씩)
    private static class Job {
        Uri src; File temp; String name; long dateMs; String id; boolean replace;
        String kind = "수업"; // 12/7 저장 폴더 종류: 태권도 · 줄넘기 · 수업(분류로 가져온 영상)
        Follow fol; int folI;   // 12/29 칸이 아이를 따라가기 (같이 찍은 아이들이 결과를 나눠 써요)
        float[] crop;   // 여러 명 같이 찍기: 이 아이 칸 (0~1, 왼쪽·위·오른쪽·아래)
        String song;    // 원래 소리를 끄면 이 노래만 들어가요
        long songOfs;   // 찍을 때 노래가 영상보다 늦게 시작한 시간(ms) → 저장할 때 영상 앞부분을 그만큼 잘라 맞춰요
        int tries = 0;  // 12/31 칸 자르기가 실패하면 다시 해 보는 횟수
        int miss = -1, jumps = 0;   // 줄넘기 실시간 판정 (걸린 횟수 · 뛴 횟수)
        long vStart = -1, vEnd = 0; // 가져온 영상: 원장님이 고른 시작점 · 끝점 (ms)
        long[] missT, jumpT;        // 언제 걸렸는지 · 언제 뛰었는지 (영상 시작부터 ms) → 영상에 숫자로 넣어요
    }
    private static class Follow { Uri src; long from; boolean keep, done; float[][] crops; PersonTrack.Path[] res; }
    private boolean followOn() { return "tkd".equals(cfg().getString("mode", "tkd")) && cfg().getBoolean("follow2", false); }
    private Follow newFollow(Uri src, List<Job> l, long from, boolean keep) {
        if (!followOn()) return null;
        Follow f = new Follow(); f.src = src; f.from = from; f.keep = keep; f.crops = new float[l.size()][];
        for (int k = 0; k < l.size(); k++) { if (l.get(k).crop == null) return null; f.crops[k] = l.get(k).crop; }
        for (int k = 0; k < l.size(); k++) { l.get(k).fol = f; l.get(k).folI = k; }
        return f;
    }
    /** 영상 전체에서 아이들을 찾아 칸마다 길을 만들어 둠. 안 되면 멈춘 칸 그대로 */
    private void runFollow(Follow f) {
        com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker pl = null;
        keepAwake(true);
        try {
            if (f.keep) try (InputStream in = getContentResolver().openInputStream(f.src)) {   // 잘못 따라갔을 때 다시 나눌 수 있게 원본 전체도 갤러리에 남겨요
                ContentValues v = new ContentValues(); v.put(MediaStore.Video.Media.DISPLAY_NAME, "jd_group_" + System.currentTimeMillis() + ".mp4"); v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/같이찍은원본");
                Uri o = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                try (OutputStream os = getContentResolver().openOutputStream(o)) { byte[] b = new byte[1 << 18]; int n; while ((n = in.read(b)) > 0) os.write(b, 0, n); }
            } catch (Exception e) { toast("원본 남기기 실패: " + e.getMessage()); }
            long dur = 0; int w = 16, h = 9, rot = 0; MediaMetadataRetriever r = new MediaMetadataRetriever();
            try { r.setDataSource(this, f.src); dur = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                w = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 16); h = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 9); rot = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
            } finally { try { r.release(); } catch (Exception ignored) {} }
            pl = AutoEdit.pose(this);
            if (pl != null) {
                List<PersonTrack.Det[]> fr = AutoEdit.scan(this, f.src, pl, dur, new AutoEdit.Prog() {
                    @Override public void step(int pct) { js("window.vaultBar&&vaultBar(" + JSONObject.quote("아이를 따라가는 화면 만드는 중 " + pct + "%") + ")"); }
                    @Override public boolean stopped() { return false; }
                });
                f.res = PersonTrack.group(fr, AutoEdit.FPS, rot % 180 == 0 ? w / (float) h : h / (float) w, f.crops, (int) (f.from / 1000.0 * AutoEdit.FPS));
            }
        } catch (Throwable e) { f.res = null; }
        finally { if (pl != null) try { pl.close(); } catch (Exception ignored) {} keepAwake(false); js("window.vaultBar&&vaultBar('')"); f.done = true; }
        int ok = 0; if (f.res != null) for (PersonTrack.Path p : f.res) if (p != null) ok++;
        toast(ok == f.crops.length ? "아이를 따라가며 저장해요" : ok == 0 ? "아이를 못 따라가서 처음 칸대로 저장해요" : f.crops.length + "명 중 " + ok + "명은 따라가고, 나머지는 처음 칸대로 저장해요");
    }
    private final ArrayDeque<Job> jobs = new ArrayDeque<>();
    private boolean working = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("pending", MODE_PRIVATE);

        detector = FaceDetection.getClient(new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setMinFaceSize(0.06f)
                .build());

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // 12/29 두 묶음을 하나로: 화면이 어느 이름으로 불러도 다 되게 (자동 편집기 연결 단추가 폰에서만 안 보이던 원인)
        Bridge bridge = new Bridge();
        web.addJavascriptInterface(bridge, "Android");
        web.addJavascriptInterface(bridge, "Kakao");
        web.setWebChromeClient(new WebChromeClient() {
            // 화면의 <input type=file> (형제명단 엑셀 올리기 등) → 파일 고르기 창
            @Override
            public boolean onShowFileChooser(WebView v, android.webkit.ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    startActivityForResult(Intent.createChooser(i, "파일 고르기"), REQ_FILE);
                } catch (Exception e) { fileCb = null; cb.onReceiveValue(null); return false; }
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("확인", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { result.confirm(); }
                        })
                        .setNegativeButton("취소", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { result.cancel(); }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { result.cancel(); }
                        })
                        .show();
                return true;
            }
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("확인", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) { result.confirm(); }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override public void onCancel(DialogInterface d) { result.cancel(); }
                        })
                        .show();
                return true;
            }
        });
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.startsWith("file:")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, req.getUrl())); } catch (Exception ignored) {}
                return true;   // 예전처럼 바깥 주소는 브라우저 앱으로
            }
        });
        web.loadUrl("file:///android_asset/index.html");
        checkUpdate();
    }

    /* ====================== 자동 업데이트 (깃허브 Releases) ====================== */

    private static final String REPO = "yujongho0714/movie";
    private File updateFile;

    private long myBuild() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.getLongVersionCode();
        } catch (Exception e) { return 0; }
    }

    /** 앱을 켤 때 새 버전이 있는지 확인 → 있으면 '업데이트할까요?' */
    private long lastUpdCheck = 0; private boolean updShown = false;
    private void checkUpdate() {
        if (updShown) return;
        lastUpdCheck = System.currentTimeMillis();
        lister.execute(new Runnable() {
            @Override public void run() {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(8000);
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    if (c.getResponseCode() != 200) return;
                    String body = new String(readAll(c.getInputStream()), "UTF-8");
                    JSONObject o = new JSONObject(body);
                    long latest = Long.parseLong(("0" + o.optString("tag_name", "v0").replaceAll("[^0-9]", "")));
                    if (latest <= myBuild()) return;
                    JSONArray assets = o.optJSONArray("assets");
                    String url = null;
                    if (assets != null) for (int k = 0; k < assets.length(); k++) {
                        JSONObject a = assets.getJSONObject(k);
                        if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); break; }
                    }
                    if (url == null) return;
                    final String dl = url; final long ver = latest;
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || updShown) return;
                            updShown = true;
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("새 버전 v" + ver + " 이 있어요")
                                    .setMessage("지금 업데이트할까요? (명단·촬영 기록은 그대로 남아요)")
                                    .setPositiveButton("업데이트", new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) { downloadUpdate(dl); }
                                    })
                                    .setNegativeButton("나중에", null)
                                    .setOnDismissListener(new DialogInterface.OnDismissListener() { @Override public void onDismiss(DialogInterface d) { updShown = false; } })
                                    .show();
                        }
                    });
                } catch (Exception ignored) {}
            }
        });
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    private void downloadUpdate(final String url) {
        toast("새 버전 받는 중… (50MB 정도라 잠시 걸려요)");
        js("window.onUpdateProgress&&window.onUpdateProgress(0)");
        // 다른 작업(영상 목록 읽기 등)에 밀리지 않게 따로 받음
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String u = url;
                    java.net.HttpURLConnection c = null;
                    for (int hop = 0; hop < 5; hop++) {   // 깃허브 → 다운로드 서버로 넘어가는 주소 따라가기
                        c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(15000); c.setReadTimeout(60000);
                        int code = c.getResponseCode();
                        if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { u = c.getHeaderField("Location"); c.disconnect(); continue; }
                        break;
                    }
                    File dir = new File(getCacheDir(), "updates");
                    if (!dir.exists()) dir.mkdirs();
                    File f = new File(dir, "jungdo-video.apk");
                    long total = c.getContentLengthLong(), got = 0; int lastPct = -1;
                    try (InputStream in = c.getInputStream(); OutputStream out = new java.io.FileOutputStream(f)) {
                        byte[] buf = new byte[256 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            got += n;
                            int pct = total > 0 ? (int) (got * 100 / total) : -1;
                            if (pct != lastPct && pct >= 0) { lastPct = pct; js("window.onUpdateProgress&&window.onUpdateProgress(" + pct + ")"); }
                        }
                    }
                    updateFile = f;
                    js("window.onUpdateProgress&&window.onUpdateProgress(100)");
                    main.post(new Runnable() { @Override public void run() { installUpdate(); } });
                } catch (Exception e) {
                    js("window.onUpdateProgress&&window.onUpdateProgress(-1)");
                    toast("업데이트를 받지 못했어요: " + e.getMessage());
                }
            }
        }).start();
    }

    private void installUpdate() {
        if (updateFile == null) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("'이 출처 허용'을 켜고 돌아오면 바로 설치돼요");
            prefs.edit().putBoolean("installAfterPerm", true).apply();
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", updateFile);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) { toast("설치 화면을 열 수 없어요: " + e.getMessage()); }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs != null && prefs.getBoolean("installAfterPerm", false) && getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().remove("installAfterPerm").apply();
            installUpdate();
        }
        // 앱을 끄지 않고 다시 열어도 새 버전을 확인해요 (10분에 한 번)
        if (web != null && lastUpdCheck > 0 && System.currentTimeMillis() - lastUpdCheck > 10 * 60 * 1000) checkUpdate();
    }

    private void js(final String code) {
        main.post(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript(code, null);
            }
        });
    }

    private static String clipFmt(long ms) {
        long t = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%d:%02d", t / 60, t % 60);
    }

    /** 시작~끝 구간만 앱 안에서 재생하는 작은 플레이어 (끝 지점에서 멈춤) */
    private void showClipPlayer(Uri u, final long s, final long e) { showClipPlayer(u, s, e, false); }
    /** 12/17 mute = 소리 끄고 보기 (줄넘기 노래가 아닌 영상) */
    private void showClipPlayer(Uri u, final long s, final long e, final boolean mute) {
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        final android.widget.VideoView vv = new android.widget.VideoView(this);
        android.widget.FrameLayout.LayoutParams vp = new android.widget.FrameLayout.LayoutParams(-1, -1);
        vp.gravity = android.view.Gravity.CENTER;
        root.addView(vv, vp);
        final android.widget.TextView tv = new android.widget.TextView(this);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(16);
        tv.setPadding(28, 28, 28, 28);
        tv.setBackgroundColor(0x99000000);
        android.widget.FrameLayout.LayoutParams tp = new android.widget.FrameLayout.LayoutParams(-1, -2);
        tp.gravity = android.view.Gravity.TOP;
        root.addView(tv, tp);
        final android.widget.LinearLayout bar = new android.widget.LinearLayout(this);
        bar.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER);
        bar.setPadding(16, 16, 16, 40);
        final android.widget.Button again = new android.widget.Button(this);
        again.setText("▶ 시작 지점부터 다시");
        final android.widget.Button close = new android.widget.Button(this);
        close.setText("닫기");
        bar.addView(again);
        bar.addView(close);
        android.widget.FrameLayout.LayoutParams bp = new android.widget.FrameLayout.LayoutParams(-1, -2);
        bp.gravity = android.view.Gravity.BOTTOM;
        root.addView(bar, bp);
        dlg.setContentView(root);

        final Handler h = new Handler(Looper.getMainLooper());
        final Runnable[] tick = new Runnable[1];
        tick[0] = new Runnable() {
            @Override public void run() {
                if (!dlg.isShowing()) return;
                long p = vv.getCurrentPosition();
                String range = "구간 " + clipFmt(s) + " ~ " + (e > 0 ? clipFmt(e) : "끝");
                if (e > 0 && p >= e) {
                    vv.pause();
                    tv.setText("⏹ 끝 지점 " + clipFmt(e) + " · " + range);
                    return;
                }
                tv.setText(clipFmt(p) + "  ·  " + range);
                h.postDelayed(this, 120);
            }
        };
        vv.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer mp) {
                if (mute) try { mp.setVolume(0f, 0f); } catch (Exception ignored) {}
                vv.seekTo((int) s);
                vv.start();
                h.post(tick[0]);
            }
        });
        again.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                vv.seekTo((int) s);
                vv.start();
                h.removeCallbacks(tick[0]);
                h.post(tick[0]);
            }
        });
        close.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { dlg.dismiss(); }
        });
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                h.removeCallbacks(tick[0]);
                vv.stopPlayback();
            }
        });
        vv.setVideoURI(u);
        dlg.show();
    }

    private void toast(final String m) {
        main.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, m, Toast.LENGTH_LONG).show();
            }
        });
    }

    /* ====================== 12/19 영상에서 음원 뽑기 ======================
       영상 고르기 → 자르기 화면에서 나누고 지우기 → 남긴 부분의 소리만 m4a 로 저장 (음악 › 정도 음원) → 카톡 등으로 보내기 */
    private static final int REQ_AUD_PICK = 31, REQ_AUD_CLIP = 32, REQ_ANY_PICK = 33, REQ_ANY_CAM = 34, REQ_ANY_CLIP = 35, REQ_SPLIT_PICK = 36, REQ_SPLIT = 37;
    private Uri audSrc = null;
    private String audName = "음원";
    private final java.util.HashMap<Integer, String> audNames = new java.util.HashMap<>();

    private void audPick() {
        try {
            Intent i = new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI);
            i.setType("video/*");
            startActivityForResult(i, REQ_AUD_PICK);
        } catch (Exception e) {
            try { Intent g = new Intent(Intent.ACTION_GET_CONTENT); g.setType("video/*"); g.addCategory(Intent.CATEGORY_OPENABLE); startActivityForResult(g, REQ_AUD_PICK); }
            catch (Exception e2) { toast("영상을 고를 수 없어요"); }
        }
    }

    private void onAudPick(int rc, Intent data) {
        if (rc != RESULT_OK || data == null || data.getData() == null) return;
        audSrc = data.getData();
        audName = "음원";
        try (Cursor c = getContentResolver().query(audSrc, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) audName = c.getString(0).replaceAll("\\.[^.]+$", "");
        } catch (Exception ignored) {}
        Intent i = new Intent(this, ClipEditActivity.class);
        i.putExtra(ClipEditActivity.EX_ID, "aud");
        i.putExtra(ClipEditActivity.EX_URI, audSrc.toString());
        i.putExtra(ClipEditActivity.EX_DUR, 0L);
        i.putExtra(ClipEditActivity.EX_S, 0L);
        i.putExtra(ClipEditActivity.EX_E, 0L);
        i.putExtra(ClipEditActivity.EX_CUTS, "[]");
        i.putExtra(ClipEditActivity.EX_ALL, false);
        i.putExtra(ClipEditActivity.EX_NAV, "");
        i.putExtra(ClipEditActivity.EX_CROP, "");
        i.putExtra("mute", false);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        toast("나누고 필요 없는 부분을 지운 뒤 저장을 누르면, 남은 부분의 소리만 뽑아요");
        startActivityForResult(i, REQ_AUD_CLIP);
    }

    private void onAudClip(int rc, Intent data) {
        if (rc != RESULT_OK || data == null || audSrc == null) return;
        long s = data.getLongExtra(ClipEditActivity.EX_S, 0), e = data.getLongExtra(ClipEditActivity.EX_E, 0);
        final ArrayList<long[]> segs = new ArrayList<>();
        try {
            JSONArray cj = new JSONArray(String.valueOf(data.getStringExtra(ClipEditActivity.EX_CUTS)));
            List<long[]> cuts = new ArrayList<>();
            for (int k = 0; k < cj.length(); k++) cuts.add(new long[]{cj.getJSONArray(k).getLong(0), cj.getJSONArray(k).getLong(1)});
            cuts.sort((p, q) -> Long.compare(p[0], q[0]));
            long cur = Math.max(0, s);
            for (long[] c : cuts) { if (c[0] - cur >= 100) segs.add(new long[]{cur, c[0]}); cur = Math.max(cur, c[1]); }
            if (e <= 0 || e - cur >= 100) segs.add(new long[]{cur, e > cur ? e : 0});
        } catch (Exception ex) { segs.add(new long[]{Math.max(0, s), e}); }
        if (segs.isEmpty()) { toast("남은 부분이 없어요"); return; }
        if (segs.size() == 1) { audExport(segs, false); return; }
        new AlertDialog.Builder(this)
                .setTitle("조각 " + segs.size() + "개")
                .setMessage("남긴 조각들의 소리를 어떻게 저장할까요?")
                .setPositiveButton("조각마다 따로", (d, w) -> audExport(segs, true))
                .setNegativeButton("하나로 이어서", (d, w) -> audExport(segs, false))
                .setNeutralButton("취소", null)
                .show();
    }

    /** m4a(AAC) 파일을 풀어서 mp3 로 (192kbps) */
    private void toMp3(File in, java.io.OutputStream os, String label) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(in.getAbsolutePath());
        int tr = -1;
        for (int k = 0; k < ex.getTrackCount(); k++) { String m = ex.getTrackFormat(k).getString(MediaFormat.KEY_MIME); if (m != null && m.startsWith("audio/")) { tr = k; break; } }
        if (tr < 0) { ex.release(); throw new Exception("소리가 없는 영상이에요"); }
        ex.selectTrack(tr);
        MediaFormat f = ex.getTrackFormat(tr);
        long durUs = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
        int ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        MediaCodec cd = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        cd.configure(f, null, null, 0); cd.start();
        Mp3Enc enc = null;
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        boolean inEnd = false, outEnd = false;
        short[] pcm = new short[0];
        int lastPct = -1;
        try {
            while (!outEnd) {
                if (!inEnd) {
                    int ii = cd.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        java.nio.ByteBuffer ib = cd.getInputBuffer(ii);
                        int sz = ex.readSampleData(ib, 0);
                        if (sz < 0) { cd.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEnd = true; }
                        else { cd.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = cd.dequeueOutputBuffer(bi, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = cd.getOutputFormat();
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                } else if (oi >= 0) {
                    if (bi.size > 0) {
                        if (enc == null) enc = new Mp3Enc(Math.min(2, ch), rate, 192, os);
                        java.nio.ByteBuffer ob = cd.getOutputBuffer(oi);
                        ob.position(bi.offset); ob.limit(bi.offset + bi.size);
                        java.nio.ShortBuffer sb = ob.slice().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer();
                        int frames = sb.remaining() / ch;
                        int outCh = Math.min(2, ch);
                        if (pcm.length < frames * outCh) pcm = new short[frames * outCh];
                        if (ch <= 2) sb.get(pcm, 0, frames * ch);
                        else for (int k = 0; k < frames; k++) { pcm[k * 2] = sb.get(k * ch); pcm[k * 2 + 1] = sb.get(k * ch + 1); }
                        enc.encode(pcm, frames);
                        if (durUs > 0) {
                            int pct = (int) Math.min(100, bi.presentationTimeUs * 100 / durUs);
                            if (pct != lastPct && pct % 5 == 0) { lastPct = pct; js("window.vaultBar&&vaultBar(" + JSONObject.quote("mp3 만드는 중 " + label + pct + "%") + ")"); }
                        }
                    }
                    cd.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEnd = true;
                }
            }
            if (enc == null) throw new Exception("소리가 없는 영상이에요");
            enc.finish();
        } finally {
            try { cd.stop(); } catch (Exception ignored) {}
            cd.release(); ex.release();
        }
    }

    private static String audT(long ms) { long x = ms / 1000; return (x / 60) + "분" + String.format(java.util.Locale.US, "%02d", x % 60) + "초"; }

    /** 조각들의 소리만 m4a 로 (separate = 조각마다 파일 하나) */
    private void audExport(final ArrayList<long[]> segs, final boolean separate) {
        final List<List<long[]>> jobs = new ArrayList<>();
        if (separate) for (long[] g : segs) { List<long[]> one = new ArrayList<>(); one.add(g); jobs.add(one); }
        else jobs.add(segs);
        final ArrayList<Uri> saved = new ArrayList<>();
        audNames.clear();
        audNext(jobs, 0, saved);
    }

    private void audNext(final List<List<long[]>> jobs, final int idx, final ArrayList<Uri> saved) {
        if (idx >= jobs.size()) {
            js("window.vaultBar&&vaultBar('')");
            if (saved.isEmpty()) return;
            new AlertDialog.Builder(this)
                    .setTitle("음원 " + saved.size() + "개 저장했어요")
                    .setMessage("음악 › 정도 음원 폴더에 mp3 파일로 저장했어요. 카톡이나 음악 앱에서 바로 열려요.")
                    .setPositiveButton("카톡 등으로 보내기", (d, w) -> {
                        try {
                            Intent sh;
                            if (saved.size() == 1) { sh = new Intent(Intent.ACTION_SEND); sh.putExtra(Intent.EXTRA_STREAM, saved.get(0)); }
                            else { sh = new Intent(Intent.ACTION_SEND_MULTIPLE); sh.putParcelableArrayListExtra(Intent.EXTRA_STREAM, saved); }
                            sh.setType("audio/mpeg"); sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(sh, "음원 보내기"));
                        } catch (Exception ex) { toast("보낼 수 없어요"); }
                    })
                    .setNegativeButton("닫기", null).show();
            return;
        }
        final List<long[]> segs = jobs.get(idx);
        // 12/19 파일 이름 정하기 (조각마다 한 번)
        if (!audNames.containsKey(idx)) {
            String def = audName + (jobs.size() > 1 ? "_" + (idx + 1) : "")
                    + (segs.size() == 1 && (segs.get(0)[0] > 0 || segs.get(0)[1] > 0) ? "_" + audT(segs.get(0)[0]) + (segs.get(0)[1] > 0 ? "-" + audT(segs.get(0)[1]) : "") : "");
            final android.widget.EditText et = new android.widget.EditText(this);
            et.setText(def); et.setSingleLine(true); et.selectAll();
            android.widget.FrameLayout box = new android.widget.FrameLayout(this);
            int pd = (int) (20 * getResources().getDisplayMetrics().density);
            box.setPadding(pd, pd / 2, pd, 0); box.addView(et);
            AlertDialog dlg = new AlertDialog.Builder(this)
                    .setTitle(jobs.size() > 1 ? "파일 이름 (" + (idx + 1) + "/" + jobs.size() + ")" : "파일 이름")
                    .setMessage(".mp3 는 자동으로 붙어요")
                    .setView(box)
                    .setPositiveButton("저장", (d, w) -> {
                        String n = et.getText().toString().trim().replaceAll("(?i)\\.mp3$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
                        audNames.put(idx, n.isEmpty() ? def : n);
                        audNext(jobs, idx, saved);
                    })
                    .setNegativeButton(jobs.size() > 1 ? "이 조각 건너뛰기" : "취소", (d, w) -> audNext(jobs, idx + 1, saved))
                    .setCancelable(false).create();
            dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            dlg.show();
            return;
        }
        try {
            List<EditedMediaItem> pieces = new ArrayList<>();
            for (long[] g : segs) {
                MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(Math.max(0, g[0]));
                if (g[1] > g[0]) cb.setEndPositionMs(g[1]);
                pieces.add(new EditedMediaItem.Builder(new MediaItem.Builder().setUri(audSrc).setClippingConfiguration(cb.build()).build()).setRemoveVideo(true).build());
            }
            final File tmp = new File(getCacheDir(), "aud_" + System.currentTimeMillis() + ".m4a");
            final String label = jobs.size() > 1 ? (idx + 1) + "/" + jobs.size() + " " : "";
            final String fname = audNames.get(idx) + ".mp3";
            final Transformer t = new Transformer.Builder(this)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(new Transformer.Listener() {
                        @Override public void onCompleted(Composition c, ExportResult r) {
                            // 12/19 m4a → mp3 (뒤에서)
                            io.execute(() -> {
                                Uri out = null;
                                try {
                                    ContentValues v = new ContentValues();
                                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, fname.replaceAll("[\\\\/:*?\"<>|]", "_"));
                                    v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg");
                                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_MUSIC + "/정도 음원");
                                    v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                                    out = getContentResolver().insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                                    try (java.io.OutputStream os = new java.io.BufferedOutputStream(getContentResolver().openOutputStream(out), 1 << 16)) {
                                        toMp3(tmp, os, label);
                                    }
                                    ContentValues d = new ContentValues(); d.put(MediaStore.MediaColumns.IS_PENDING, 0);
                                    getContentResolver().update(out, d, null, null);
                                    saved.add(out);
                                } catch (Exception ex) {
                                    toast("mp3 저장 실패: " + ex.getMessage());
                                    if (out != null) try { getContentResolver().delete(out, null, null); } catch (Exception ignored) {}
                                }
                                tmp.delete();
                                main.post(() -> audNext(jobs, idx + 1, saved));
                            });
                        }
                        @Override public void onError(Composition c, ExportResult r, ExportException ex) {
                            tmp.delete();
                            toast("소리를 뽑지 못했어요" + (String.valueOf(ex.getMessage()).toLowerCase().contains("audio") ? " (소리가 없는 영상일 수 있어요)" : "") + ": " + ex.getMessage());
                            audNext(jobs, idx + 1, saved);
                        }
                    }).build();
            t.start(new Composition.Builder(new EditedMediaItemSequence(pieces)).build(), tmp.getAbsolutePath());
            final androidx.media3.transformer.ProgressHolder ph = new androidx.media3.transformer.ProgressHolder();
            js("window.vaultBar&&vaultBar(" + JSONObject.quote("음원 뽑는 중 " + label + "0%") + ")");
            main.postDelayed(new Runnable() { @Override public void run() {
                int st;
                try { st = t.getProgress(ph); } catch (Exception ex) { return; }
                if (st == Transformer.PROGRESS_STATE_NOT_STARTED) return;   // 끝남
                if (st == Transformer.PROGRESS_STATE_AVAILABLE) js("window.vaultBar&&vaultBar(" + JSONObject.quote("음원 뽑는 중 " + label + ph.progress + "%") + ")");
                main.postDelayed(this, 500);
            } }, 500);
        } catch (Exception ex) { toast("음원 뽑기 오류: " + ex.getMessage()); audNext(jobs, idx + 1, saved); }
    }

    /* ====================== 12/17 자동 편집 (무비1 따라가기 + 소리로 줄넘기 · 태권도 구분 + 음소거 · 배경음악) ====================== */
    private final ExecutorService autoBg = Executors.newSingleThreadExecutor();
    private volatile boolean autoStopReq = false, autoBusy = false;
    private final java.util.Random autoRnd = new java.util.Random();

    /** 갤러리 이름 폴더 종류 (월/종류/이름 폴더면 그 종류, 예전 심사 폴더면 심사, 나머지는 수업) */
    private static String folderKind(String rel, String disp) {
        if (rel == null) rel = "";
        return rel.contains("/줄넘기/") || (disp != null && disp.contains("_줄넘기_")) ? "줄넘기"
                : rel.contains("/태권도/") || (disp != null && disp.contains("_태권도_")) ? "태권도"
                : rel.contains("/수업/") ? "수업"
                : rel.startsWith("Movies/" + ROOT + "/") ? "심사" : "수업";
    }

    /** 앱이 '만든' 영상이 있는 폴더 → 찍은 원본으로 치지 않아요 (다시 편집 · 학부모 영상함 자동 게시에서 빠짐) */
    private static boolean madeDir(String rel) { return rel != null && (rel.startsWith("Movies/정도 쇼츠") || rel.startsWith("Movies/정도 편집") || rel.startsWith("Movies/같이찍은원본")); }

    /** 자동 편집할 영상들: 명단 이름 폴더 영상 중 sinceMs 이후 */
    private List<JSONObject> autoTargets(long sinceMs, java.util.Set<String> only) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, VIDEO_ONLY, null, MediaStore.Files.FileColumns.DATE_ADDED + " DESC")) {
            if (c != null) while (c.moveToNext()) {
                String rel = c.getString(1), disp = c.getString(8);
                if (rel == null || rel.startsWith("DCIM") || rel.startsWith(SHARE_DIR) || madeDir(rel) || (disp != null && (disp.startsWith("resync_") || disp.startsWith("jd_send_") || disp.startsWith("tmp_")))) continue;
                java.util.Set<String> owners = ownersOf(rel, disp);
                if (owners.isEmpty()) continue;
                long id = c.getLong(0), at = takenMs(c);
                if (only != null) { if (!only.contains("k" + id)) continue; }
                else if (at < sinceMs) continue;
                Uri u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                shareUris.put("k" + id, u);
                JSONObject o = new JSONObject();
                o.put("mid", id); o.put("uri", u.toString()); o.put("kind", folderKind(rel, disp));
                o.put("name", owners.iterator().next()); o.put("at", at);
                o.put("dur", c.isNull(5) ? 0 : c.getLong(5));
                out.add(o);
            }
        }
        return out;
    }

    private void autoProg(int i, int total, int sub, String name, String stage) {
        int pct = total <= 0 ? 0 : (int) Math.round((i + sub / 100.0) * 100.0 / total);
        js("window.onAutoProg&&window.onAutoProg(" + i + "," + total + "," + Math.min(100, pct) + "," + JSONObject.quote(name) + "," + JSONObject.quote(stage) + ")");
    }

    private void keepAwake(final boolean on) {
        main.post(() -> { try { if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } catch (Exception ignored) {} });
    }

    /** 여러 영상 한꺼번에 (뒤에서 하나씩) */
    private void autoBatch(final long sinceMs, final boolean force, final java.util.Set<String> noTrack, final java.util.Set<String> only) {
        if (autoBusy) { toast("자동 편집이 이미 돌고 있어요"); return; }
        autoBusy = true; autoStopReq = false; keepAwake(true);
        autoBg.execute(() -> {
            int done = 0, rope = 0, tkd = 0, other = 0, fail = 0, skip = 0, total = 0;
            com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker pl = null;
            try {
                List<JSONObject> all = autoTargets(sinceMs, only), todo = new ArrayList<>();
                for (JSONObject o : all) { if (!force && AutoEdit.read(this, o.getLong("mid")) != null) { skip++; continue; } todo.add(o); }
                total = todo.size();
                if (total == 0) { js("window.onAutoDone&&window.onAutoDone(" + new JSONObject().put("total", 0).put("skip", skip) + ")"); return; }
                JSONArray songs = songList();
                autoProg(0, total, 0, "", "노래 지문 만드는 중");
                for (int k = 0; k < songs.length(); k++) AutoEdit.songPrint(this, songs.getJSONObject(k).optString("uri"));
                for (int i = 0; i < todo.size() && !autoStopReq; i++) {
                    JSONObject o = todo.get(i);
                    if (pl == null && !"줄넘기".equals(o.optString("kind"))) pl = AutoEdit.pose(this);
                    JSONObject a = autoOne(o, songs, pl, noTrack != null && noTrack.contains("k" + o.getLong("mid")), null, -1, 0, 0, i, total);
                    if (a == null) { fail++; continue; }
                    done++;
                    String cl = a.optString("cls");
                    if ("rope".equals(cl)) rope++; else if ("tkd".equals(cl)) tkd++; else other++;
                    if (!"rope".equals(cl) && !a.optBoolean("out")) fail++;
                }
                autoProg(total, total, 0, "", autoStopReq ? "멈춤" : "끝");
                js("window.onAutoDone&&window.onAutoDone(" + new JSONObject().put("total", total).put("done", done).put("rope", rope).put("tkd", tkd).put("other", other).put("fail", fail).put("skip", skip).put("stopped", autoStopReq) + ")");
            } catch (Exception e) {
                try { js("window.onAutoDone&&window.onAutoDone(" + new JSONObject().put("error", String.valueOf(e.getMessage())) + ")"); } catch (Exception ignored) {}
            } finally {
                if (pl != null) try { pl.close(); } catch (Exception ignored) {}
                autoBusy = false; keepAwake(false);
            }
        });
    }

    /**
     * 한 영상: 소리 듣기 → (태권도 심사면) 아이 따라가기 → (줄넘기 노래가 아니면) 음소거 + 배경음악 결과 영상 만들기.
     * forceCls = 사용자가 직접 바꾼 종류 (없으면 null) · seedF/sx/sy = 사용자가 고른 아이 (없으면 -1)
     */
    private JSONObject autoOne(JSONObject o, JSONArray songs, com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker pl, boolean noTrack,
                               String forceCls, int seedF, float sx, float sy, final int i, final int total) {
        try {
            final long mid = o.getLong("mid");
            final String name = o.optString("name");
            Uri u = Uri.parse(o.getString("uri"));
            JSONObject old = AutoEdit.read(this, mid);
            JSONObject a = new JSONObject();
            a.put("v", 1); a.put("name", name); a.put("kind", o.optString("kind")); a.put("time", System.currentTimeMillis());
            // 영상 크기 · 길이
            long dur = o.optLong("dur", 0); int w = 0, h = 0, rot = 0;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(this, u);
                String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION); if (d != null) dur = Long.parseLong(d);
                w = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                h = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                String ro = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION); if (ro != null) rot = Integer.parseInt(ro);
            } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
            if (rot % 180 != 0) { int t = w; w = h; h = t; }
            a.put("w", w); a.put("h", h); a.put("dur", dur);

            // 1) 소리
            autoProg(i, total, 5, name, "소리 듣는 중");
            String cls;
            if (forceCls != null) { cls = forceCls; a.put("forced", true); if (old != null) { a.put("sound", old.optString("sound")); a.put("song", old.optString("song")); a.put("score", old.optDouble("score", 0)); } }
            else {
                JSONObject snd = AutoEdit.listen(this, u, songs);
                a.put("sound", snd.optString("sound")); a.put("song", snd.optString("song", "")); a.put("score", snd.optDouble("score", 0)); a.put("rms", snd.optDouble("rms", 0));
                String k = o.optString("kind");
                if ("song".equals(snd.optString("sound"))) cls = "rope";                                   // 줄넘기 노래가 들어 있음 → 줄넘기 (소리 그대로)
                else if ("태권도".equals(k) || "심사".equals(k) || ("silent".equals(snd.optString("sound")) && !"수업".equals(k))) cls = "tkd";   // 음소거로 찍은 심사 → 태권도
                else cls = "other";                                                                          // 그 밖 = 음소거 + 배경음악
            }
            a.put("cls", cls);

            // 2) 태권도 심사만 아이 따라가기
            if ("tkd".equals(cls) && !noTrack && w > 0 && h > 0 && dur > 1500) {
                boolean own = pl == null;
                if (own) pl = AutoEdit.pose(this);
                try {
                if (pl != null) {
                    final com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker fpl = pl;
                    List<PersonTrack.Det[]> fr = AutoEdit.scan(this, u, fpl, dur, new AutoEdit.Prog() {
                        @Override public void step(int pct) { autoProg(i, total, 10 + pct * 45 / 100, name, "아이 따라가는 중 " + pct + "%"); }
                        @Override public boolean stopped() { return autoStopReq; }
                    });
                    PersonTrack.Path p = PersonTrack.run(fr, AutoEdit.FPS, w / (float) h, seedF, sx, sy);
                    AutoEdit.putTrack(a, p);
                    if (seedF >= 0) a.put("picked", true);
                } else a.put("note", "사람 찾기 모델을 못 열었어요");
                } finally { if (own && pl != null) try { pl.close(); } catch (Exception ignored) {} }
            } else if ("tkd".equals(cls) && noTrack) a.put("note", "직접 자른 화면이 있어서 따라가기는 안 했어요");

            // 3) 줄넘기 노래가 아니면 음소거 + 배경음악 결과 영상
            File out = AutoEdit.outFile(this, mid);
            if (!"rope".equals(cls)) {
                autoProg(i, total, 58, name, "음소거 · 배경음악 넣는 중");
                File bgm = AutoEdit.bgm(this, autoRnd);
                a.put("bgm", bgm == null ? "" : bgm.getName().replace("pixabay_", "").replace(".mp3", ""));
                boolean ok = autoRender(u, a, bgm, out, i, total, name);
                a.put("out", ok);
                if (!ok) a.put("note", "결과 영상을 못 만들었어요");
            } else { out.delete(); a.put("out", false); }
            a.put("ok", false);   // 확인 체크는 새로 (원장님이 보고 체크)
            AutoEdit.write(this, mid, a);
            js("window.onAutoOne&&window.onAutoOne(" + JSONObject.quote("k" + mid) + "," + a.toString() + ")");
            return a;
        } catch (Exception e) {
            return null;
        }
    }

    /** 결과 영상 만들기 (원래 소리 빼고 배경음악, 태권도면 따라가는 화면). 다 될 때까지 기다림 */
    private boolean autoRender(final Uri src, final JSONObject a, final File bgm, final File out, final int i, final int total, final String name) {
        final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        final boolean[] ok = {false};
        final Transformer[] tr = {null};
        final File tmp = new File(out.getParentFile(), out.getName() + ".part");
        main.post(() -> {
            try {
                List<Effect> vfx = new ArrayList<>();
                androidx.media3.effect.MatrixTransformation mt = a.optBoolean("track") ? AutoEdit.effect(a) : null;
                if (mt != null) vfx.add(mt);
                int w = a.optInt("w"), h = a.optInt("h"), lng = Math.max(w, h);
                if (lng > 1280 && w > 0 && h > 0) { float k = 1280f / lng; vfx.add(Presentation.createForWidthAndHeight(Math.round(w * k / 2f) * 2, Math.round(h * k / 2f) * 2, Presentation.LAYOUT_SCALE_TO_FIT)); }
                List<AudioProcessor> aps = new ArrayList<>();
                EditedMediaItem.Builder vb = new EditedMediaItem.Builder(MediaItem.fromUri(src));
                Composition comp;
                if (bgm != null) {
                    vb.setRemoveAudio(true).setEffects(new Effects(aps, vfx));
                    EditedMediaItem music = new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(bgm))).build();
                    comp = new Composition.Builder(new EditedMediaItemSequence(vb.build()), new EditedMediaItemSequence(ImmutableList.of(music), true)).build();
                } else {   // 배경음악을 못 받았으면 소리만 0 (트랙은 둬야 카톡이 안 멈춤)
                    ChannelMixingAudioProcessor silent = new ChannelMixingAudioProcessor();
                    for (int ch = 1; ch <= 8; ch++) silent.putChannelMixingMatrix(new ChannelMixingMatrix(ch, ch, new float[ch * ch]));
                    aps.add(silent);
                    vb.setEffects(new Effects(aps, vfx));
                    comp = new Composition.Builder(new EditedMediaItemSequence(vb.build())).build();
                }
                tr[0] = new Transformer.Builder(this)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setEncoderFactory(new DefaultEncoderFactory.Builder(this).setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(5_000_000).build()).build())
                        .addListener(new Transformer.Listener() {
                            @Override public void onCompleted(Composition c, ExportResult r) { out.delete(); ok[0] = tmp.renameTo(out); l.countDown(); }
                            @Override public void onError(Composition c, ExportResult r, ExportException e) { tmp.delete(); try { a.put("err", String.valueOf(e.getMessage())); } catch (Exception ignored) {} l.countDown(); }
                        }).build();
                tr[0].start(comp, tmp.getAbsolutePath());
                final androidx.media3.transformer.ProgressHolder ph = new androidx.media3.transformer.ProgressHolder();
                main.postDelayed(new Runnable() { @Override public void run() {
                    if (l.getCount() == 0 || tr[0] == null) return;
                    try { if (tr[0].getProgress(ph) == Transformer.PROGRESS_STATE_AVAILABLE) autoProg(i, total, 58 + ph.progress * 41 / 100, name, "결과 영상 만드는 중 " + ph.progress + "%"); } catch (Exception ignored) {}
                    if (autoStopReq) { try { tr[0].cancel(); } catch (Exception ignored) {} tmp.delete(); l.countDown(); return; }
                    main.postDelayed(this, 700);
                } }, 700);
            } catch (Exception e) { try { a.put("err", String.valueOf(e.getMessage())); } catch (Exception ignored) {} l.countDown(); }
        });
        try { l.await(30, java.util.concurrent.TimeUnit.MINUTES); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    /** 12/17 줄넘기 영상인지: 자동 편집에서 소리로 정한 게 있으면 그것, 없으면 폴더 종류 */
    private boolean isRopeMedia(Uri u) {
        try {
            long mid = ContentUris.parseId(u);
            JSONObject a = AutoEdit.read(this, mid);
            if (a != null) return "rope".equals(a.optString("cls"));
            try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) return madeDir(c.getString(0)) || "줄넘기".equals(folderKind(c.getString(0), c.getString(1)));
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** 영상함 화면용: 자동 편집 결과 전체 { "k123": {cls, track, out, ok, ...} } (따라가기 경로는 빼고) */
    private String autoInfoJson() {
        JSONObject m = new JSONObject();
        File[] fs = AutoEdit.dir(this).listFiles();
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (!n.endsWith(".json")) continue;
            try {
                long mid = Long.parseLong(n.substring(0, n.length() - 5));
                JSONObject a = AutoEdit.read(this, mid); if (a == null) continue;
                a.remove("tx"); a.remove("ty");
                a.put("out", a.optBoolean("out") && AutoEdit.readyOut(this, mid) != null);
                m.put("k" + mid, a);
            } catch (Exception ignored) {}
        }
        return m.toString();
    }

    private JSONObject autoSrc(String id) throws Exception {
        long mid = AutoEdit.midOf(id);
        if (mid < 0) return null;
        JSONObject old = AutoEdit.read(this, mid);
        JSONObject o = new JSONObject();
        o.put("mid", mid); o.put("uri", ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mid).toString());
        o.put("kind", old == null ? "심사" : old.optString("kind", "심사")); o.put("name", old == null ? "" : old.optString("name"));
        o.put("dur", old == null ? 0 : old.optLong("dur"));
        return o;
    }

    /** 한 영상만 다시 (종류를 바꾸거나 · 따라갈 아이를 직접 골라서) */
    private void autoRedo(final String id, final String cls, final int seedF, final float sx, final float sy) {
        if (autoBusy) { toast("자동 편집이 끝난 뒤에 다시 눌러 주세요"); js("window.onAutoOneFail&&window.onAutoOneFail(" + JSONObject.quote(id) + ")"); return; }
        autoBusy = true; autoStopReq = false; keepAwake(true);
        autoBg.execute(() -> {
            JSONObject res = null;
            try {
                JSONObject o = autoSrc(id);
                if (o != null) res = autoOne(o, songList(), null, false, cls, seedF, sx, sy, 0, 1);
            } catch (Exception ignored) {}
            finally { autoBusy = false; keepAwake(false); }
            if (res == null) js("window.onAutoOneFail&&window.onAutoOneFail(" + JSONObject.quote(id) + ")");
            autoProg(1, 1, 0, "", "끝");
        });
    }

    private class Bridge {
        /* 12/7 학부모 영상함(Firebase Storage)에 영상 올리기 — 끝나면 window.onVaultDone(id, ok, msg) */
        @JavascriptInterface
        public void vaultUpload(final String id, final String uri, final String bucket, final String path, final String token, final String fileName, final String kidName, final String kind, final String edit) {
            // 12/14 edit = 편집 화면에서 정한 것 {s,e,cuts,crop} (없으면 "") → 그대로 잘라서 올림
            vaultEnqueue(new String[]{id, uri, bucket, path, token, fileName, kidName, kind, edit == null ? "" : edit});
        }
        /* 12/7 지금 진행 중인 심사 달 (yyyy-MM) */
        @JavascriptInterface
        public void setExMon(String m) { if (m != null && m.matches("\\d{4}-\\d{2}")) cfg().edit().putString("exMon", m).apply(); }
        @JavascriptInterface
        public boolean getVault() { return cfg().getBoolean("vault", true); }
        /* 12/7 지난 영상 찾기: 갤러리에서 명단 이름 폴더(또는 이름_ 파일) 영상 중 아직 영상함에 안 올린 것 */
        @JavascriptInterface
        public String vaultScan() { try { return vaultScanJson(); } catch (Exception e) { return "[]"; } }
        @JavascriptInterface
        public boolean onWifi() {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                return nc != null && (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET));
            } catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public void setVault(boolean on) { cfg().edit().putBoolean("vault", on).apply(); }

        @JavascriptInterface
        public void record(final String name) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    startRecord(name);
                }
            });
        }

        /* 원래 소리(선생님 목소리 등) 끄고 고른 노래만 넣기 */
        @JavascriptInterface
        public void setMute(boolean on) { cfg().edit().putBoolean("mute", on).apply(); }
        @JavascriptInterface
        public boolean getMute() { return cfg().getBoolean("mute", true); }
        /* 노래 맞추기 보정 (ms): +면 노래를 더 늦게, -면 더 일찍 */
        @JavascriptInterface
        public void setSync(int ms) { cfg().edit().putLong("syncMs", Math.max(-3000, Math.min(3000, ms))).apply(); }
        @JavascriptInterface
        public int getSync() { return (int) cfg().getLong("syncMs", 0); }
        /* 줄넘기 실시간 판정 (걸린 횟수 세기) */
        @JavascriptInterface
        public void setJudge(boolean on) { cfg().edit().putBoolean("judge", on).apply(); }
        @JavascriptInterface
        public boolean getJudge() { return cfg().getBoolean("judge", false); }

        /* 이미 찍어 둔 영상 가져오기 → 아이 칸 잡기 → 아이별로 잘라서 저장 · 합격 처리 */
        @JavascriptInterface
        public void importExam(final String namesJson) {
            main.post(new Runnable() { @Override public void run() {
                prefs.edit().putString("impNames", namesJson).apply();
                // 12/4 갤러리 고르기 화면(날짜별 · 썸네일)으로 먼저 열기 → 카메라 폴더(DCIM/Camera)에 있는 영상도 바로 보여요. 안 되면 파일 고르기
                Intent g = new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI); g.setType("video/*");
                try { startActivityForResult(g, REQ_IMPORT_PICK); return; } catch (Exception ignored) {}
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/*");
                if (Build.VERSION.SDK_INT >= 26) try { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADCIM%2FCamera")); } catch (Exception ignored) {}
                try { startActivityForResult(i, REQ_IMPORT_PICK); } catch (Exception e) { toast("영상을 고를 수 없어요: " + e.getMessage()); }
            } });
        }

        /* 예전에 찍은 영상 노래 다시 맞추기 (합격 처리 · 날짜 표시는 다시 안 해요) */
        @JavascriptInterface
        public void setTrim(String uri, int startMs, int endMs) { cfg().edit().putString("trim|" + uri, Math.max(0, startMs) + "," + Math.max(0, endMs)).apply(); }
        @JavascriptInterface
        public String getTrim(String uri) { long[] t = trimOf(uri); return (t[0] / 1000.0) + "," + (t[1] / 1000.0); }
        /* 여러 명 · 가져오기: 오늘 이미 찍은 아이는 전 영상을 지우고 바꿀지 */
        @JavascriptInterface
        public void recordGroup2(final String namesJson, final boolean replace) {
            main.post(new Runnable() { @Override public void run() {
                prefs.edit().putBoolean("replace", false).putBoolean("grpRep", replace).putString("names", namesJson).apply();
                startRecord("여러 명");
            } });
        }
        @JavascriptInterface
        public void importExam2(final String namesJson, final boolean replace) {
            cfg().edit().putBoolean("impRep", replace).apply();
            importExam(namesJson);
        }
        @JavascriptInterface
        public int oldOfs() { return (int) (cfg().getLong("oldOfs", -1)); }
        @JavascriptInterface
        public void resync() {
            main.post(new Runnable() { @Override public void run() {
                if (selectedSong() == null) { toast("먼저 그때 쓴 노래를 골라 주세요"); return; }
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, REQ_RESYNC); } catch (Exception e) { toast("영상을 고를 수 없어요: " + e.getMessage()); }
            } });
        }

        /* 여러 명(2~4명) 같이 찍기 · 칸마다 따로 저장 */
        @JavascriptInterface
        public void recordGroup(final String namesJson) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putBoolean("replace", false).putString("names", namesJson).apply();
                    startRecord("여러 명");
                }
            });
        }

        @JavascriptInterface
        public void record2(final String name, final boolean replace) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putBoolean("replace", replace).remove("names").apply();
                    startRecord(name);
                }
            });
        }

        /* 12/29 위아래 시스템 줄 색을 화면 밝기에 맞추기 (밝은 화면이면 흰 줄 + 검은 글씨) */
        @JavascriptInterface
        public void bars(final boolean light) {
            main.post(() -> {
                int c = light ? 0xFFFFFFFF : 0xFF0F1115;
                getWindow().setStatusBarColor(c); getWindow().setNavigationBarColor(c); web.setBackgroundColor(c);
                android.view.View v = getWindow().getDecorView(); int f = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                v.setSystemUiVisibility(light ? v.getSystemUiVisibility() | f : v.getSystemUiVisibility() & ~f);
            });
        }
        /* 심사 종류 (tkd 태권도 · jump 줄넘기) */
        @JavascriptInterface
        public void setMode(String m) { cfg().edit().putString("mode", m).apply(); }

        /* 노래 목록 (기본 노래 + 폰에서 고른 노래 여러 개) */
        @JavascriptInterface
        public String songs() { return songList().toString(); }
        @JavascriptInterface
        public String songSel() { return cfg().getString("songSel", ""); }
        @JavascriptInterface
        public void selectSong(String id) { cfg().edit().putString("songSel", id).apply(); }
        @JavascriptInterface
        public void addSongs() {
            main.post(new Runnable() { @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("audio/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, REQ_SONG); } catch (Exception e) { toast("노래를 고를 수 없어요: " + e.getMessage()); }
            } });
        }
        @JavascriptInterface
        public void renameSong(String id, String name) {
            try { JSONArray a = songList(); for (int k = 0; k < a.length(); k++) { JSONObject o = a.getJSONObject(k); if (id.equals(o.optString("id"))) o.put("name", name); } cfg().edit().putString("songs", a.toString()).apply(); } catch (Exception ignored) {}
        }
        @JavascriptInterface
        public void delSong(String id) {
            try { JSONArray a = songList(), b = new JSONArray(); for (int k = 0; k < a.length(); k++) { JSONObject o = a.getJSONObject(k); if (!id.equals(o.optString("id"))) b.put(o); } cfg().edit().putString("songs", b.toString()).apply();
                if (id.equals(cfg().getString("songSel", ""))) cfg().edit().putString("songSel", "").apply(); } catch (Exception ignored) {}
        }

        /** 12/4 명단을 먼저 알려 주기 — 이게 비어 있으면 아이 이름 폴더 영상을 하나도 못 찾았어요 (카톡 탭을 안 열었을 때) */
        @JavascriptInterface
        public void roster(String namesJson) { setRoster(namesJson); }
        @JavascriptInterface
        public void refFaces(final String namesJson) {
            refBg.execute(new Runnable() { @Override public void run() {
                try { JSONArray ns = new JSONArray(namesJson);
                    for (int k = 0; k < ns.length(); k++) { String n = ns.getString(k); JSONArray all = new JSONArray();
                        for (Uri u : kidVideos(n, 2)) { JSONArray f = facesOf(u, 2); for (int q = 0; q < f.length(); q++) all.put(f.get(q)); }
                        js("window.onRefFace(" + JSONObject.quote(n) + "," + all.toString() + ")"); }
                } catch (Exception e) { toast("얼굴 비교 준비 실패: " + e.getMessage()); }
            } });
        }
        /** from · to: yyyy-MM-dd (to 포함) */
        @JavascriptInterface
        public void loadCamera(String from, String to) {
            try { SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA); long a = f.parse(from).getTime(), b = f.parse(to).getTime() + 86400000L; loadCameraRange(a, b); }
            catch (Exception e) { toast("날짜를 확인해 주세요"); }
        }
        @JavascriptInterface
        public void pickVideos() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("video/*");
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try {
                        startActivityForResult(i, REQ_PICK);
                    } catch (Exception e) {
                        toast("영상 고르기를 열 수 없어요: " + e.getMessage());
                    }
                }
            });
        }

        @JavascriptInterface
        public void play(final String id) {
            final Uri u = picked.get(id);
            if (u == null) return;
            main.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(u, "video/*");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    } catch (Exception e) {
                        toast("영상을 열 수 없어요");
                    }
                }
            });
        }

        @JavascriptInterface
        public void saveTo(final String idsJson, final String name) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONArray a = new JSONArray(idsJson);
                        for (int k = 0; k < a.length(); k++) {
                            String id = a.getString(k);
                            Uri u = picked.get(id);
                            if (u == null) continue;
                            Job j = new Job();
                            j.src = u;
                            j.name = name;
                            j.kind = "수업";
                            j.id = id;
                            Long d = pickedDate.get(id);
                            j.dateMs = d != null ? d : System.currentTimeMillis();
                            jobs.add(j);
                        }
                        nextJob();
                    } catch (Exception e) {
                        toast("저장 준비 실패: " + e.getMessage());
                    }
                }
            });
        }

        /* ====================== 카톡 보내기 · 자동 편집 ====================== */
        /** 12/19 영상에서 음원 뽑기 시작 (영상 고르기 → 자르기 화면 → m4a 저장) */
        @JavascriptInterface
        public void audioExtract() { main.post(() -> audPick()); }

        /* 12/17 자동 편집: sinceMs 이후 영상 전부 (force=이미 한 것도 다시). noTrack = 직접 화면을 자른 영상 id들 */
        @JavascriptInterface
        public void autoStart(long sinceMs, boolean force, String noTrackJson) {
            java.util.Set<String> nt = new java.util.HashSet<>();
            try { JSONArray a = new JSONArray(noTrackJson == null ? "[]" : noTrackJson); for (int k = 0; k < a.length(); k++) nt.add(a.getString(k)); } catch (Exception ignored) {}
            autoBatch(sinceMs, force, nt, null);
        }
        /** 고른 영상들만 */
        @JavascriptInterface
        public void autoStartIds(String idsJson, boolean force, String noTrackJson) {
            java.util.Set<String> nt = new java.util.HashSet<>(), only = new java.util.HashSet<>();
            try { JSONArray a = new JSONArray(noTrackJson == null ? "[]" : noTrackJson); for (int k = 0; k < a.length(); k++) nt.add(a.getString(k)); } catch (Exception ignored) {}
            try { JSONArray a = new JSONArray(idsJson); for (int k = 0; k < a.length(); k++) only.add(a.getString(k)); } catch (Exception ignored) {}
            autoBatch(0, force, nt, only);
        }
        @JavascriptInterface
        public void autoStop() { autoStopReq = true; }
        @JavascriptInterface
        public boolean autoBusy() { return autoBusy; }
        @JavascriptInterface
        public String autoInfo() { return autoInfoJson(); }
        /** 원장님 확인 체크 */
        @JavascriptInterface
        public void autoCheck(String id, boolean ok) {
            long mid = AutoEdit.midOf(id); JSONObject a = AutoEdit.read(MainActivity.this, mid);
            if (a == null) return;
            try { a.put("ok", ok); a.put("okAt", ok ? System.currentTimeMillis() : 0); } catch (Exception ignored) {}
            AutoEdit.write(MainActivity.this, mid, a);
        }
        /** 결과 영상 보기 (없으면 원본 · 줄넘기 노래가 아니면 소리 끄고) */
        @JavascriptInterface
        public void autoPlay(final String id) {
            final long mid = AutoEdit.midOf(id);
            final File ro = AutoEdit.readyOut(MainActivity.this, mid);
            final JSONObject a = AutoEdit.read(MainActivity.this, mid);
            Uri u = shareUris.get(id);
            if (u == null && mid >= 0) u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mid);
            final Uri fu = ro != null ? Uri.fromFile(ro) : u;
            final boolean mute = ro == null && (a == null || !"rope".equals(a.optString("cls")));
            if (fu == null) return;
            main.post(() -> { try { showClipPlayer(fu, 0, 0, mute); } catch (Exception ex) { toast("열 수 없어요"); } });
        }
        /** 소리 끄고 보기 (줄넘기 노래가 아닌 영상) */
        @JavascriptInterface
        public void playMuted(final String id) {
            Uri u = shareUris.get(id);
            long mid = AutoEdit.midOf(id);
            if (u == null && mid >= 0) u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mid);
            final Uri fu = u; if (fu == null) return;
            main.post(() -> { try { showClipPlayer(fu, 0, 0, true); } catch (Exception ex) { toast("열 수 없어요"); } });
        }
        /** 종류 바꿔서 다시 (rope · tkd · other) */
        @JavascriptInterface
        public void autoSetCls(String id, String cls) { autoRedo(id, cls, -1, 0, 0); }
        /** 따라갈 아이 다시 고르기: 그 장면 사진 + 사람 상자 → window.onAutoFrame(id, json) */
        @JavascriptInterface
        public void autoFrame(final String id, final long ms) {
            autoBg.execute(() -> {
                JSONObject o = null;
                com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker pl = AutoEdit.pose(MainActivity.this);
                try { long mid = AutoEdit.midOf(id); o = AutoEdit.frame(MainActivity.this, ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mid), pl, ms); }
                catch (Exception ignored) {}
                finally { if (pl != null) try { pl.close(); } catch (Exception ignored) {} }
                js("window.onAutoFrame&&window.onAutoFrame(" + JSONObject.quote(id) + "," + (o == null ? "null" : o.toString()) + ")");
            });
        }
        /** 고른 아이(x,y 0~1, ms 장면)로 다시 따라가기 */
        @JavascriptInterface
        public void autoRetrack(String id, float x, float y, long ms) { autoRedo(id, "tkd", (int) Math.round(ms / 1000.0 * AutoEdit.FPS), x, y); }

        /** 12/7 보관함에서 고른 영상을 폰 휴지통으로 (안드로이드가 한 번 확인 · 30일 안에 갤러리 휴지통에서 되살리기 가능) */
        /** 12/29 누구 영상인지 바꾸기: [{id,from,to}] → window.onOwnerMoved([{id,uri,from,to,kind,month,stamp,ms,up}], 못 바꾼 개수) */
        @JavascriptInterface
        public boolean ownerMove(final String json) {
            if (ownDone != null) return false;
            try { JSONArray a = new JSONArray(json); ownDone = new JSONArray(); ownFail = 0; ownAsked = false; ownRun(a); return true; }
            catch (Exception e) { ownDone = null; return false; }
        }
        @JavascriptInterface
        public void trashMedia(final String idsJson) {
            main.post(() -> {
                try {
                    JSONArray a = new JSONArray(idsJson);
                    List<Uri> us = new ArrayList<>();
                    for (int k = 0; k < a.length(); k++) {
                        // 12/9 영상 번호는 'k279849'처럼 앞에 글자가 붙어 있음 → 실제 영상 주소로
                        String id = a.getString(k);
                        Uri u = shareUris.get(id);
                        if (u == null) { String dg = id.replaceAll("[^0-9]", ""); if (!dg.isEmpty()) u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(dg)); }
                        if (u != null) us.add(u);
                    }
                    if (us.isEmpty()) return;
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.app.PendingIntent pi = MediaStore.createTrashRequest(getContentResolver(), us, true);
                        startIntentSenderForResult(pi.getIntentSender(), REQ_TRASH, null, 0, 0, 0);
                    } else {
                        int n = 0; for (Uri u : us) { try { n += getContentResolver().delete(u, null, null); } catch (Exception ignored) {} }
                        js("window.onTrashDone&&window.onTrashDone(" + (n > 0) + ")");
                    }
                } catch (Exception e) { toast("지우기 실패: " + e.getMessage()); js("window.onTrashDone&&window.onTrashDone(false)"); }
            });
        }
        /** 갤러리 읽기 권한 있는지 (직접 옮긴 영상까지 보려면 필요) */
        @JavascriptInterface
        public boolean hasMediaPerm() { return mediaPermOk(); }
        /** 안드로이드 14: '선택한 사진·동영상만 허용'이면 예전에 찍은 영상이 안 보여요 */
        @JavascriptInterface
        public boolean mediaPartial() { return !mediaPermOk() && Build.VERSION.SDK_INT >= 34 && checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED; }
        /** 앱 설정 화면 열기 (권한 → 사진 및 동영상 → 항상 모두 허용) */
        @JavascriptInterface
        public void openAppSettings() {
            main.post(new Runnable() { @Override public void run() {
                try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); toast("권한 → 사진 및 동영상 → '항상 모두 허용'을 눌러 주세요"); }
                catch (Exception e) { toast("설정을 열 수 없어요"); }
            } });
        }

        @JavascriptInterface
        public void askMediaPerm() {
            main.post(new Runnable() {
                @Override public void run() {
                    // 한 번 거절했거나 '선택한 항목만'이면 창이 다시 안 떠요 → 설정 화면으로 바로
                    if (Build.VERSION.SDK_INT >= 33 && cfg().getBoolean("mediaAsked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.READ_MEDIA_VIDEO)) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); toast("권한 → 사진 및 동영상 → '항상 모두 허용'을 눌러 주세요"); return; } catch (Exception ignored) {}
                    }
                    cfg().edit().putBoolean("mediaAsked", true).apply();
                    if (Build.VERSION.SDK_INT >= 34)
                        requestPermissions(new String[]{Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"}, REQ_MEDIA);
                    else if (Build.VERSION.SDK_INT >= 33)
                        requestPermissions(new String[]{Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES}, REQ_MEDIA);
                    else
                        requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_MEDIA);
                }
            });
        }

        /**
         * 갤러리 전체에서 명단 이름이 붙은 폴더(또는 '이름_날짜' 파일)를 찾아 아이별로 모음 → window.onKakaoKids([...])
         * namesJson = 명단 이름들 ["김시우", ...]
         */
        @JavascriptInterface
        public void listKids(final String namesJson) {
            lister.execute(new Runnable() {
                @Override public void run() {
                    try { setRoster(namesJson); js("window.onKakaoKids(" + kidsJson() + ")"); }
                    catch (Exception e) { toast("영상 목록을 못 읽었어요: " + e.getMessage()); js("window.onKakaoKids([])"); }
                }
            });
        }

        /** 한 아이 폴더의 영상(사진) 목록 + 작은 미리보기 → window.onKakaoMedia(name, [...]) */
        @JavascriptInterface
        public void listMedia(final String name) {
            lister.execute(new Runnable() {
                @Override public void run() {
                    try { js("window.onKakaoMedia(" + JSONObject.quote(name) + "," + mediaJson(name) + ")"); }
                    catch (Exception e) { toast("영상을 못 읽었어요: " + e.getMessage()); js("window.onKakaoMedia(" + JSONObject.quote(name) + ",[])"); }
                }
            });
        }

        @JavascriptInterface
        public void playMedia(final String id) {
            final Uri u = shareUris.get(id);
            if (u == null) return;
            main.post(new Runnable() {
                @Override public void run() {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(u, shareMime.containsKey(id) ? shareMime.get(id) : "video/*");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(i);
                    } catch (Exception e) { toast("열 수 없어요"); }
                }
            });
        }

        /** ▶ 정해둔 시작 지점부터 재생, 끝 지점에서 멈춤 (앱 안에서 열어요). e<=0 이면 끝까지 */
        @JavascriptInterface
        public void playClip(final String id, final long s, final long e) {
            final Uri u = shareUris.get(id);
            if (u == null) return;
            main.post(new Runnable() {
                @Override public void run() {
                    try { showClipPlayer(u, s, e); }
                    catch (Exception ex) { toast("열 수 없어요"); }
                }
            });
        }

        /** 12/8 편집 앱 방식 자르기 화면 열기 */
        @JavascriptInterface
        public String openEditor(String id, long dur, long s, long e, String cuts, boolean all, String nav, String crop) {
            try {
                Intent i = new Intent(MainActivity.this, ClipEditActivity.class);
                // 12/8 영상 번호는 'k277988' 처럼 앞에 글자가 붙어 있어서 → 실제 영상 주소로 넘김
                Uri u = shareUris.get(id);
                if (u == null && id.startsWith("content:")) u = Uri.parse(id);   // 12/31 갤러리에서 고른 영상
                if (u == null) {
                    String dg = id.replaceAll("[^0-9]", "");
                    if (dg.isEmpty()) return "영상 주소 없음 (" + id + ")";
                    u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(dg));
                }
                i.putExtra(ClipEditActivity.EX_ID, id);
                i.putExtra(ClipEditActivity.EX_URI, u.toString());
                i.putExtra(ClipEditActivity.EX_DUR, dur);
                i.putExtra(ClipEditActivity.EX_S, s);
                i.putExtra(ClipEditActivity.EX_E, e);
                i.putExtra(ClipEditActivity.EX_CUTS, cuts);
                i.putExtra(ClipEditActivity.EX_ALL, all);
                i.putExtra(ClipEditActivity.EX_NAV, nav == null ? "" : nav);
                i.putExtra(ClipEditActivity.EX_CROP, crop == null ? "" : crop);
                i.putExtra("mute", !isRopeMedia(u));
                main.post(() -> { try { startActivityForResult(i, REQ_CLIP); } catch (Throwable ex) { toast("자르기 화면 오류: " + ex); } });
                return "";
            } catch (Throwable ex) { return String.valueOf(ex); }
        }

        /** 12/28 자동 편집할 영상 고르기: cam=true 면 바로 찍기, 아니면 갤러리에서 여러 개 */
        @JavascriptInterface
        public void pickAny(final boolean cam) {
            main.post(() -> {
                try {
                    if (cam) { if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 0); toast("카메라를 허용한 다음 다시 눌러 주세요"); return; } startActivityForResult(new Intent(MediaStore.ACTION_VIDEO_CAPTURE), REQ_ANY_CAM); return; }
                    Intent g = new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI); g.setType("video/*"); g.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try { startActivityForResult(g, REQ_ANY_PICK); return; } catch (Exception ignored) {}
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); startActivityForResult(i, REQ_ANY_PICK);
                } catch (Exception e) { toast("영상을 고를 수 없어요: " + e.getMessage()); }
            });
        }

        @JavascriptInterface
        public boolean getFollow() { return cfg().getBoolean("follow2", false); }
        @JavascriptInterface
        public void setFollow(boolean on) { cfg().edit().putBoolean("follow2", on).apply(); }
        @JavascriptInterface
        public void awake(boolean on) { keepAwake(on); }

        /** 1/1 여러 명 나누기: 영상 하나 고르기 → 나누기 화면 */
        @JavascriptInterface
        public void splitPick(final String kind, final String namesJson) {
            main.post(() -> {
                splitKind = "줄넘기".equals(kind) || "수업".equals(kind) ? kind : "태권도"; splitNames = namesJson;
                Intent g = new Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI); g.setType("video/*");
                try { startActivityForResult(g, REQ_SPLIT_PICK); return; } catch (Exception ignored) {}
                try { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/*"); startActivityForResult(i, REQ_SPLIT_PICK); }
                catch (Exception e) { toast("영상을 고를 수 없어요: " + e.getMessage()); }
            });
        }
        /** 하던 것 이어서 */
        @JavascriptInterface
        public void splitOpen(final String pid, final String namesJson) { main.post(() -> { splitNames = namesJson; splitStart(null, pid); }); }
        /** 하던 것 목록 → window.onSplitList([...]) · 못 끝낸 저장이 있으면 이어서 */
        @JavascriptInterface
        public void splitList() { main.post(() -> { KidSplit.onWeb = MainActivity.this::splitTell; KidSplit.next(MainActivity.this); js("window.onSplitList&&window.onSplitList(" + KidSplit.list(MainActivity.this) + ")"); }); }
        @JavascriptInterface
        public void splitForget(final String pid) { main.post(() -> KidSplit.forget(MainActivity.this, pid)); }

        /** 12/29 완성한 쇼츠 목록 (검수용) → window.onMadeList([...]) */
        @JavascriptInterface
        public void madeList(final String skipThumbs) {
            lister.execute(() -> {
                JSONArray out = new JSONArray(); int th = 0;
                java.util.Set<String> skip = new java.util.HashSet<>(java.util.Arrays.asList(String.valueOf(skipThumbs).split(",")));
                try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, VIDEO_ONLY + " AND " + MediaStore.Files.FileColumns.RELATIVE_PATH + " LIKE ?", new String[]{"Movies/정도 쇼츠%"}, MediaStore.Files.FileColumns.DATE_ADDED + " DESC")) {
                    if (c != null) while (c.moveToNext() && out.length() < 400) {
                        long id = c.getLong(0); String k = "k" + id, rel = c.getString(1), disp = c.getString(8); if (rel == null || disp == null) continue;
                        Uri u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                        shareUris.put(k, u); shareMime.put(k, "video/mp4");
                        String[] g = rel.split("/"); java.util.Set<String> ow = ownersOf(rel, disp);
                        JSONObject o = new JSONObject(); o.put("id", k); o.put("uri", u.toString()); o.put("file", disp);
                        o.put("kind", g.length > 2 ? g[2] : disp.contains("줄넘기") ? "줄넘기" : ""); o.put("who", ow.size() == 1 ? ow.iterator().next() : "");
                        o.put("ms", c.isNull(4) ? takenMs(c) : c.getLong(4) * 1000L); o.put("dur", c.isNull(5) ? 0 : c.getLong(5));
                        if (th < 60 && !skip.contains(k)) try { o.put("thumb", b64(getContentResolver().loadThumbnail(u, new Size(240, 240), null))); th++; } catch (Exception ignored) {}
                        out.put(o);
                    }
                } catch (Exception e) { toast("쇼츠 목록을 못 읽었어요: " + e.getMessage()); }
                js("window.onMadeList&&window.onMadeList(" + out + ")");
            });
        }

        /** 12/31 쇼츠 이어서 검수: [{id,uri,who,kind}] → window.onRv(id, up|no|edit), 끝나면 window.onRvEnd() */
        @JavascriptInterface
        public void reviewPlay(final String json) {
            main.post(() -> { try {
                new ReviewPlayer(MainActivity.this, new JSONArray(json), new ReviewPlayer.Out() {
                    @Override public void act(String id, String what) { js("window.onRv&&window.onRv(" + JSONObject.quote(id) + "," + JSONObject.quote(what) + ")"); }
                    @Override public void end() { js("window.onRvEnd&&window.onRvEnd()"); }
                }).open();
            } catch (Exception e) { toast("검수 화면을 못 열었어요: " + e.getMessage()); } });
        }

        /** 12/31 새로 만든 쇼츠로 바뀐 예전 쇼츠 지우기 (이 앱이 만든 '정도 쇼츠' 폴더 것만) */
        @JavascriptInterface
        public void delMade(final String ids) {
            io.execute(() -> {
                for (String k : String.valueOf(ids).split(",")) try {
                    String dg = k.replaceAll("[^0-9]", ""); if (dg.isEmpty()) continue;
                    Uri u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(dg)); String rel = null;
                    try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.Video.Media.RELATIVE_PATH}, null, null, null)) { if (c != null && c.moveToFirst()) rel = c.getString(0); }
                    if (rel != null && rel.startsWith("Movies/정도 쇼츠/")) getContentResolver().delete(u, null, null);
                } catch (Exception ignored) {}
                js("window.rvLoad&&rvLoad()");
            });
        }

        /** 12/29 올린 영상 직접 자르기: 한 개씩 자르기 화면을 열고, 다 자르면 갤러리 'Movies/정도 편집'에 저장 */
        @JavascriptInterface
        public void cutAny2(final String uris, final String name, final String kind) { main.post(() -> { cutName = name == null ? "" : name.trim(); cutKind = "태권도".equals(kind) || "줄넘기".equals(kind) ? kind : "수업"; cutAny(uris); }); }
        @JavascriptInterface
        public void cutAny(final String uris) {
            main.post(() -> {
                try { JSONArray a = new JSONArray(uris); cutQ.clear(); cutDone.clear(); for (int k = 0; k < a.length(); k++) cutQ.add(Uri.parse(a.getString(k))); cutTotal = cutQ.size(); cutNext(); }
                catch (Exception e) { toast("영상을 열 수 없어요: " + e.getMessage()); }
            });
        }

        /** 12/9 비공개 자동 편집기(jungdo-edit)에 편집 맡기기. 성공이면 "" */
        @JavascriptInterface
        public String editDispatch(String ghToken, String job, String label) {
            try {
                JSONObject body = new JSONObject();
                body.put("ref", "main");
                JSONObject inp = new JSONObject(); inp.put("job", job); inp.put("label", label == null ? "편집" : label);
                body.put("inputs", inp);
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL("https://api.github.com/repos/yujongho0714/jungdo-edit/actions/workflows/edit.yml/dispatches").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true);
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("Authorization", "Bearer " + ghToken.trim());
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes("UTF-8")); }
                int code = c.getResponseCode();
                if (code >= 200 && code < 300) return "";
                InputStream es = c.getErrorStream(); String msg = "";
                if (es != null) { java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] b = new byte[2048]; int k; while ((k = es.read(b)) > 0 && bo.size() < 1000) bo.write(b, 0, k); msg = bo.toString("UTF-8"); }
                return "HTTP " + code + (code == 401 ? " (편집기 연결 열쇠가 틀렸거나 기간이 끝났어요)" : code == 403 || code == 404 ? " (열쇠에 jungdo-edit 'Actions 쓰기' 권한이 없어요)" : "") + " " + msg.replaceAll("\\s+", " ").trim();
            } catch (Exception e) { return String.valueOf(e); }
        }

        /** 12/30 다른 폰에서 보낸 심사 영상을 같은 자리(Movies/정도태권도2관/2026년 12월/태권도/이름)에 저장 → window.onMoveIn(id, ok, msg) */
        @JavascriptInterface
        public void moveIn(final String id, final String url, final String folder, final String fileName) {
            new Thread(() -> {
                String err = ""; Uri out = null; ContentResolver cr = getContentResolver();
                try {
                    if (!url.startsWith("https://firebasestorage.googleapis.com/") || !folder.startsWith("Movies/" + ROOT + "/") || folder.contains("..") || fileName.contains("/")) throw new Exception("저장 위치가 달라요");
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(20000); c.setReadTimeout(60000);
                    if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                    long want = c.getContentLengthLong(), got = 0;
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Video.Media.DISPLAY_NAME, fileName); v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                    v.put(MediaStore.Video.Media.RELATIVE_PATH, folder); v.put(MediaStore.Video.Media.IS_PENDING, 1);
                    out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                    if (out == null) throw new Exception("저장 위치를 못 만들었어요");
                    try (InputStream in = c.getInputStream(); OutputStream os = cr.openOutputStream(out)) { byte[] buf = new byte[1024 * 256]; int n; while ((n = in.read(buf)) > 0) { os.write(buf, 0, n); got += n; } }
                    if (got <= 0 || (want > 0 && want != got)) throw new Exception("받다가 끊겼어요");
                    v.clear(); v.put(MediaStore.Video.Media.IS_PENDING, 0); cr.update(out, v, null, null);
                } catch (Exception e) { err = String.valueOf(e.getMessage()); if (out != null) try { cr.delete(out, null, null); } catch (Exception ignored) {} }
                js("window.onMoveIn&&window.onMoveIn(" + JSONObject.quote(id) + "," + err.isEmpty() + "," + JSONObject.quote(err) + ")");
            }).start();
        }

        /** 12/30 편집이 다 됐는지 적힌 작은 글 파일 읽기. 화면(웹)에서 읽으면 브라우저 규칙(CORS)에 막혀서 영영 "만드는 중"이던 것 → window.onHttpText(id, code, text) */
        @JavascriptInterface
        public void httpText(final String id, final String url) {
            new Thread(() -> {
                int code = 0; String t = "";
                try {
                    if (!url.startsWith("https://firebasestorage.googleapis.com/")) throw new Exception("주소가 달라요");
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setUseCaches(false);
                    code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    if (in != null) { java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int k; while ((k = in.read(b)) > 0 && bo.size() < 200000) bo.write(b, 0, k); in.close(); t = bo.toString("UTF-8"); }
                } catch (Exception e) { code = 0; t = String.valueOf(e.getMessage()); }
                js("window.onHttpText&&window.onHttpText(" + JSONObject.quote(id) + "," + code + "," + JSONObject.quote(t) + ")");
            }).start();
        }

        /** 12/9 편집 결과(주소)를 폰 갤러리 'Movies/정도 쇼츠'에 저장 → window.onEditSaved(ok, msg) */
        @JavascriptInterface
        public void editSave(final String url, final String fileName) { editSaveTo(url, fileName, ""); }
        /** 12/29 종류 · 이름 폴더까지: Movies/정도 쇼츠/태권도/김도윤/김도윤_태권도_버전1_….mp4 */
        @JavascriptInterface
        public void editSaveTo(final String url, final String fileName, final String sub) {
            StringBuilder sb = new StringBuilder("Movies/정도 쇼츠");
            for (String g : String.valueOf(sub).split("/")) { g = g.replaceAll("[\\\\:*?\"<>|.]", "_").trim(); if (!g.isEmpty()) sb.append("/").append(g); }
            final String dest = sb.toString();
            io.execute(() -> {
                String err = "";
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(20000); c.setReadTimeout(60000);
                    if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
                    v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                    v.put(MediaStore.Video.Media.RELATIVE_PATH, dest);
                    v.put(MediaStore.Video.Media.IS_PENDING, 1);
                    ContentResolver cr = getContentResolver();
                    Uri out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                    if (out == null) throw new Exception("저장 위치를 못 만들었어요");
                    try (InputStream in = c.getInputStream(); OutputStream os = cr.openOutputStream(out)) {
                        byte[] buf = new byte[1024 * 256]; int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    v.clear(); v.put(MediaStore.Video.Media.IS_PENDING, 0); cr.update(out, v, null, null);
                } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                final String fe = err;
                main.post(() -> web.evaluateJavascript("window.onEditSaved&&window.onEditSaved(" + fe.isEmpty() + "," + JSONObject.quote(fe) + ")", null));
            });
        }

        /** 앱 버전 (화면에서 확인용) */
        @JavascriptInterface
        public String appVersion() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ex) { return "?"; }
        }


        /** 구간 자르기·음소거 해서 보내기 (완료되면 window.onKakaoExportDone) */
        @JavascriptInterface
        public boolean shareKakaoEdited(String itemsJson, boolean mute) {
            try { shareEditedImpl(itemsJson, mute); return true; }
            catch (Exception e) { toast("보내기 준비 실패: " + e.getMessage()); return false; }
        }

        @JavascriptInterface
        public boolean shareKakaoText(String idsJson, String text) { pendingText = text == null ? "" : text; return shareKakao(idsJson); }

        @JavascriptInterface
        public boolean shareKakaoEditedText(String itemsJson, boolean mute, String text) { pendingText = text == null ? "" : text; return shareKakaoEdited(itemsJson, mute); }

        @JavascriptInterface
        public void sendText(final String text) { main.post(new Runnable() { @Override public void run() { sendTextToKakao(text); } }); }

        @JavascriptInterface
        public void copy(String text) { copyText(text); toast("복사했어요"); }

        /** 고른 영상들을 카카오톡으로 보내기 (카톡이 없으면 공유 목록) */
        @JavascriptInterface
        public boolean shareKakao(final String idsJson) {
            try {
                JSONArray a = new JSONArray(idsJson);
                final ArrayList<Uri> uris = new ArrayList<>();
                boolean img = false, vid = false;
                for (int k = 0; k < a.length(); k++) {
                    String id = a.getString(k);
                    Uri u = shareUris.get(id);
                    if (u == null) continue;
                    uris.add(u);
                    String m = shareMime.get(id);
                    if (m != null && m.startsWith("image")) img = true; else vid = true;
                }
                if (uris.isEmpty()) return false;
                final String type = img && vid ? "*/*" : (img ? "image/*" : "video/*");
                main.post(new Runnable() {
                    @Override public void run() { sendToKakao(uris, type); }
                });
                return true;
            } catch (Exception e) {
                toast("보내기 실패: " + e.getMessage());
                return false;
            }
        }
    }

    private boolean mediaPermOk() {
        if (Build.VERSION.SDK_INT >= 33) return checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA) js("window.onMediaPerm(" + mediaPermOk() + ")");
    }

    /* ---------- ✂️ 구간 자르기 + 🔇 음소거 해서 보내기 ---------- */

    /**
     * items = [{id, s(시작 ms), e(끝 ms, 0이면 끝까지)}], mute = 소리 빼기
     * 한 개씩 새 영상으로 만든 뒤 한꺼번에 카톡으로 보냄. 원본은 그대로 둠
     */
    private void shareEditedImpl(String itemsJson, final boolean mute) throws Exception {
        JSONArray a = new JSONArray(itemsJson);
        final ArrayDeque<JSONObject> q = new ArrayDeque<>();
        for (int k = 0; k < a.length(); k++) q.add(a.getJSONObject(k));
        final File dir = new File(getCacheDir(), "share");
        if (dir.exists()) { File[] old = dir.listFiles(); if (old != null) for (File f : old) f.delete(); } else dir.mkdirs();
        final ArrayList<Uri> outs = new ArrayList<>();
        final int total = q.size();
        lister.execute(new Runnable() { @Override public void run() { cleanOldShareCopies(); } });
        main.post(new Runnable() { @Override public void run() { exportNext(q, outs, dir, mute, total); } });
    }

    private void exportNext(final ArrayDeque<JSONObject> q, final ArrayList<Uri> outs, final File dir, final boolean mute, final int total) {
        final JSONObject it = q.poll();
        final boolean keep = "cut".equals(dir.getName());   // 직접 자르기: 카톡이 아니라 갤러리에 저장
        if (it == null && keep) { cutSaved(outs); return; }
        if (it == null) {
            if (outs.isEmpty()) { js("window.onKakaoExportDone(false)"); return; }
            sendToKakao(outs, "video/*");
            js("window.onKakaoExportDone(true)");
            return;
        }
        if (keep) js("window.vaultBar&&vaultBar(" + JSONObject.quote("자른 영상 저장하는 중 " + (total - q.size()) + " / " + total) + ")");
        else js("window.onKakaoExportProgress(" + (total - q.size()) + "," + total + ")");
        try {
            String id = it.getString("id");
            Uri src = shareUris.get(id);
            String mime = shareMime.get(id);
            // 12/17 자동 편집 결과(음소거 + 배경음악 · 따라가는 화면)가 있으면 그 영상으로 보냄
            File autoOut = keep ? null : AutoEdit.readyOut(this, AutoEdit.midOf(id));
            if (autoOut != null) { src = Uri.fromFile(autoOut); mime = "video/mp4"; }
            if (src == null) { exportNext(q, outs, dir, mute, total); return; }
            if (mime != null && mime.startsWith("image")) {           // 사진은 그대로
                outs.add(src); exportNext(q, outs, dir, mute, total); return;
            }
            long sMs = it.optLong("s", 0), eMs = it.optLong("e", 0);
            // 남길 구간들 = [시작~끝]에서 '삭제할 구간(cuts)'을 뺀 나머지 (여러 조각이면 이어 붙여서 한 영상으로)
            ArrayList<long[]> segs = new ArrayList<>();
            long cur = Math.max(0, sMs);
            JSONArray cj = it.optJSONArray("cuts");
            if (cj != null) for (int ci = 0; ci < cj.length(); ci++) {
                JSONArray cc = cj.getJSONArray(ci);
                long ca = cc.getLong(0), cz = cc.getLong(1);
                if (ca - cur >= 100) segs.add(new long[]{cur, ca});
                cur = Math.max(cur, cz);
            }
            if (eMs == 0 || eMs - cur >= 100) segs.add(new long[]{cur, eMs > cur ? eMs : 0});   // 끝이 0이면 영상 끝까지
            if (segs.isEmpty()) { toast("남는 부분이 없어요"); exportNext(q, outs, dir, mute, total); return; }
            final ArrayList<EditedMediaItem> pieces = new ArrayList<>();
            for (long[] sg : segs) {
                MediaItem.Builder mb = new MediaItem.Builder().setUri(src);
                if (sg[0] > 0 || sg[1] > 0) {
                    MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(Math.max(0, sg[0]));
                    if (sg[1] > sg[0]) cb.setEndPositionMs(sg[1]);
                    mb.setClippingConfiguration(cb.build());
                }
                // 음소거: 소리 트랙을 아예 빼면 카톡이 영상 처리에서 멈추는 경우가 있어서, 트랙은 두고 소리만 0으로 만듦
                EditedMediaItem.Builder eb = new EditedMediaItem.Builder(mb.build());
                List<AudioProcessor> aps = new ArrayList<>();
                List<androidx.media3.common.Effect> vfx = new ArrayList<>();
                if (it.optBoolean("mute", mute) && autoOut == null) {   // 12/11 영상마다 (줄넘기는 소리 그대로) · 12/17 결과 영상은 이미 배경음악
                    ChannelMixingAudioProcessor silent = new ChannelMixingAudioProcessor();
                    for (int ch = 1; ch <= 8; ch++) silent.putChannelMixingMatrix(new ChannelMixingMatrix(ch, ch, new float[ch * ch]));
                    aps.add(silent);
                }
                // 12/9 화면 크롭 (x,y,w,h: 0~1, 화면 기준) → 영상 좌표(-1~1)로
                String cr = it.optString("crop", "");
                if (!cr.isEmpty()) {
                    String[] cq = cr.split(",");
                    float cx = Float.parseFloat(cq[0]), cy = Float.parseFloat(cq[1]), cw = Float.parseFloat(cq[2]), chh = Float.parseFloat(cq[3]);
                    vfx.add(new androidx.media3.effect.Crop(-1 + 2 * cx, -1 + 2 * (cx + cw), 1 - 2 * (cy + chh), 1 - 2 * cy));
                }
                if (!aps.isEmpty() || !vfx.isEmpty()) eb.setEffects(new Effects(aps, vfx));
                pieces.add(eb.build());
            }
            final String nm = it.optString("name", "video").replaceAll("[\\\\/:*?\"<>|]", "_");
            final File out = new File(dir, nm + "_" + (total - q.size()) + ".mp4");
            Transformer t = new Transformer.Builder(this)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .experimentalSetTrimOptimizationEnabled(true)   // 자를 때 앞부분만 다시 만들고 나머지는 그대로 복사 → 훨씬 빠름
                    .addListener(new Transformer.Listener() {
                        @Override public void onCompleted(Composition composition, ExportResult exportResult) {
                            // 갤러리(동영상 폴더 '카톡보낸영상')에 진짜 파일로 넣어서 그 주소로 보냄
                            // → 갤러리에서 공유하는 것과 똑같아서 카톡이 '전송 중'에서 멈추지 않음
                            lister.execute(new Runnable() {
                                @Override public void run() {
                                    Uri su = null;
                                    try { su = keep ? saveCut(out, nm) : saveShareCopy(out, total - q.size()); } catch (Exception e) { toast(keep ? "저장 실패: " + e.getMessage() : "보내기용 저장 실패: " + e.getMessage()); }
                                    final Uri fsu = su;
                                    main.post(new Runnable() { @Override public void run() {
                                        if (fsu != null) outs.add(fsu);
                                        exportNext(q, outs, dir, mute, total);
                                    } });
                                }
                            });
                        }
                        @Override public void onError(Composition composition, ExportResult exportResult, ExportException e) {
                            toast("영상 하나를 만들지 못했어요: " + e.getMessage());
                            exportNext(q, outs, dir, mute, total);
                        }
                    })
                    .build();
            if (pieces.size() == 1) t.start(pieces.get(0), out.getAbsolutePath());
            else t.start(new Composition.Builder(new EditedMediaItemSequence(ImmutableList.copyOf(pieces), false)).build(), out.getAbsolutePath());
        } catch (Exception e) {
            toast("영상 만들기 실패: " + e.getMessage());
            exportNext(q, outs, dir, mute, total);
        }
    }

    /** 영상과 같이 보낼 문구 (보내기 직전에 화면에서 받아 둠) */
    private String pendingText = "";

    /** 문구를 클립보드에 복사 (카톡은 영상과 글을 한 번에 안 받는 경우가 많아서, 채팅방에서 붙여넣기 하면 됨) */
    private void copyText(String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("문구", text));
        } catch (Exception ignored) {}
    }

    /** 문구만 카톡으로 보내기 */
    private void sendTextToKakao(String text) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(new Intent(i).setPackage(KAKAO)); }
        catch (Exception e) {
            try { startActivity(Intent.createChooser(i, "보낼 앱 고르기")); } catch (Exception e2) { toast("보낼 수 있는 앱이 없어요"); }
        }
    }

    private void sendToKakao(ArrayList<Uri> uris, String type) {
        Intent i;
        if (uris.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.setType(type);
        if (pendingText != null && !pendingText.trim().isEmpty()) {
            copyText(pendingText);   // 영상엔 글을 같이 안 붙임(카톡이 멈출 수 있음) → 채팅방에서 붙여넣기
            toast("문구가 복사됐어요. 채팅방 입력칸을 길게 눌러 '붙여넣기' 하세요");
        }
        ClipData cd = ClipData.newRawUri("media", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(cd);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent kakao = new Intent(i).setPackage(KAKAO);
        try {
            startActivity(kakao);
        } catch (Exception e) {
            try { startActivity(Intent.createChooser(i, "보낼 앱 고르기")); }
            catch (Exception e2) { toast("보낼 수 있는 앱이 없어요"); }
        }
    }

    private static final String[] MEDIA_COLS = {
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.DURATION,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
    };
    /** 영상만 (사진은 빼고) */
    private static final String VIDEO_ONLY = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;

    private final java.util.Set<String> roster = new java.util.HashSet<>();

    private void setRoster(String namesJson) {
        try {
            JSONArray a = new JSONArray(namesJson);
            synchronized (roster) {
                roster.clear();
                for (int k = 0; k < a.length(); k++) { String n = a.optString(k, "").trim(); if (n.length() >= 2) roster.add(n); }
            }
        } catch (Exception ignored) {}
    }

    private static final java.util.regex.Pattern MOVED = java.util.regex.Pattern.compile("_mv(\\d{13})");
    private long takenMs(Cursor c) {
        // 12/30 다른 폰에서 받은 영상은 파일 이름에 적어 둔 처음 찍은 시각을 써요
        try { int ix = c.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME); String dn = ix < 0 ? null : c.getString(ix); if (dn != null) { java.util.regex.Matcher mm = MOVED.matcher(dn); if (mm.find()) return Long.parseLong(mm.group(1)); } } catch (Exception ignored) {}
        long t = c.isNull(3) ? 0 : c.getLong(3);
        if (t <= 0 && !c.isNull(4)) t = c.getLong(4) * 1000L;
        return t;
    }

    private static String plain(String n) { int k = n.indexOf('('); return (k > 0 ? n.substring(0, k) : n).trim(); }
    private static boolean isHangul(char c) { return c >= '가' && c <= '힣'; }

    /** 글자 안에 이름이 '따로' 들어 있는지 (김시우 ≠ 김시우진). 앞뒤가 한글이 아니면 OK */
    private static boolean hasWord(String text, String name) {
        int from = 0;
        while (true) {
            int k = text.indexOf(name, from);
            if (k < 0) return false;
            boolean before = k == 0 || !isHangul(text.charAt(k - 1));
            int e = k + name.length();
            boolean after = e >= text.length() || !isHangul(text.charAt(e));
            if (before && after) return true;
            from = k + 1;
        }
    }

    /**
     * 이 영상이 누구 것인지: 폴더 이름(경로의 어느 단계든) 또는 파일 이름에 명단 이름이 있으면 그 아이.
     * 폴더 이름이 명단 이름과 '똑같으면' 그 아이만 (김시우(유치부) 폴더 → 김시우(유치부)만, 김시우는 아님)
     */
    private java.util.Set<String> ownersOf(String rel, String display) {
        java.util.Set<String> out = new java.util.HashSet<>();
        java.util.Set<String> names;
        synchronized (roster) { names = new java.util.HashSet<>(roster); }
        if (names.isEmpty()) return out;
        if (rel != null) for (String seg : rel.split("/")) {
            seg = seg.trim();
            if (seg.isEmpty()) continue;
            if (names.contains(seg)) { out.add(seg); continue; }
            int before = out.size();
            for (String n : names) if (hasWord(seg, n)) out.add(n);
            // 12/4 예전 폴더 이름과 지금 명단 이름의 괄호가 달라도 (김시우(6~7세) 폴더 ↔ 명단 김시우(유치부) · 김시우 폴더 ↔ 김시우(유치부)) 같은 이름이 명단에 하나뿐이면 그 아이
            if (out.size() == before) { String ps = plain(seg); if (ps.length() >= 2) { String hit = null; int cnt = 0; for (String n : names) if (plain(n).equals(ps)) { hit = n; cnt++; } if (cnt == 1) out.add(hit); } }
        }
        if (out.isEmpty() && display != null) {
            String base = display.contains(".") ? display.substring(0, display.lastIndexOf('.')) : display;
            String head = base.contains("_") ? base.substring(0, base.indexOf('_')) : base;
            if (names.contains(head)) out.add(head);
            else for (String n : names) if (hasWord(base, n)) out.add(n);
        }
        return out;
    }

    private String kidsJson() throws Exception {
        Map<String, long[]> m = new HashMap<>(); // 이름 -> [개수, 마지막 촬영 ms]
        Uri base = MediaStore.Files.getContentUri("external");
        try (Cursor c = getContentResolver().query(base, MEDIA_COLS, VIDEO_ONLY, null, null)) {
            if (c != null) while (c.moveToNext()) {
                for (String n : ownersOf(c.getString(1), c.getString(8))) {
                    long[] v = m.get(n);
                    if (v == null) { v = new long[]{0, 0}; m.put(n, v); }
                    v[0]++;
                    v[1] = Math.max(v[1], takenMs(c));
                }
            }
        }
        JSONArray a = new JSONArray();
        for (Map.Entry<String, long[]> e : m.entrySet()) {
            JSONObject o = new JSONObject();
            o.put("n", e.getKey()); o.put("cnt", e.getValue()[0]); o.put("last", e.getValue()[1]);
            a.put(o);
        }
        return a.toString();
    }

    private static final java.util.regex.Pattern STAMP = java.util.regex.Pattern.compile("_(\\d{8}_\\d{6})");
    private String mediaJson(String name) throws Exception {
        Uri base = MediaStore.Files.getContentUri("external");
        SimpleDateFormat df = new SimpleDateFormat("M/d (E) HH:mm", Locale.KOREA);
        // 이름 글자(괄호 앞)가 경로나 파일 이름에 들어 있는 영상만 먼저 추린 뒤, 정확히 다시 확인
        String key = name.contains("(") ? name.substring(0, name.indexOf('(')) : name;
        String sel = VIDEO_ONLY + " AND (" + MediaStore.Files.FileColumns.RELATIVE_PATH + " LIKE ? OR " + MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?)";
        String like = "%" + key + "%";
        List<JSONObject> list = new ArrayList<>();
        try (Cursor c = getContentResolver().query(base, MEDIA_COLS, sel, new String[]{like, like}, null)) {
            if (c != null) while (c.moveToNext()) {
                if (!ownersOf(c.getString(1), c.getString(8)).contains(name)) continue;
                long id = c.getLong(0);
                Uri u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                String k = "k" + id;
                shareUris.put(k, u);
                shareMime.put(k, c.isNull(7) ? "video/mp4" : c.getString(7));
                long t = takenMs(c);
                JSONObject o = new JSONObject();
                o.put("id", k); o.put("ms", t); o.put("date", t > 0 ? df.format(new Date(t)) : "");
                o.put("video", true);
                java.util.regex.Matcher st = STAMP.matcher(String.valueOf(c.getString(8))); if (st.find()) o.put("stamp", st.group(1));   // 12/31 같이 찍은 아이끼리 묶을 때
                o.put("dur", c.isNull(5) ? 0 : c.getLong(5));
                o.put("mb", c.isNull(6) ? 0 : Math.round(c.getLong(6) / 1048576.0 * 10) / 10.0);
                String rel = c.getString(1);
                o.put("folder", rel == null ? "" : rel.replaceAll("/+$", ""));
                list.add(o);
            }
        }
        // 찍은 시간 최신순, 미리보기는 최근 60개까지만 (느려지지 않게)
        java.util.Collections.sort(list, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("ms"), x.optLong("ms")); }
        });
        for (int k = 0; k < list.size() && k < 60; k++) {
            JSONObject o = list.get(k);
            try {
                Bitmap th = getContentResolver().loadThumbnail(shareUris.get(o.getString("id")), new Size(240, 240), null);
                o.put("thumb", b64(th));
            } catch (Exception ignored) {}
        }
        return new JSONArray(list).toString();
    }

    /* ====================== 촬영 ====================== */

    private SharedPreferences cfg() { return getSharedPreferences("cfg", MODE_PRIVATE); }
    private JSONArray songList() {
        try {
            String raw = cfg().getString("songs", null);
            if (raw == null) {
                JSONArray a = new JSONArray();
                a.put(new JSONObject().put("id", "b1").put("name", "기본 노래 1").put("uri", "asset:songs/song01.mp3"));
                cfg().edit().putString("songs", a.toString()).apply();
                return a;
            }
            return new JSONArray(raw);
        } catch (Exception e) { return new JSONArray(); }
    }
    private JSONObject selectedSong() {
        String id = cfg().getString("songSel", "");
        if (id.isEmpty()) return null;
        try { JSONArray a = songList(); for (int k = 0; k < a.length(); k++) if (id.equals(a.getJSONObject(k).optString("id"))) return a.getJSONObject(k); } catch (Exception ignored) {}
        return null;
    }
    private void onSongResult(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        java.util.ArrayList<Uri> us = new java.util.ArrayList<>();
        if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) us.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) us.add(data.getData());
        JSONArray a = songList(); int n = 0;
        for (Uri u : us) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                String nm = "노래";
                try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst()) nm = c.getString(0); }
                nm = nm.replaceAll("\\.[A-Za-z0-9]+$", "");
                a.put(new JSONObject().put("id", "s" + System.currentTimeMillis() + "_" + n).put("name", nm).put("uri", u.toString()));
                n++;
            } catch (Exception ignored) {}
        }
        cfg().edit().putString("songs", a.toString()).apply();
        web.evaluateJavascript("window.onSongs&&window.onSongs(" + n + ")", null);
    }

    private void startRecord(String name) {
        // 앱 안 촬영 화면 (노래 같이 틀기 · 완료를 눌러야 저장)
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
            File dir = new File(getCacheDir(), "videos");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "tmp_" + stamp + ".mp4");
            Intent i = new Intent(this, RecordActivity.class);
            i.putExtra(RecordActivity.EX_PATH, f.getAbsolutePath());
            i.putExtra(RecordActivity.EX_NAME, name);
            i.putExtra(RecordActivity.EX_MODE, cfg().getString("mode", "tkd"));
            if (prefs.getString("names", null) != null) i.putExtra(RecordActivity.EX_NAMES, prefs.getString("names", null));
            i.putExtra(RecordActivity.EX_JUDGE, "jump".equals(cfg().getString("mode", "tkd")) && cfg().getBoolean("judge", false));
            JSONObject sg = selectedSong();
            if (sg != null) { i.putExtra(RecordActivity.EX_SONG, sg.optString("uri")); i.putExtra(RecordActivity.EX_SONGNAME, sg.optString("name")); long[] tr = trimOf(sg.optString("uri")); i.putExtra("trimS", tr[0]); i.putExtra("trimE", tr[1]); }
            prefs.edit().putString("path", f.getAbsolutePath()).putString("name", name).putBoolean("sys", false)
                    .putLong("at", System.currentTimeMillis()).apply();
            startActivityForResult(i, REQ_VIDEO);
            return;
        } catch (Exception e) {
            toast("앱 촬영 화면을 못 열어서 기본 카메라로 찍어요");
        }
        startSystemRecord(name);
    }

    private void startSystemRecord(String name) {
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
            File dir = new File(getCacheDir(), "videos");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "tmp_" + stamp + ".mp4");
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);

            Intent i = new Intent(MediaStore.ACTION_VIDEO_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.setClipData(ClipData.newRawUri("video", uri));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);

            List<ResolveInfo> list = getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo ri : list) {
                grantUriPermission(ri.activityInfo.packageName, uri,
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }

            prefs.edit().putString("path", f.getAbsolutePath()).putString("name", name).putBoolean("sys", true)
                    .putLong("at", System.currentTimeMillis()).apply();
            startActivityForResult(i, REQ_VIDEO);
        } catch (Exception e) {
            toast("카메라를 열 수 없어요: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_AUD_PICK) { onAudPick(resultCode, data); return; }
        if (requestCode == REQ_ANY_PICK || requestCode == REQ_ANY_CAM) { onAnyPick(resultCode, data); return; }
        if (requestCode == REQ_ANY_CLIP) { onAnyClip(resultCode, data); return; }
        if (requestCode == REQ_SPLIT) { splitTell(); return; }
        if (requestCode == REQ_SPLIT_PICK) { if (resultCode == RESULT_OK && data != null && data.getData() != null) { Uri u = data.getData(); try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {} splitStart(u, null); } return; }
        if (requestCode == REQ_AUD_CLIP) { onAudClip(resultCode, data); return; }
        if (requestCode == REQ_CLIP) {
            if (resultCode == RESULT_OK && data != null) {
                String js = "window.onClipEdited&&window.onClipEdited(" + JSONObject.quote(String.valueOf(data.getStringExtra(ClipEditActivity.EX_ID))) + ","
                        + data.getLongExtra(ClipEditActivity.EX_S, 0) + "," + data.getLongExtra(ClipEditActivity.EX_E, 0) + ","
                        + data.getStringExtra(ClipEditActivity.EX_CUTS) + "," + JSONObject.quote(String.valueOf(data.getStringExtra(ClipEditActivity.EX_MODE))) + "," + JSONObject.quote(String.valueOf(data.getStringExtra(ClipEditActivity.EX_CROP) == null ? "" : data.getStringExtra(ClipEditActivity.EX_CROP))) + ")";
                web.evaluateJavascript(js, null);
            }
            return;
        }
        if (requestCode == REQ_VIDEO) onVideoResult(resultCode, data);
        else if (requestCode == REQ_PICK) onPickResult(resultCode, data);
        else if (requestCode == REQ_SONG) onSongResult(resultCode, data);
        else if (requestCode == REQ_IMPORT_PICK) onImportPick(resultCode, data);
        else if (requestCode == REQ_IMPORT) onImportResult(resultCode, data);
        else if (requestCode == REQ_RESYNC) onResyncPick(resultCode, data);
        else if (requestCode == REQ_OWN) { if (ownJobs != null && resultCode == RESULT_OK) ownRun(ownJobs); else { if (ownJobs != null) ownFail += ownJobs.length(); ownEnd(); } }
        else if (requestCode == REQ_TRASH) js("window.onTrashDone&&window.onTrashDone(" + (resultCode == RESULT_OK) + ")");
        else if (requestCode == REQ_FILE && fileCb != null) {
            Uri u = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
            fileCb.onReceiveValue(u != null ? new Uri[]{u} : null);
            fileCb = null;
        }
    }

    /* ---------- 1/1 여러 명 찍은 영상을 아이별로 나누기 (KidSplitActivity) ---------- */
    private String splitKind = "태권도", splitNames = "[]";
    private void splitTell() { js("window.onSplit&&window.onSplit()"); }
    private void splitStart(Uri u, String pid) {
        Intent i = new Intent(this, KidSplitActivity.class);
        if (u != null) i.putExtra(KidSplitActivity.EX_SRC, u.toString());
        if (pid != null) i.putExtra(KidSplitActivity.EX_PID, pid);
        i.putExtra(KidSplitActivity.EX_KIND, splitKind); i.putExtra(KidSplitActivity.EX_NAMES, splitNames);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(i, REQ_SPLIT); } catch (Exception e) { toast("나누기 화면을 열 수 없어요: " + e.getMessage()); }
    }

    /* ---------- 12/29 올린 영상 직접 자르기 ---------- */
    private final ArrayDeque<Uri> cutQ = new ArrayDeque<>();
    private final ArrayList<JSONObject> cutDone = new ArrayList<>();
    private int cutTotal = 0; private String cutName = "", cutKind = "";
    private void cutNext() {
        if (cutQ.isEmpty()) {
            if (cutDone.isEmpty()) { toast("저장한 영상이 없어요"); return; }
            final ArrayDeque<JSONObject> q = new ArrayDeque<>(cutDone); cutDone.clear();
            File dir = new File(getCacheDir(), "cut"); dir.mkdirs();
            File[] old = dir.listFiles(); if (old != null) for (File f : old) f.delete();
            toast("자른 영상을 저장하는 중이에요");
            exportNext(q, new ArrayList<>(), dir, false, q.size());
            return;
        }
        Uri u = cutQ.peek();
        Intent i = new Intent(this, ClipEditActivity.class);
        i.putExtra(ClipEditActivity.EX_ID, "cut");
        i.putExtra(ClipEditActivity.EX_URI, u.toString());
        i.putExtra(ClipEditActivity.EX_DUR, 0L); i.putExtra(ClipEditActivity.EX_S, 0L); i.putExtra(ClipEditActivity.EX_E, 0L);
        i.putExtra(ClipEditActivity.EX_CUTS, "[]"); i.putExtra(ClipEditActivity.EX_ALL, false); i.putExtra(ClipEditActivity.EX_NAV, ""); i.putExtra(ClipEditActivity.EX_CROP, "");
        i.putExtra("mute", false);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(i, REQ_ANY_CLIP); } catch (Exception e) { toast("자르기 화면을 열 수 없어요"); }
    }
    private void onAnyClip(int resultCode, Intent d) {
        Uri u = cutQ.poll(); if (u == null) return;
        if (resultCode == RESULT_OK && d != null) try {
            String id = "cut" + (cutTotal - cutQ.size());
            shareUris.put(id, u); shareMime.put(id, "video/mp4");
            JSONObject o = new JSONObject(); o.put("id", id); o.put("keep", true); o.put("name", "정도편집_" + new java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US).format(new java.util.Date()));
            o.put("s", d.getLongExtra(ClipEditActivity.EX_S, 0)); o.put("e", d.getLongExtra(ClipEditActivity.EX_E, 0));
            o.put("cuts", new JSONArray(String.valueOf(d.getStringExtra(ClipEditActivity.EX_CUTS)))); String cr = d.getStringExtra(ClipEditActivity.EX_CROP); o.put("crop", cr == null ? "" : cr);
            cutDone.add(o);
        } catch (Exception e) { toast("자른 내용을 못 읽었어요: " + e.getMessage()); }
        cutNext();
    }
    private void cutSaved(final ArrayList<Uri> outs) {
        js("window.vaultBar&&vaultBar('')");
        if (outs.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle(outs.size() + "개 저장했어요").setMessage((cutName.isEmpty() ? "갤러리의 '정도 편집' 폴더에 있어요." : cutName + " · " + (cutKind.isEmpty() ? "수업" : cutKind) + " 앨범에 넣었어요.") + " 원본은 그대로예요.")
                .setPositiveButton("확인", null).setNegativeButton("카톡으로 보내기", (d, w) -> { pendingText = ""; sendToKakao(outs, "video/*"); }).show();
    }
    private Uri saveCut(File f, String name) throws Exception {
        if (!cutName.isEmpty()) { Uri a; try (InputStream in = new java.io.FileInputStream(f)) { a = copyToAlbum(in, cutName, "줄넘기".equals(cutKind) || "태권도".equals(cutKind) ? cutKind : "수업", System.currentTimeMillis()); } f.delete(); return a; }
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4"); v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/정도 편집"); v.put(MediaStore.Video.Media.IS_PENDING, 1);
        ContentResolver cr = getContentResolver(); Uri o = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (o == null) throw new Exception("저장 위치를 못 만들었어요");
        try (InputStream in = new java.io.FileInputStream(f); OutputStream os = cr.openOutputStream(o)) { byte[] b = new byte[1 << 18]; int n; while ((n = in.read(b)) > 0) os.write(b, 0, n); }
        catch (Exception e) { cr.delete(o, null, null); throw e; }
        v.clear(); v.put(MediaStore.Video.Media.IS_PENDING, 0); cr.update(o, v, null, null); f.delete(); return o;
    }

    /* ---------- 12/28 자동 편집: 갤러리에서 아무 영상이나 (아이 이름과 상관없음) → window.onAnyPick([{uri,name,dur,th}]) ---------- */
    private void onAnyPick(int resultCode, Intent data) {
        final List<Uri> us = new ArrayList<>();
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) us.add(data.getClipData().getItemAt(k).getUri());
            else if (data.getData() != null) us.add(data.getData());
        }
        if (us.isEmpty()) return;
        for (Uri u : us) try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        lister.execute(() -> {
            JSONArray out = new JSONArray();
            for (Uri u : us) {
                JSONObject o = new JSONObject(); MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    o.put("uri", u.toString()); o.put("name", "");
                    try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst() && !c.isNull(0)) o.put("name", c.getString(0)); } catch (Exception ignored) {}
                    r.setDataSource(this, u); String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION); o.put("dur", d == null ? 0 : Long.parseLong(d));
                    android.graphics.Bitmap b = r.getFrameAtTime(Math.min(1500000L, o.getLong("dur") * 500L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (b != null) { float k = 220f / Math.max(b.getWidth(), b.getHeight()); android.graphics.Bitmap s = android.graphics.Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true); java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); s.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, bo); o.put("th", "data:image/jpeg;base64," + android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)); }
                } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
                out.put(o);
            }
            main.post(() -> js("window.onAnyPick&&window.onAnyPick(" + out + ")"));
        });
    }

    /* ---------- 예전에 찍은 영상 노래 다시 맞추기 ---------- */
    private final ArrayDeque<Uri> rsq = new ArrayDeque<>();
    private int rsTotal = 0, rsOk = 0;
    private void onResyncPick(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        List<Uri> us = new ArrayList<>();
        if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) us.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) us.add(data.getData());
        if (us.isEmpty()) return;
        rsq.addAll(us); rsTotal = us.size(); rsOk = 0;
        toast("노래 다시 맞추는 중... " + rsTotal + "개");
        resyncNext();
    }
    /** 노래별 앞 · 뒤 자르기 (ms): [앞에서 자를 시간, 노래 몇 ms에서 끝 (0 = 끝까지)] */
    private long[] trimOf(String uri) {
        try { String[] v = cfg().getString("trim|" + uri, "0,0").split(","); return new long[]{Long.parseLong(v[0]), Long.parseLong(v[1])}; } catch (Exception e) { return new long[]{0, 0}; }
    }
    private long oldOfsMs() { long o = cfg().getLong("oldOfs", -1); if (o < 0) o = 450; return Math.max(0, o + cfg().getLong("syncMs", 0)); }
    private void resyncNext() {
        final Uri u = rsq.poll();
        if (u == null) { final int ok = rsOk, tot = rsTotal; main.post(() -> { toast("노래 다시 맞추기 끝 · " + ok + " / " + tot + "개"); web.evaluateJavascript("window.onResyncDone&&window.onResyncDone(" + ok + "," + tot + ")", null); }); return; }
        main.post(() -> {
            try {
                JSONObject sg = selectedSong();
                String su = sg.optString("uri"); if (su.startsWith("asset:")) su = "asset:///" + su.substring(6);
                long[] tr = trimOf(sg.optString("uri"));
                long clip = oldOfsMs() + tr[0];
                MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip);
                if (tr[1] > tr[0]) cb.setEndPositionMs(clip - tr[0] + tr[1]);
                MediaItem vmi = new MediaItem.Builder().setUri(u).setClippingConfiguration(cb.build()).build();
                EditedMediaItem item = new EditedMediaItem.Builder(vmi).setRemoveAudio(true).build();
                MediaItem smi = tr[0] > 0 ? new MediaItem.Builder().setUri(su).setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(tr[0]).build()).build() : MediaItem.fromUri(su);
                EditedMediaItem song = new EditedMediaItem.Builder(smi).setRemoveVideo(true).build();
                Composition comp = new Composition.Builder(new EditedMediaItemSequence(item), new EditedMediaItemSequence(ImmutableList.of(song), true)).build();
                File dir = new File(getCacheDir(), "videos"); if (!dir.exists()) dir.mkdirs();
                final File out = new File(dir, "resync_" + System.nanoTime() + ".mp4");
                Transformer t = new Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
                        .addListener(new Transformer.Listener() {
                            @Override public void onCompleted(Composition c, ExportResult r) { io.execute(() -> { try { replaceVideo(u, out); rsOk++; } catch (Exception e) { toast("저장 실패: " + e.getMessage()); } out.delete(); resyncNext(); }); }
                            @Override public void onError(Composition c, ExportResult r, ExportException e) { out.delete(); toast("한 개를 못 맞췄어요: " + e.getMessage()); resyncNext(); }
                        }).build();
                t.start(comp, out.getAbsolutePath());
            } catch (Exception e) { toast("한 개를 못 맞췄어요: " + e.getMessage()); io.execute(this::resyncNext); }
        });
    }
    /** 고친 영상을 원래 영상 자리(같은 앨범 · 같은 이름)에 넣고 원래 것은 지워요 */
    private void replaceVideo(Uri src, File f) throws Exception {
        ContentResolver cr = getContentResolver();
        Uri mu = src;
        try { Uri m = MediaStore.getMediaUri(this, src); if (m != null) mu = m; } catch (Exception ignored) {}
        String name = "resync_" + System.currentTimeMillis() + ".mp4", rel = "Movies/" + ROOT; long taken = System.currentTimeMillis();
        try (Cursor c = cr.query(mu, new String[]{MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.DATE_TAKEN}, null, null, null)) {
            if (c != null && c.moveToFirst()) { if (c.getString(0) != null) name = c.getString(0); if (c.getString(1) != null) rel = c.getString(1); if (c.getLong(2) > 0) taken = c.getLong(2); }
        } catch (Exception ignored) {}
        boolean deleted = false;
        try { deleted = cr.delete(mu, null, null) > 0; } catch (Exception ignored) {}
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, deleted ? name : name.replaceAll("\\.mp4$", "") + "_노래맞춤.mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, rel);
        v.put(MediaStore.Video.Media.DATE_TAKEN, taken);
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (out == null) throw new Exception("저장 위치를 만들지 못했어요");
        try (InputStream in = new FileInputStream(f); OutputStream os = cr.openOutputStream(out)) {
            byte[] buf = new byte[1024 * 256]; int n; while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (Exception e) { cr.delete(out, null, null); throw e; }
        ContentValues d = new ContentValues(); d.put(MediaStore.Video.Media.IS_PENDING, 0); cr.update(out, d, null, null);
    }

    private void onImportPick(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null || data.getData() == null) { web.evaluateJavascript("window.onNativeCanceled()", null); return; }
        Uri u = data.getData();
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
        prefs.edit().putString("impUri", u.toString()).apply();
        Intent i = new Intent(this, RecordActivity.class);
        i.putExtra(RecordActivity.EX_IMPORT, u.toString());
        i.putExtra(RecordActivity.EX_NAMES, prefs.getString("impNames", "[]"));
        i.putExtra(RecordActivity.EX_MODE, cfg().getString("mode", "tkd"));
        i.putExtra(RecordActivity.EX_PATH, new File(getCacheDir(), "unused.mp4").getAbsolutePath());
        JSONObject sg = selectedSong();
        if (sg != null) { i.putExtra(RecordActivity.EX_SONG, sg.optString("uri")); i.putExtra("trimS", trimOf(sg.optString("uri"))[0]); }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(i, REQ_IMPORT);
    }

    private void onImportResult(int resultCode, Intent data) {
        String us = prefs.getString("impUri", null), nj = prefs.getString("impNames", "[]");
        prefs.edit().remove("impUri").remove("impNames").apply();
        if (resultCode != RESULT_OK || us == null || data == null) { web.evaluateJavascript("window.onNativeCanceled()", null); return; }
        Uri src = Uri.parse(us);
        long at = System.currentTimeMillis();
        // 영상에 찍힌 날짜가 있으면 그 날짜로 표시
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try { r.setDataSource(this, src); String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
            if (d != null && d.length() >= 15) { SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US); f.setTimeZone(java.util.TimeZone.getTimeZone("UTC")); Date dd = f.parse(d.substring(0, 15)); if (dd != null && dd.getTime() > 0) at = dd.getTime(); }
        } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
        JSONObject sg = selectedSong();
        try {
            JSONArray ns = new JSONArray(nj), rs = new JSONArray(data.getStringExtra(RecordActivity.EX_RECTS));
            int n = Math.min(ns.length(), rs.length()); List<Job> grp = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                JSONArray q = rs.getJSONArray(k);
                Job g = new Job(); grp.add(g); g.name = ns.getString(k); g.kind = modeKind(); g.dateMs = at; g.src = src; g.song = sg != null ? sg.optString("uri") : null; g.replace = cfg().getBoolean("impRep", false);
                g.vStart = data.getLongExtra("impStart", 0); g.vEnd = data.getLongExtra("impEnd", 0);
                g.crop = new float[]{(float) q.getDouble(0), (float) q.getDouble(1), (float) q.getDouble(2), (float) q.getDouble(3)};
                if (n == 1 && g.crop[0] <= 0.005f && g.crop[1] <= 0.005f && g.crop[2] >= 0.995f && g.crop[3] >= 0.995f) g.crop = null;
            }
            newFollow(src, grp, data.getLongExtra("impStart", 0), false); jobs.addAll(grp);
            toast("저장 중... " + n + "명" + (n > 1 ? " 칸마다 나눠서" : "") + " 저장해요");
            nextJob();
        } catch (Exception e) { toast("가져오기 실패: " + e.getMessage()); }
    }

    private static void setJudge(Job j, JSONArray o) {
        try {
            j.miss = o.getInt(0); j.jumps = o.getInt(1);
            JSONArray mt = o.optJSONArray(2), jt = o.optJSONArray(3);
            if (mt != null && jt != null) { j.missT = new long[mt.length()]; for (int i = 0; i < mt.length(); i++) j.missT[i] = mt.getLong(i);
                j.jumpT = new long[jt.length()]; for (int i = 0; i < jt.length(); i++) j.jumpT[i] = jt.getLong(i); }
        } catch (Exception ignored) {}
    }

    /** 줄넘기 판정 숫자: 영상 시간에 맞춰 "걸림 N · M개", 걸린 순간엔 1초 동안 빨갛게 */
    private class JudgeOverlay extends BitmapOverlay {
        final long[] mt, jt; final int frameH; final long add; String key = ""; Bitmap bmp;
        JudgeOverlay(long[] mt, long[] jt, int frameH, long add) { this.mt = mt; this.jt = jt; this.frameH = frameH; this.add = add; }
        @Override public Bitmap getBitmap(long presentationTimeUs) {
            long ms = presentationTimeUs / 1000 + add; int m = 0, jn = 0; boolean flash = false;
            for (long x : mt) if (x <= ms) { m++; if (ms - x < 1000) flash = true; }
            for (long x : jt) if (x <= ms) jn++;
            String k = m + "|" + jn + "|" + flash;
            if (!k.equals(key) || bmp == null) { key = k; bmp = judgeBitmap((flash ? "걸림! " : "걸림 ") + m + "번  ·  " + jn + "개", frameH, flash); }
            return bmp;
        }
    }
    private Bitmap judgeBitmap(String text, int frameH, boolean red) {
        float size = Math.max(22f, frameH * 0.045f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setTextSize(size); p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        Rect b = new Rect(); p.getTextBounds(text, 0, text.length(), b);
        int pad = (int) (size * 0.4f), bw = b.width() + pad * 2, bh = (int) (size * 1.4f) + pad;
        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG); bg.setColor(red ? Color.argb(220, 226, 72, 80) : Color.argb(150, 11, 16, 32));
        c.drawRoundRect(new RectF(0, 0, bw, bh), pad, pad, bg);
        p.setColor(Color.WHITE); c.drawText(text, pad - b.left, bh / 2f - (p.descent() + p.ascent()) / 2f, p);
        return bmp;
    }

    /** since(ms) 뒤에 카메라 폴더(DCIM)에 생긴 가장 새 영상 */
    private Uri newestCameraVideo(long since) {
        try (Cursor c = getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, new String[]{MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_ADDED},
                MediaStore.Video.Media.RELATIVE_PATH + " LIKE ? AND " + MediaStore.Video.Media.DATE_ADDED + " >= ?", new String[]{"DCIM/%", String.valueOf(since / 1000)}, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
        } catch (Exception ignored) {}
        return null;
    }

    private boolean sysConfirmed = false;
    private void onVideoResult(int resultCode, Intent data) {
        // 12/7 삼성(기본) 카메라로 찍은 경우: 멈추기만 해도 '저장'으로 돌아와서 버릴 영상이 쌓였어요 → 저장할지 꼭 물어봐요
        if (prefs.getBoolean("sys", false) && resultCode == RESULT_OK && !sysConfirmed) {
            final String nm = prefs.getString("name", "");
            new AlertDialog.Builder(this).setCancelable(false)
                    .setMessage(nm + " 영상을 저장할까요?\n중간에 멈췄거나 틀린 영상이면 [버리기]를 눌러 주세요.")
                    .setPositiveButton("저장", (d, w) -> { sysConfirmed = true; try { onVideoResult(resultCode, data); } finally { sysConfirmed = false; } })
                    .setNegativeButton("버리기", (d, w) -> { String p = prefs.getString("path", null); if (p != null) new File(p).delete(); prefs.edit().clear().apply(); web.evaluateJavascript("window.onNativeCanceled()", null); toast("버렸어요 · 다시 찍어 주세요"); })
                    .show();
            return;
        }
        String path = prefs.getString("path", null);
        final String name = prefs.getString("name", "");
        long at = prefs.getLong("at", System.currentTimeMillis());
        boolean replace = prefs.getBoolean("replace", false), grpRep = prefs.getBoolean("grpRep", false);
        String namesJson = prefs.getString("names", null);
        prefs.edit().clear().apply();
        if (path == null) return;
        final File f = new File(path);

        Job j = new Job();
        j.name = name;
        j.kind = modeKind();
        j.dateMs = at;
        j.replace = replace;
        if (data != null) { String sgu = data.getStringExtra(RecordActivity.EX_SONG); if (sgu != null && !sgu.isEmpty()) j.song = sgu; j.songOfs = data.getLongExtra(RecordActivity.EX_SONGOFS, 0); long oo = data.getLongExtra("oldOfs", -1); if (oo >= 0) cfg().edit().putLong("oldOfs", oo).apply(); }
        JSONArray missA = null;
        try { String ms = data != null ? data.getStringExtra(RecordActivity.EX_MISS) : null; if (ms != null) { missA = new JSONArray(ms); if (missA.length() > 0) setJudge(j, missA.getJSONArray(0));  } } catch (Exception ignored) {}
        if (resultCode != RESULT_OK) {
            // 촬영 도중 멈추거나 뒤로 가기/취소 → 저장하지 않음
            f.delete();
            web.evaluateJavascript("window.onNativeCanceled()", null);
            return;
        }
        if (f.exists() && f.length() > 0) {
            j.src = Uri.fromFile(f);
            j.temp = f;
        } else if (data != null && data.getData() != null) {
            // 카메라 앱이 우리 파일을 무시하고 자기 위치에 저장한 경우 → 그 영상을 가져와서 이름 붙여 저장
            f.delete();
            j.src = data.getData();
        } else {
            f.delete();
            // 12/4 기본 카메라가 우리 파일도 안 쓰고 주소도 안 돌려주면(삼성 카메라) → 방금 카메라 폴더에 생긴 영상을 찾아서 그 아이 이름으로 저장
            Uri recent = newestCameraVideo(at - 5000);
            if (recent != null) j.src = recent;
            else {
                web.evaluateJavascript("window.onNativeCanceled()", null);
                if (resultCode != RESULT_CANCELED) toast("촬영 파일이 만들어지지 않았어요 (코드 " + resultCode + ")");
                return;
            }
        }
        // 여러 명 같이 찍기 → 칸마다 잘라서 아이별로 따로 저장 (원본 임시 파일은 마지막 아이 저장 후 지움)
        try {
            String rj = data != null ? data.getStringExtra(RecordActivity.EX_RECTS) : null;
            final boolean single = namesJson == null;   // 한 명 찍기도 칸이 있어요 (12/4)
            if (single && rj != null && name != null && !name.isEmpty()) namesJson = new JSONArray().put(name).toString();
            if (namesJson != null && rj != null) {
                JSONArray ns = new JSONArray(namesJson), rs = new JSONArray(rj);
                int n = Math.min(ns.length(), rs.length());
                if (n >= 1) {
                    List<Job> grp = new ArrayList<>();
                    for (int k = 0; k < n; k++) {
                        JSONArray q = rs.getJSONArray(k);
                        Job g = new Job(); g.name = ns.getString(k); g.kind = j.kind; g.dateMs = at; g.replace = single ? replace : grpRep; g.src = j.src; g.song = j.song; g.songOfs = j.songOfs;
                        if (missA != null && k < missA.length()) setJudge(g, missA.getJSONArray(k));
                        g.crop = new float[]{(float) q.getDouble(0), (float) q.getDouble(1), (float) q.getDouble(2), (float) q.getDouble(3)};
                        if (n == 1 && g.crop[0] <= 0.005f && g.crop[1] <= 0.005f && g.crop[2] >= 0.995f && g.crop[3] >= 0.995f) g.crop = null;   // 화면 가득 = 자르지 않음
                        g.temp = k == n - 1 ? j.temp : null;
                        grp.add(g);
                    }
                    newFollow(j.src, grp, 0, true); jobs.addAll(grp);
                    toast(n == 1 ? "저장 중... (칸만큼 잘라서 · 날짜 표시 넣는 중)" : "저장 중... " + n + "명 칸마다 나눠서 저장해요");
                    nextJob();
                    return;
                }
            }
        } catch (Exception e) { toast("칸 나누기 실패 → 한 영상으로 저장해요: " + e.getMessage()); }
        toast("저장 중... (날짜 표시 넣는 중)");
        jobs.add(j);
        nextJob();
    }

    /* ====================== 날짜 넣어서 앨범에 저장 ====================== */

    private void nextJob() {
        if (working) return;
        final Job j = jobs.poll();
        if (j == null) return;
        working = true;
        if (j.id != null) {
            // 영상 분류(업로드)로 정리하는 경우: 날짜 표시 없이 원본 그대로 복사 저장
            plainSave(j, null);
            return;
        }
        if (j.fol != null && !j.fol.done) { io.execute(() -> { runFollow(j.fol); main.post(() -> saveNow(j)); }); return; }
        saveNow(j);
    }
    private void saveNow(Job j) {
        try {
            stampAndSave(j);
        } catch (Throwable t) {
            // 날짜 넣기를 못 하면 원본 그대로라도 저장
            plainSave(j, "날짜 표시 실패: " + t.getMessage());
        }
    }

    private void jobDone(final Job j, final boolean ok) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (j.temp != null) j.temp.delete();
                if (j.id == null) {
                    if (ok && j.miss >= 0) web.evaluateJavascript("window.onJudge&&window.onJudge(" + JSONObject.quote(j.name) + "," + j.miss + "," + j.jumps + ")", null);
                    if (ok) web.evaluateJavascript("window.onNativeSaved(" + JSONObject.quote(j.name) + "," + j.replace + ")", null);
                } else {
                    web.evaluateJavascript("window.onSortSaved(" + JSONObject.quote(j.id) + "," + ok + "," + jobs.size() + ")", null);
                }
                working = false;
                nextJob();
            }
        });
    }

    private void plainSave(final Job j, final String why) {
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream in = getContentResolver().openInputStream(j.src);
                    afterShotSaved(j, copyToAlbum(in, j.name, j.kind, j.dateMs));
                    if (why != null) toast(why + " → 원본 그대로 저장했어요");
                    jobDone(j, true);
                } catch (Exception e) {
                    toast("앨범 저장 실패: " + e.getMessage());
                    jobDone(j, false);
                }
            }
        });
    }

    /** 저장할 때 영상 앞에서 잘라 내는 시간(ms) — stampAndSave 의 vClip 과 같은 계산 */
    private long followSkip(Job j) {
        boolean has = j.song != null && !j.song.isEmpty(), with = (j.vStart >= 0 || cfg().getBoolean("mute", true)) && has;
        long[] tr = has ? trimOf(j.song) : new long[]{0, 0};
        long ofs = with ? j.songOfs + (j.vStart >= 0 ? 0 : cfg().getLong("syncMs", 0)) : has ? j.songOfs : 0;
        if (j.vStart >= 0) ofs = j.vStart - tr[0];
        return j.vStart >= 0 && !has ? j.vStart : Math.max(0, ofs + tr[0]);
    }

    private void stampAndSave(final Job j) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        int w = 1920, h = 1080, rot = 0, br = 0;
        try {
            r.setDataSource(this, j.src);
            w = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 1920);
            h = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 1080);
            rot = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
            br = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE), 0);
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
        int dispH = (rot % 180 == 0) ? h : w;
        int dispW = (rot % 180 == 0) ? w : h;
        int bitrate = br > 0 ? Math.max(4_000_000, Math.min(40_000_000, br)) : 12_000_000;
        ImmutableList.Builder<Effect> fx = ImmutableList.builder();
        if (j.crop != null) {
            // 이 아이 칸만 잘라내기 (Crop 좌표: -1~1, 위가 +1)
            float x0 = clamp01(j.crop[0]), y0 = clamp01(j.crop[1]), x1 = clamp01(j.crop[2]), y1 = clamp01(j.crop[3]);
            if (x1 - x0 < 0.05f || y1 - y0 < 0.05f) throw new IllegalArgumentException("칸이 너무 작아요");
            final PersonTrack.Path path = j.fol != null && j.fol.res != null ? j.fol.res[j.folI] : null;
            int cw = Math.max(2, Math.round(dispW * (x1 - x0) / 2f) * 2), ch = Math.max(2, Math.round(dispH * (y1 - y0) / 2f) * 2);
            if (path == null) { fx.add(new Crop(x0 * 2 - 1, x1 * 2 - 1, 1 - y1 * 2, 1 - y0 * 2)); fx.add(Presentation.createForWidthAndHeight(cw, ch, Presentation.LAYOUT_SCALE_TO_FIT)); }
            else {   // 칸 크기는 그대로, 자리만 아이를 따라 옮김
                final float[] box = {x0, y0, x1, y1}; final float kx = 1f / (x1 - x0), ky = 1f / (y1 - y0);
                final long skip = followSkip(j);
                fx.add((androidx.media3.effect.MatrixTransformation) us -> {
                    float[] c = PersonTrack.center(path, box, (us / 1_000_000.0 + skip / 1000.0) * AutoEdit.FPS);
                    android.graphics.Matrix m = new android.graphics.Matrix(); m.setScale(kx, ky); m.postTranslate(-kx * (2 * c[0] - 1), -ky * (1 - 2 * c[1])); return m;
                });
                fx.add(Presentation.createForWidthAndHeight(cw, ch, Presentation.LAYOUT_STRETCH_TO_FIT));
            }
            bitrate = Math.max(4_000_000, (int) (bitrate * Math.max(0.35f, (x1 - x0) * (y1 - y0))));
            dispH = ch;
        }

        String date = new SimpleDateFormat("yyyy년 MM월 dd일", Locale.KOREA).format(new Date(j.dateMs));
        Bitmap stamp = stampBitmap(date, dispH);
        OverlaySettings os = new OverlaySettings.Builder()
                .setBackgroundFrameAnchor(0.96f, 0.95f)
                .setOverlayFrameAnchor(1f, 1f)
                .build();
        final boolean mute = j.vStart >= 0 || cfg().getBoolean("mute", true);   // 가져온 영상은 늘 원래 소리 빼요
        final boolean hasSong = j.song != null && !j.song.isEmpty();
        final boolean withSong = mute && hasSong;
        // 노래 맞추기: 자동으로 잰 시간 + 원장님이 정한 보정(설정) · 노래 0초 = 영상 ofs ms
        long ofs = withSong ? j.songOfs + (j.vStart >= 0 ? 0 : cfg().getLong("syncMs", 0)) : hasSong ? j.songOfs : 0;
        // 노래마다 앞 · 뒤 자르기 (전주 빼기): 노래 tr[0]초 ~ tr[1]초만 남겨요 → 같은 노래로 찍은 아이는 모두 똑같이
        long[] tr = hasSong ? trimOf(j.song) : new long[]{0, 0};
        if (j.vStart >= 0) ofs = j.vStart - tr[0];   // 가져온 영상: 원장님이 고른 시작점 = 노래(전주 자른 곳) 시작
        final long vClip = j.vStart >= 0 && !hasSong ? j.vStart : Math.max(0, ofs + tr[0]), sClip = Math.max(0, vClip - ofs);
        long endAt = tr[1] > tr[0] ? ofs + tr[1] : 0;
        if (j.vEnd > 0) endAt = endAt > 0 ? Math.min(endAt, j.vEnd) : j.vEnd;
        final boolean cutEnd = endAt > 0;
        MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(vClip);
        if (cutEnd) cb.setEndPositionMs(Math.max(vClip + 1000, endAt));
        MediaItem vmi = (vClip > 0 || cutEnd) ? new MediaItem.Builder().setUri(j.src).setClippingConfiguration(cb.build()).build() : MediaItem.fromUri(j.src);
        ImmutableList<TextureOverlay> overlays = ImmutableList.of(BitmapOverlay.createStaticBitmapOverlay(stamp, os));
        if (j.missT != null && j.jumpT != null) {
            OverlaySettings js = new OverlaySettings.Builder().setBackgroundFrameAnchor(-0.94f, 0.95f).setOverlayFrameAnchor(-1f, 1f).build();
            JudgeOverlay jo = new JudgeOverlay(j.missT, j.jumpT, dispH, vClip) { @Override public OverlaySettings getOverlaySettings(long t) { return js; } };
            overlays = ImmutableList.of(BitmapOverlay.createStaticBitmapOverlay(stamp, os), jo);
        }
        fx.add(new OverlayEffect(overlays));
        EditedMediaItem item = new EditedMediaItem.Builder(vmi)
                .setRemoveAudio(mute)
                .setEffects(new Effects(ImmutableList.of(), fx.build()))
                .build();
        Composition comp;
        if (withSong) {
            // 원래 소리는 빼고 고른 노래만 (영상보다 짧으면 반복, 길면 영상 끝에서 끊겨요)
            String su = j.song.startsWith("asset:") ? "asset:///" + j.song.substring(6) : j.song;
            MediaItem smi = sClip > 0 ? new MediaItem.Builder().setUri(su).setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(sClip).build()).build() : MediaItem.fromUri(su);
            EditedMediaItem song = new EditedMediaItem.Builder(smi).setRemoveVideo(true).build();
            comp = new Composition.Builder(new EditedMediaItemSequence(item), new EditedMediaItemSequence(ImmutableList.of(song), true)).build();
        } else comp = new Composition.Builder(new EditedMediaItemSequence(item)).build();

        File dir = new File(getCacheDir(), "videos");
        if (!dir.exists()) dir.mkdirs();
        final File out = new File(dir, "stamp_" + System.nanoTime() + ".mp4");

        Transformer t = new Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(new DefaultEncoderFactory.Builder(this)
                        .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                        .build())
                .addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition composition, ExportResult exportResult) {
                        io.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    afterShotSaved(j, copyToAlbum(new FileInputStream(out), j.name, j.kind, j.dateMs));
                                    out.delete();
                                    jobDone(j, true);
                                } catch (Exception e) {
                                    out.delete();
                                    toast("앨범 저장 실패: " + e.getMessage());
                                    jobDone(j, false);
                                }
                            }
                        });
                    }

                    @Override
                    public void onError(Composition composition, ExportResult exportResult, ExportException e) {
                        out.delete();
                        // 12/31 바로 원본을 저장하면 여러 명이 다 나온 영상이 한 아이 이름으로 들어가요 → 두 번 더 해 봐요
                        if (j.crop != null && j.tries++ < 2) { main.postDelayed(() -> saveNow(j), 2000); return; }
                        plainSave(j, j.crop != null ? j.name + " 칸 자르기를 못 했어요" : "날짜 표시를 못 넣었어요");
                    }
                })
                .build();
        t.start(comp, out.getAbsolutePath());
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }

    private Bitmap stampBitmap(String text, int frameH) {
        float size = Math.max(22f, frameH * 0.042f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        Rect b = new Rect();
        p.getTextBounds(text, 0, text.length(), b);
        int pad = (int) (size * 0.35f);
        int bw = b.width() + pad * 2, bh = (int) (size * 1.35f) + pad;
        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bgp = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgp.setColor(Color.argb(110, 0, 0, 0));
        c.drawRoundRect(new RectF(0, 0, bw, bh), pad, pad, bgp);
        float y = bh / 2f - (p.descent() + p.ascent()) / 2f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(size * 0.12f);
        p.setColor(Color.BLACK);
        c.drawText(text, pad - b.left, y, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.WHITE);
        c.drawText(text, pad - b.left, y, p);
        return bmp;
    }

    private static final String SHARE_DIR = "Movies/카톡보낸영상";

    /** 보내기용으로 만든 영상을 갤러리에 저장 (이름엔 아이 이름을 안 넣음 → 아이 앨범 목록에 안 섞임) */
    private Uri saveShareCopy(File f, int idx) throws Exception {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, "jd_send_" + stamp + "_" + idx + ".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, SHARE_DIR);
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        ContentResolver cr = getContentResolver();
        Uri out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (out == null) throw new Exception("저장 위치를 만들지 못했어요");
        try (InputStream in = new java.io.FileInputStream(f); OutputStream os = cr.openOutputStream(out)) {
            if (os == null) throw new Exception("파일을 열지 못했어요");
            byte[] buf = new byte[1024 * 256];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (Exception e) {
            cr.delete(out, null, null);
            throw e;
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.Video.Media.IS_PENDING, 0);
        cr.update(out, done, null, null);
        f.delete();
        return out;
    }

    /** 하루 넘은 보내기용 영상은 지움 (이 앱이 만든 것만) */
    private void cleanOldShareCopies() {
        try {
            long cutoff = System.currentTimeMillis() / 1000 - 24 * 3600;
            ContentResolver cr = getContentResolver();
            try (Cursor c = cr.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Video.Media._ID},
                    MediaStore.Video.Media.RELATIVE_PATH + " LIKE ? AND " + MediaStore.Video.Media.DISPLAY_NAME + " LIKE 'jd_send_%' AND " + MediaStore.Video.Media.DATE_ADDED + " < ?",
                    new String[]{SHARE_DIR + "%", String.valueOf(cutoff)}, null)) {
                if (c != null) while (c.moveToNext()) {
                    try { cr.delete(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), null, null); } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    /* 12/7 영상함 올리기 줄: 한 번에 하나씩 · 화질은 거의 그대로 두고 용량만 줄여서(H.264 720p 약 2.5Mbps) 올려요. 원본은 폰에 그대로 */
    private final ArrayDeque<String[]> vaultQ = new ArrayDeque<>();
    private boolean vaultRun = false;
    private static final int VAULT_BPS = 2_500_000;
    private void vaultEnqueue(String[] a) { synchronized (vaultQ) {
            boolean ed = a[3] != null && a[3].startsWith("videos/_edits/");   // 12/30 편집 재료는 영상함에 올리는 줄보다 먼저 (올릴 심사 영상이 많으면 한참 기다리던 것)
            if (!ed) vaultQ.add(a);
            else { ArrayDeque<String[]> q = new ArrayDeque<>(); boolean put = false; for (String[] x : vaultQ) { if (!put && !(x[3] != null && x[3].startsWith("videos/_edits/"))) { q.add(a); put = true; } q.add(x); } if (!put) q.add(a); vaultQ.clear(); vaultQ.addAll(q); }
        } main.post(this::vaultNext); }
    private void vaultNext() {
        final String[] a;
        synchronized (vaultQ) { if (vaultRun) return; a = vaultQ.poll(); if (a == null) return; vaultRun = true; }
        io.execute(() -> {
            // 12/17 자동 편집 결과 영상이 있으면 그걸 올림 (원래 소리 대신 배경음악 · 태권도는 아이를 따라가는 화면)
            File autoOut = a[0] != null && a[0].startsWith("m:") ? AutoEdit.readyOut(this, AutoEdit.midOf(a[0])) : null;
            final Uri src = autoOut != null ? Uri.fromFile(autoOut) : Uri.parse(a[1]);
            long size = -1, dur = 0; int w = 0, h = 0, rot = 0;
            try (Cursor c = getContentResolver().query(src, new String[]{OpenableColumns.SIZE}, null, null, null)) { if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0); } catch (Exception ignored) {}
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(this, src);
                dur = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                w = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                h = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                String ro = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION); if (ro != null) rot = Integer.parseInt(ro);
            } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
            long bps = (size > 0 && dur > 0) ? size * 8000L / dur : 0;
            // 12/11 줄넘기 말고는 소리를 빼고 올림 (작아도 소리 빼려고 한 번 거침)
            boolean keepSound = "줄넘기".equals(a[7]) || "소리".equals(a[7]);   // 12/28 소리 = 자동 편집 재료 (웃음소리 살림)
            boolean edited = a.length > 8 && a[8] != null && a[8].length() > 2;
            if (keepSound && !edited && bps > 0 && bps <= VAULT_BPS * 1.4) { vaultSend(a, src, null); return; }   // 이미 작으면 그대로
            final int dw = (rot % 180 == 0) ? w : h, dh = (rot % 180 == 0) ? h : w;
            main.post(() -> vaultShrink(a, src, dw, dh));
        });
    }
    private void vaultShrink(final String[] a, final Uri src, int dw, int dh) {
        try {
            File dir = new File(getCacheDir(), "videos"); if (!dir.exists()) dir.mkdirs();
            final File out = new File(dir, "vault_" + System.nanoTime() + ".mp4");
            // 12/14 편집 화면에서 정한 시작·끝·지운 구간·화면 크롭
            JSONObject ed = null;
            try { if (a.length > 8 && a[8] != null && a[8].length() > 2) ed = new JSONObject(a[8]); } catch (Exception ignored) {}
            float cx = 0, cy = 0, cw = 1, chh = 1;
            String cr = ed == null ? "" : ed.optString("crop", "");
            if (!cr.isEmpty()) { String[] cq = cr.split(","); cx = Float.parseFloat(cq[0]); cy = Float.parseFloat(cq[1]); cw = Float.parseFloat(cq[2]); chh = Float.parseFloat(cq[3]); }
            int ow = Math.round(dw * cw), oh = Math.round(dh * chh);
            int lng = Math.max(ow, oh);
            List<AudioProcessor> aps = new ArrayList<>();
            List<Effect> vfx = new ArrayList<>();
            if (!cr.isEmpty()) vfx.add(new androidx.media3.effect.Crop(-1 + 2 * cx, -1 + 2 * (cx + cw), 1 - 2 * (cy + chh), 1 - 2 * cy));
            if (lng > 1280 && ow > 0 && oh > 0) {   // 1280보다 크면 720p로 (폰 화면에서는 차이 거의 없음)
                float k = 1280f / lng; int tw = Math.round(ow * k / 2f) * 2, th = Math.round(oh * k / 2f) * 2;
                vfx.add(Presentation.createForWidthAndHeight(tw, th, Presentation.LAYOUT_SCALE_TO_FIT));
            }
            if (!"줄넘기".equals(a[7]) && !"소리".equals(a[7])) {   // 12/11 줄넘기 말고는 소리 0 (트랙은 둠)
                ChannelMixingAudioProcessor silent = new ChannelMixingAudioProcessor();
                for (int ch = 1; ch <= 8; ch++) silent.putChannelMixingMatrix(new ChannelMixingMatrix(ch, ch, new float[ch * ch]));
                aps.add(silent);
            }
            // 남길 조각들
            ArrayList<long[]> segs = new ArrayList<>();
            if (ed != null) {
                long sMs = ed.optLong("s", 0), eMs = ed.optLong("e", 0), cur = Math.max(0, sMs);
                JSONArray cj = ed.optJSONArray("cuts");
                if (cj != null) for (int ci = 0; ci < cj.length(); ci++) {
                    JSONArray cc = cj.getJSONArray(ci); long ca = cc.getLong(0), cz = cc.getLong(1);
                    if (ca - cur >= 100) segs.add(new long[]{cur, ca});
                    cur = Math.max(cur, cz);
                }
                if (eMs == 0 || eMs - cur >= 100) segs.add(new long[]{cur, eMs > cur ? eMs : 0});
            }
            if (segs.isEmpty()) segs.add(new long[]{0, 0});
            ArrayList<EditedMediaItem> pieces = new ArrayList<>();
            for (long[] sg : segs) {
                MediaItem.Builder mb = new MediaItem.Builder().setUri(src);
                if (sg[0] > 0 || sg[1] > 0) {
                    MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(Math.max(0, sg[0]));
                    if (sg[1] > sg[0]) cb.setEndPositionMs(sg[1]);
                    mb.setClippingConfiguration(cb.build());
                }
                EditedMediaItem.Builder pb = new EditedMediaItem.Builder(mb.build());
                List<AudioProcessor> pa = new ArrayList<>();
                if (!aps.isEmpty()) {   // 조각마다 따로 (소리 처리기는 같이 쓰면 안 됨)
                    ChannelMixingAudioProcessor sil = new ChannelMixingAudioProcessor();
                    for (int ch = 1; ch <= 8; ch++) sil.putChannelMixingMatrix(new ChannelMixingMatrix(ch, ch, new float[ch * ch]));
                    pa.add(sil);
                }
                if (!pa.isEmpty() || !vfx.isEmpty()) pb.setEffects(new Effects(pa, new ArrayList<>(vfx)));
                pieces.add(pb.build());
            }
            final boolean[] fin = {false};
            final Transformer t = new Transformer.Builder(this)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(new DefaultEncoderFactory.Builder(this).setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(VAULT_BPS).build()).build())
                    .addListener(new Transformer.Listener() {
                        @Override public void onCompleted(Composition composition, ExportResult exportResult) { if (fin[0]) return; fin[0] = true; io.execute(() -> vaultSend(a, Uri.fromFile(out), out)); }
                        @Override public void onError(Composition composition, ExportResult exportResult, ExportException e) { if (fin[0]) return; fin[0] = true; out.delete(); io.execute(() -> vaultSend(a, src, null)); }   // 못 줄이면 원본 그대로
                    }).build();
            if (pieces.size() == 1) t.start(pieces.get(0), out.getAbsolutePath());
            else t.start(new Composition.Builder(new EditedMediaItemSequence(ImmutableList.copyOf(pieces), false)).build(), out.getAbsolutePath());
            // 12/30 줄이는 일이 5분 넘게 안 끝나면(멈춤) 그만두고 원본 그대로 올려요
            main.postDelayed(() -> { if (fin[0]) return; fin[0] = true; try { t.cancel(); } catch (Exception ignored) {} out.delete(); io.execute(() -> vaultSend(a, src, null)); }, 300000);
        } catch (Exception e) { io.execute(() -> vaultSend(a, src, null)); }
    }
    private void vaultSend(String[] a, Uri src, File tmp) {
        String msg = ""; boolean ok = false;
        try { msg = vaultPut(src, a[2], a[3], a[4], a[5], a[6], a[7]); ok = msg.isEmpty(); }
        catch (Exception e) { msg = String.valueOf(e.getMessage()); }
        if (tmp != null) tmp.delete();
        if (ok) vaultMark(a[0]);
        js("window.onVaultDone&&window.onVaultDone(" + JSONObject.quote(a[0]) + "," + ok + "," + JSONObject.quote(msg) + ")");
        synchronized (vaultQ) { vaultRun = false; }
        main.post(this::vaultNext);
    }


    /** 12/7 영상함에 올린(또는 이미 있던) 영상 기억 — "m:미디어번호:아이번호" 형태 id */
    private void vaultMark(String id) {
        if (id == null || !id.startsWith("m:")) return;
        SharedPreferences sp = getSharedPreferences("vault", MODE_PRIVATE);
        java.util.Set<String> set = new java.util.HashSet<>(sp.getStringSet("done", new java.util.HashSet<String>()));
        set.add(id.substring(2));
        sp.edit().putStringSet("done", set).apply();
    }

    /** 영상함에 올릴 때 쓰는 종류와 달 (올리기와 이름 바꾸기가 같은 계산을 써야 같은 자리를 찾아요) */
    private String vaultKind(String rel, String disp, long id) {
        String kind = rel.contains("/줄넘기/") || (disp != null && disp.contains("_줄넘기_")) ? "줄넘기"
                : rel.contains("/태권도/") || (disp != null && disp.contains("_태권도_")) ? "태권도"
                : rel.contains("/수업/") ? "수업"
                : rel.startsWith("Movies/" + ROOT + "/") ? "심사" : "수업";
        // 12/17 자동 편집에서 소리로 정한 종류가 있으면 그걸로 (줄넘기 노래 = 줄넘기, 음소거 심사 = 태권도)
        JSONObject au = AutoEdit.read(this, id);
        if (au != null) { String cl = au.optString("cls"); if ("rope".equals(cl)) kind = "줄넘기"; else if ("tkd".equals(cl) && !"태권도".equals(kind)) kind = "태권도"; }
        return kind;
    }
    private String vaultMonth(String rel, String kind, long at) {
        SimpleDateFormat fm = new SimpleDateFormat("yyyy-MM", Locale.KOREA);
        String mo = fm.format(new Date(at));
        java.util.regex.Matcher fmm = java.util.regex.Pattern.compile("(20\\d\\d)년 (\\d{2})월").matcher(rel);
        if (fmm.find()) { String fmo = fmm.group(1) + "-" + fmm.group(2); if (fmo.compareTo(mo) < 0) mo = fmo; }
        String ex = cfg().getString("exMon", "");
        if (!"수업".equals(kind) && !ex.isEmpty() && ex.compareTo(mo) < 0) mo = ex;
        return mo;
    }

    /* ---------- 12/29 누구 영상인지 바꾸기 ---------- */
    private JSONArray ownJobs = null, ownDone = null;
    private int ownFail = 0;
    private boolean ownAsked = false;
    private void ownRun(final JSONArray jobs) {
        io.execute(() -> {
            JSONArray denied = new JSONArray(); List<Uri> ask = new ArrayList<>();
            for (int k = 0; k < jobs.length(); k++) {
                try {
                    JSONObject j = jobs.getJSONObject(k);
                    long id = Long.parseLong(j.getString("id").replaceAll("[^0-9]", ""));
                    Uri u = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    try { JSONObject r = ownMove(id, u, j.getString("from"), j.getString("to")); if (r != null) ownDone.put(r); else ownFail++; }
                    catch (SecurityException se) { denied.put(j); ask.add(u); }
                } catch (Exception e) { ownFail++; }
            }
            if (!ask.isEmpty() && !ownAsked && Build.VERSION.SDK_INT >= 30) {
                // 다른 앱(또는 다시 깔기 전 앱)이 만든 영상은 폰이 한 번 물어봐요
                ownAsked = true; ownJobs = denied;
                main.post(() -> {
                    try { startIntentSenderForResult(MediaStore.createWriteRequest(getContentResolver(), ask).getIntentSender(), REQ_OWN, null, 0, 0, 0); }
                    catch (Exception e) { ownFail += ownJobs.length(); ownEnd(); }
                });
                return;
            }
            ownFail += denied.length();
            ownEnd();
        });
    }
    private void ownEnd() {
        JSONArray d = ownDone == null ? new JSONArray() : ownDone; int f = ownFail;
        ownJobs = null; ownDone = null; ownFail = 0; ownAsked = false;
        js("window.onOwnerMoved&&window.onOwnerMoved(" + d + "," + f + ")");
    }
    /** 이름 폴더와 파일 이름을 새 이름으로. 못 바꾸면 null, 허락이 필요하면 SecurityException */
    private JSONObject ownMove(long id, Uri u, String from, String to) throws Exception {
        String rel = null, disp = null; long at = 0;
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, MediaStore.Files.FileColumns._ID + "=?", new String[]{String.valueOf(id)}, null)) {
            if (c != null && c.moveToFirst()) { rel = c.getString(1); disp = c.getString(8); at = takenMs(c); }
        }
        if (rel == null || disp == null || !ownersOf(rel, disp).contains(from)) return null;
        String kind = vaultKind(rel, disp, id), month = vaultMonth(rel, kind, at);
        String safe = to.replaceAll("[\\\\/:*?\"<>|]", "_"), pf = plain(from);
        StringBuilder nr = new StringBuilder();
        for (String seg : rel.split("/")) {
            if (seg.isEmpty()) continue;
            String t = seg.trim();
            nr.append(t.equals(from) || t.equals(pf) ? safe : hasWord(t, from) ? t.replace(from, safe) : hasWord(t, pf) ? t.replace(pf, safe) : seg).append("/");
        }
        int dot = disp.lastIndexOf('.'); String base = dot > 0 ? disp.substring(0, dot) : disp, ext = dot > 0 ? disp.substring(dot) : ".mp4";
        String nb = base.startsWith(from + "_") ? safe + base.substring(from.length()) : hasWord(base, from) ? base.replace(from, safe) : hasWord(base, pf) ? base.replace(pf, safe) : base;
        java.util.Set<String> now = ownersOf(nr.toString(), nb + ext);
        if (now.size() != 1 || !now.contains(to)) return null;
        // 둘이 같은 시각에 찍은 영상을 서로 바꾸면 파일 이름이 겹칠 수 있어서, 겹치면 끝에 _2 _3 을 붙여요
        Exception last = null; boolean ok = false;
        for (int n = 1; n <= 5 && !ok; n++) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.RELATIVE_PATH, nr.toString());
            v.put(MediaStore.Video.Media.DISPLAY_NAME, nb + (n > 1 ? "_" + n : "") + ext);
            try { ok = getContentResolver().update(u, v, null, null) > 0; }
            catch (SecurityException se) { throw se; }
            catch (Exception e) { last = e; }
        }
        if (!ok) { if (last != null) android.util.Log.w("own", last); return null; }
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, MediaStore.Files.FileColumns._ID + "=?", new String[]{String.valueOf(id)}, null)) {
            if (c == null || !c.moveToFirst() || !ownersOf(c.getString(1), c.getString(8)).contains(to)) return null;
        }
        // 영상함에 올렸다는 표시와 '다시 찍기' 때 지울 영상 기억도 새 이름으로
        SharedPreferences sp = getSharedPreferences("vault", MODE_PRIVATE);
        java.util.Set<String> set = new java.util.HashSet<>(sp.getStringSet("done", new java.util.HashSet<String>()));
        boolean up = set.remove(id + ":" + from); set.remove(id + ":" + to);
        sp.edit().putStringSet("done", set).commit();
        SharedPreferences sv = getSharedPreferences("saved", MODE_PRIVATE);
        for (Map.Entry<String, ?> e : sv.getAll().entrySet())
            if (e.getKey().startsWith("last_") && e.getKey().endsWith("_" + from) && String.valueOf(e.getValue()).endsWith("/" + id)) sv.edit().remove(e.getKey()).commit();
        JSONObject r = new JSONObject();
        r.put("id", "k" + id); r.put("uri", u.toString()); r.put("from", from); r.put("to", to); r.put("kind", kind); r.put("month", month); r.put("up", up);
        r.put("stamp", new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date(at))); r.put("ms", at);
        return r;
    }

    private String vaultScanJson() throws Exception {
        java.util.Set<String> done = getSharedPreferences("vault", MODE_PRIVATE).getStringSet("done", new java.util.HashSet<String>());
        SimpleDateFormat fs = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA);
        JSONArray a = new JSONArray();
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, VIDEO_ONLY, null, MediaStore.Files.FileColumns.DATE_ADDED + " DESC")) {
            if (c != null) while (c.moveToNext()) {
                String rel = c.getString(1), disp = c.getString(8);
                if (rel == null || rel.startsWith("DCIM") || rel.startsWith(SHARE_DIR) || madeDir(rel) || (disp != null && (disp.startsWith("resync_") || disp.startsWith("jd_send_") || disp.startsWith("tmp_")))) continue;
                java.util.Set<String> owners = ownersOf(rel, disp);
                if (owners.isEmpty()) continue;
                long id = c.getLong(0), at = takenMs(c);
                if (at < System.currentTimeMillis() - 31L * 24 * 3600 * 1000) continue;   // 12/7 영상함은 한 달만 → 한 달 넘은 영상은 안 올려요
                // 종류: 새 폴더(월/종류/이름)면 그 종류, 예전 심사 폴더(정도태권도2관/이름)면 '심사', 그 밖은 수업
                String kind = vaultKind(rel, disp, id);
                for (String n : owners) {
                    if (done.contains(id + ":" + n)) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", "m:" + id + ":" + n);
                    o.put("uri", ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString());
                    o.put("name", n);
                    o.put("kind", kind);
                    String mo = vaultMonth(rel, kind, at);
                    o.put("month", mo);
                    o.put("stamp", fs.format(new Date(at)));
                    a.put(o);
                }
            }
        }
        return a.toString();
    }

    /** 12/7 영상함 올리기: Firebase Storage에 영상 + 정보(다운로드 파일 이름 등)를 한 번에. 성공이면 "" */
    private String vaultPut(Uri src, String bucket, String path, String token, String fileName, String kidName, String kind) throws Exception {
        ContentResolver cr = getContentResolver();
        long size = -1;
        if ("file".equals(src.getScheme())) size = new File(src.getPath()).length();
        else try (Cursor c = cr.query(src, new String[]{OpenableColumns.SIZE}, null, null, null)) { if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0); }
        if (size <= 0) return "파일 크기를 못 읽었어요";
        try {
            java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL("https://firebasestorage.googleapis.com/v0/b/" + bucket + "/o/" + java.net.URLEncoder.encode(path, "UTF-8")).openConnection();
            h.setRequestProperty("Authorization", "Firebase " + token);
            h.setConnectTimeout(15000); h.setReadTimeout(15000);
            int hc = h.getResponseCode(); h.disconnect();
            if (hc == 200) return "";   // 이미 영상함에 있어요
        } catch (Exception ignored) {}
        String boundary = "jdv" + System.nanoTime();
        JSONObject meta = new JSONObject();
        meta.put("name", path);
        meta.put("contentType", "video/mp4");
        meta.put("contentDisposition", "attachment; filename=\"" + fileName + "\"");
        JSONObject cm = new JSONObject(); cm.put("name", kidName); cm.put("kind", kind); meta.put("metadata", cm);
        byte[] head = ("--" + boundary + "\r\nContent-Type: application/json; charset=utf-8\r\n\r\n" + meta.toString() + "\r\n--" + boundary + "\r\nContent-Type: video/mp4\r\n\r\n").getBytes("UTF-8");
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes("UTF-8");
        java.net.URL url = new java.net.URL("https://firebasestorage.googleapis.com/v0/b/" + bucket + "/o?name=" + java.net.URLEncoder.encode(path, "UTF-8"));
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) url.openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        c.setRequestProperty("Authorization", "Firebase " + token);
        c.setRequestProperty("X-Goog-Upload-Protocol", "multipart");
        c.setRequestProperty("Content-Type", "multipart/related; boundary=" + boundary);
        c.setFixedLengthStreamingMode(head.length + size + tail.length);
        try (OutputStream os = c.getOutputStream(); InputStream in = cr.openInputStream(src)) {
            if (in == null) return "영상을 열지 못했어요";
            os.write(head);
            byte[] buf = new byte[1024 * 256];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.write(tail);
        }
        int code = c.getResponseCode();
        if (code >= 200 && code < 300) return "";
        InputStream es = c.getErrorStream();
        String body = "";
        if (es != null) { java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] b = new byte[4096]; int k; while ((k = es.read(b)) > 0 && bo.size() < 2000) bo.write(b, 0, k); body = bo.toString("UTF-8"); }
        return "HTTP " + code + (code == 403 ? " (권한 없음: 도장 계정으로 로그인했는지 확인)" : "") + " " + body.replaceAll("\\s+", " ").trim();
    }

    /** 12/7 영상의 달: 심사 영상(태권도·줄넘기)은 원장님이 시작한 심사 달, 그 밖은 찍은 달 — 단, 찍은 달보다 뒤로 가지는 않음 */
    private String videoMonth(String kind, long dateMs) { return videoMonthOf(this, kind, dateMs); }
    static String videoMonthOf(Context cx, String kind, long dateMs) {
        String cal = new SimpleDateFormat("yyyy-MM", Locale.KOREA).format(new Date(dateMs));
        String ex = cx.getSharedPreferences("cfg", MODE_PRIVATE).getString("exMon", "");
        if (ex.isEmpty() || "수업".equals(kind)) return cal;
        return ex.compareTo(cal) < 0 ? ex : cal;
    }

    /** 12/7 지금 고른 심사 종류 → 저장 폴더 이름 (태권도 · 줄넘기) */
    private String modeKind() { return "jump".equals(cfg().getString("mode", "tkd")) ? "줄넘기" : "태권도"; }

    /**
     * 12/7 저장 위치: Movies/정도태권도2관/2026년 08월/태권도/김도윤/김도윤_태권도_20260814_153000.mp4
     * (월 → 종류 → 이름 폴더. 파일 이름도 '이름_종류_날짜'라 영상 자동편집 프로그램이 폴더 없이도 알아봐요)
     */
    private Uri copyToAlbum(InputStream in, String name, String kind, long dateMs) throws Exception { return albumPut(this, in, name, kind, dateMs); }
    static Uri albumPut(Context cx, InputStream in, String name, String kind, long dateMs) throws Exception {
        String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        String k = (kind == null || kind.isEmpty()) ? "수업" : kind;
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date(dateMs));
        String vm = videoMonthOf(cx, k, dateMs);
        String month = vm.substring(0, 4) + "년 " + vm.substring(5) + "월";

        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, safe + "_" + k + "_" + stamp + ".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/" + ROOT + "/" + month + "/" + k + "/" + safe);
        v.put(MediaStore.Video.Media.DATE_TAKEN, dateMs);
        v.put(MediaStore.Video.Media.IS_PENDING, 1);

        ContentResolver cr = cx.getContentResolver();
        Uri out = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (out == null) throw new Exception("저장 위치를 만들지 못했어요");
        try {
            OutputStream os = cr.openOutputStream(out);
            if (os == null) throw new Exception("파일을 열지 못했어요");
            byte[] buf = new byte[1024 * 256];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
            os.close();
            in.close();
        } catch (Exception e) {
            cr.delete(out, null, null);
            throw e;
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.Video.Media.IS_PENDING, 0);
        cr.update(out, done, null, null);
        return out;
    }

    // 촬영 저장 후: 다시 찍기면 그 이름으로 바로 전에 저장한 영상을 지움 (이 앱이 만든 영상만)
    private void afterShotSaved(Job j, Uri saved) {
        // 12/7 학부모 영상함에 올리기: 저장된 영상을 웹 화면에 알려서 (명단의 vidKey · 로그인 토큰을 받아) 올려요
        if (saved != null) {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date(j.dateMs));
            String month = videoMonth(j.kind == null ? "수업" : j.kind, j.dateMs);
            js("window.onVaultSaved&&window.onVaultSaved(" + JSONObject.quote(j.name) + "," + JSONObject.quote(j.kind == null ? "수업" : j.kind) + "," + JSONObject.quote(saved.toString()) + "," + JSONObject.quote(month) + "," + JSONObject.quote(stamp) + ")");
        }
        if (j.id != null || saved == null) return;
        SharedPreferences sp = getSharedPreferences("saved", MODE_PRIVATE);
        String k = "last_" + j.kind + "_" + j.name; // 12/7 태권도 영상을 줄넘기 영상이 덮어쓰지 않게 종류별로
        String prev = sp.getString(k, null);
        if (j.replace && prev != null && !prev.equals(saved.toString())) {
            try { getContentResolver().delete(Uri.parse(prev), null, null); } catch (Exception ignored) {}
        }
        sp.edit().putString(k, saved.toString()).apply();
    }

    /* ====================== 영상 분류: 가져오기 + 얼굴 찾기 ====================== */

    private void onPickResult(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        final List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            ClipData cd = data.getClipData();
            for (int k = 0; k < cd.getItemCount(); k++) uris.add(cd.getItemAt(k).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        feedPicked(uris);
    }

    /** 12/4 카메라 폴더(DCIM)에서 찍은 날짜로 한꺼번에 → 영상 분류 목록에 넣기 (하나하나 고를 필요 없이) */
    private void loadCameraRange(final long from, final long to) {
        lister.execute(new Runnable() { @Override public void run() {
            final List<Uri> uris = new ArrayList<>();
            try (Cursor c = getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.RELATIVE_PATH},
                    MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?", new String[]{"DCIM/%"}, MediaStore.Video.Media.DATE_TAKEN + " ASC")) {
                if (c != null) while (c.moveToNext()) {
                    long t = c.isNull(1) ? 0 : c.getLong(1); if (t <= 0) t = (c.isNull(2) ? 0 : c.getLong(2)) * 1000L;
                    if (t >= from && t < to) uris.add(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)));
                }
            } catch (Exception e) { toast("카메라 폴더를 못 읽었어요: " + e.getMessage()); }
            main.post(new Runnable() { @Override public void run() {
                if (uris.isEmpty()) { toast(mediaPermOk() ? "그 날짜에 카메라 폴더 영상이 없어요" : "갤러리 권한을 '모두 허용'으로 바꿔 주세요"); js("window.onSortPicked(0)"); return; }
                feedPicked(uris);
            } });
        } });
    }

    private void feedPicked(final List<Uri> uris) {
        final List<String> ids = new ArrayList<>();
        for (Uri u : uris) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String id = "v" + (++pickSeq);
            picked.put(id, u);
            ids.add(id);
        }
        web.evaluateJavascript("window.onSortPicked(" + ids.size() + ")", null);
        bg.execute(new Runnable() {
            @Override
            public void run() {
                for (int k = 0; k < ids.size(); k++) {
                    String id = ids.get(k);
                    String json;
                    try {
                        json = analyze(id, picked.get(id));
                    } catch (Throwable t) {
                        json = "{\"id\":" + JSONObject.quote(id) + ",\"err\":true}";
                    }
                    js("window.onSortInfo(" + json + ")");
                }
            }
        });
    }

    /** 12/4 얼굴로 이름 찾기: 아이 폴더에 이미 저장된 영상(최근 2개)에서 얼굴 사진 → window.onRefFace(name, [b64...]) */
    private final ExecutorService refBg = Executors.newSingleThreadExecutor();
    private List<Uri> kidVideos(String name, int max) {
        List<Uri> out = new ArrayList<>(); List<long[]> tmp = new ArrayList<>();
        String key = name.contains("(") ? name.substring(0, name.indexOf('(')) : name, like = "%" + key + "%";
        String sel = VIDEO_ONLY + " AND (" + MediaStore.Files.FileColumns.RELATIVE_PATH + " LIKE ? OR " + MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?)";
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"), MEDIA_COLS, sel, new String[]{like, like}, null)) {
            if (c != null) while (c.moveToNext()) { String rel = c.getString(1); if (rel == null || rel.startsWith("DCIM")) continue; if (!ownersOf(rel, c.getString(8)).contains(name)) continue; tmp.add(new long[]{c.getLong(0), takenMs(c)}); }
        } catch (Exception ignored) {}
        java.util.Collections.sort(tmp, new java.util.Comparator<long[]>() { @Override public int compare(long[] a, long[] b) { return Long.compare(b[1], a[1]); } });
        for (int k = 0; k < tmp.size() && out.size() < max; k++) out.add(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, tmp.get(k)[0]));
        return out;
    }
    private JSONArray facesOf(Uri u, int max) {
        JSONArray faces = new JSONArray(); MediaMetadataRetriever r = new MediaMetadataRetriever();
        try { r.setDataSource(this, u);
            long dur = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION), 0);
            int rot = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0), vw = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0), vh = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0);
            for (double f : new double[]{0.15, 0.4, 0.65, 0.9}) {
                Bitmap fr = r.getScaledFrameAtTime((long) (dur * f * 1000), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720); if (fr == null) continue;
                fr = upright(fr, rot, vw, vh); List<Face> fs = Tasks.await(detector.process(InputImage.fromBitmap(fr, 0))); Face big = null;
                for (Face fc : fs) if (big == null || area(fc.getBoundingBox()) > area(big.getBoundingBox())) big = fc;
                if (big != null) faces.put(b64(cropFace(fr, big.getBoundingBox(), 220)));
                if (faces.length() >= max) break;
            }
        } catch (Exception ignored) {} finally { try { r.release(); } catch (Exception ignored) {} }
        return faces;
    }

    private String analyze(String id, Uri u) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("file", displayName(u));
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, u);
            long dur = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION), 0);
            int rot = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
            int vw = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0);
            int vh = parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0);
            long date = parseVideoDate(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE));
            if (date <= 0) date = lastModified(u);
            if (date <= 0) date = System.currentTimeMillis();
            pickedDate.put(id, date);
            o.put("ms", date);
            o.put("date", new SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA).format(new Date(date)));
            o.put("dur", dur);

            JSONArray faces = new JSONArray();
            Bitmap firstFrame = null;
            double[] at = {0.12, 0.35, 0.6, 0.85};
            for (double f : at) {
                long t = (long) (dur * f * 1000);
                Bitmap fr = r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 720, 720);
                if (fr == null) continue;
                fr = upright(fr, rot, vw, vh);
                if (firstFrame == null) firstFrame = fr;
                List<Face> fs = Tasks.await(detector.process(InputImage.fromBitmap(fr, 0)));
                Face big = null;
                for (Face fc : fs) {
                    if (big == null || area(fc.getBoundingBox()) > area(big.getBoundingBox())) big = fc;
                }
                if (big != null) faces.put(b64(cropFace(fr, big.getBoundingBox(), 220)));
                if (faces.length() >= 3) break;
            }
            o.put("faces", faces);
            if (faces.length() == 0 && firstFrame != null) o.put("thumb", b64(scaleTo(firstFrame, 260)));
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
        return o.toString();
    }

    private Bitmap upright(Bitmap fr, int rot, int vw, int vh) {
        if (rot % 360 == 0 || vw == 0 || vh == 0) return fr;
        boolean frameLandscape = fr.getWidth() > fr.getHeight();
        boolean rawLandscape = vw > vh;
        if ((rot % 180 != 0) && frameLandscape == rawLandscape) {
            Matrix m = new Matrix();
            m.postRotate(rot);
            return Bitmap.createBitmap(fr, 0, 0, fr.getWidth(), fr.getHeight(), m, true);
        }
        return fr;
    }

    private static int area(Rect r) {
        return Math.max(0, r.width()) * Math.max(0, r.height());
    }

    private Bitmap cropFace(Bitmap src, Rect box, int out) {
        int cx = box.centerX(), cy = box.centerY();
        int s = (int) (Math.max(box.width(), box.height()) * 1.7f);
        int x0 = Math.max(0, cx - s / 2), y0 = Math.max(0, cy - s / 2);
        int x1 = Math.min(src.getWidth(), x0 + s), y1 = Math.min(src.getHeight(), y0 + s);
        if (x1 - x0 < 8 || y1 - y0 < 8) return scaleTo(src, out);
        Bitmap c = Bitmap.createBitmap(src, x0, y0, x1 - x0, y1 - y0);
        return scaleTo(c, out);
    }

    private Bitmap scaleTo(Bitmap b, int max) {
        float k = (float) max / Math.max(b.getWidth(), b.getHeight());
        if (k >= 1f) return b;
        return Bitmap.createScaledBitmap(b, Math.max(1, (int) (b.getWidth() * k)), Math.max(1, (int) (b.getHeight() * k)), true);
    }

    private String b64(Bitmap b) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 78, bo);
        return "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        return "";
    }

    private long lastModified(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception ignored) {}
        return 0;
    }

    private static long parseVideoDate(String s) {
        if (s == null || s.length() < 15 || s.startsWith("1904") || s.startsWith("1970")) return 0;
        String[] fmts = {"yyyyMMdd'T'HHmmss.SSS'Z'", "yyyyMMdd'T'HHmmss'Z'", "yyyyMMdd'T'HHmmss"};
        for (String f : fmts) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(f, Locale.US);
                sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = sdf.parse(s);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
