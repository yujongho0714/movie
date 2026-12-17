package kr.jungdo.video;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Environment;

import androidx.media3.effect.MatrixTransformation;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 12/17 영상함 '자동 편집' — 한 영상씩
 *  1) 소리 듣기: 노래 목록(줄넘기 노래)이 들어 있으면 줄넘기 · 소리가 없으면(음소거) 태권도 · 그 밖은 기타
 *  2) 태권도 심사 영상만 무비1처럼 한 아이를 따라가며 화면을 자동으로 맞춤
 *  3) 줄넘기 노래가 아닌 영상은 원래 소리를 빼고 배경음악을 넣은 '결과 영상'을 앱 안에 만들어 둠 (원본은 그대로)
 * 결과는 앱 폴더에만 저장돼서 갤러리 이름 폴더에 섞이지 않아요.
 */
public final class AutoEdit {
    public static final double FPS = 4.0;           // 사람 찾기: 1초에 4번
    private static final String MODEL = "pose_landmarker_lite.task";
    /** 영상함(학부모 페이지)과 같은 Pixabay 무료 음원 */
    static final String[][] BGM = {
            {"champions_riff", "https://cdn.pixabay.com/download/audio/2025/06/04/audio_006b741f2d.mp3"},
            {"strike_mode", "https://cdn.pixabay.com/download/audio/2025/06/04/audio_d149c69ea9.mp3"},
            {"shine_forward", "https://cdn.pixabay.com/download/audio/2025/06/12/audio_04a2db9015.mp3"},
            {"energetic_action_sport", "https://cdn.pixabay.com/download/audio/2026/03/12/audio_bea8e8877a.mp3"},
            {"upbeat_energetic_rock", "https://cdn.pixabay.com/download/audio/2026/10/04/audio_46874f005e.mp3"},
            {"uplifting_action_sport_energetic_rock", "https://cdn.pixabay.com/download/audio/2026/10/11/audio_8ffd879474.mp3"},
    };

    private AutoEdit() {}

    /* ---------- 저장 위치 ---------- */
    static File dir(Context c) { File d = new File(c.getFilesDir(), "auto"); if (!d.exists()) d.mkdirs(); return d; }
    static File resFile(Context c, long mid) { return new File(dir(c), mid + ".json"); }
    static File outFile(Context c, long mid) {
        File base = c.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (base == null) base = c.getFilesDir();
        File d = new File(base, "auto"); if (!d.exists()) d.mkdirs();
        return new File(d, mid + ".mp4");
    }
    static JSONObject read(Context c, long mid) {
        try { File f = resFile(c, mid); if (!f.exists()) return null; return new JSONObject(new String(readAll(new FileInputStream(f)), StandardCharsets.UTF_8)); }
        catch (Exception e) { return null; }
    }
    static void write(Context c, long mid, JSONObject o) {
        try (FileOutputStream w = new FileOutputStream(resFile(c, mid))) { w.write(o.toString().getBytes(StandardCharsets.UTF_8)); } catch (Exception ignored) {}
    }
    /** 결과 영상이 있으면 그 파일 (원본이 바뀌었으면 없음 취급) */
    static File readyOut(Context c, long mid) {
        JSONObject a = read(c, mid);
        if (a == null || !a.optBoolean("out")) return null;
        File f = outFile(c, mid);
        return f.exists() && f.length() > 1000 ? f : null;
    }
    static long midOf(String id) {
        if (id == null) return -1;
        String s = id;
        if (s.startsWith("m:")) { String[] p = s.split(":"); s = p.length > 1 ? p[1] : ""; }
        s = s.replaceAll("\\D", "");
        try { return s.isEmpty() ? -1 : Long.parseLong(s); } catch (Exception e) { return -1; }
    }

    /* ---------- 1) 소리 ---------- */

    /** 소리 트랙을 모노로 풀어 냄 (약 14kHz로 줄여서). 반환: [pcm], n[0]=개수, sr[0]=샘플레이트. 소리 트랙이 없으면 null */
    static float[] decode(Context c, String src, long startUs, long maxUs, int[] n, int[] sr) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        AssetFileDescriptor afd = null;
        try {
            if (src.startsWith("asset:")) { afd = c.getAssets().openFd(src.substring(6)); ex.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength()); }
            else ex.setDataSource(c, Uri.parse(src), null);
            int tr = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) { String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME); if (m != null && m.startsWith("audio/")) { tr = i; break; } }
            if (tr < 0) return null;
            ex.selectTrack(tr);
            MediaFormat f = ex.getTrackFormat(tr);
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int ch = f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            int dec = Math.max(1, rate / 14000);
            int outRate = rate / dec;
            long lim = maxUs > 0 ? maxUs : Long.MAX_VALUE;
            float[] buf = new float[(int) Math.min(outRate * 200L, maxUs > 0 ? outRate * (maxUs / 1_000_000L + 2) : outRate * 200L)];
            int cnt = 0;
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            MediaCodec cd = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            cd.configure(f, null, null, 0);
            cd.start();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inEnd = false, outEnd = false;
            double acc = 0; int accN = 0;
            int enc = 2;   // 16비트
            long guard = System.currentTimeMillis();
            while (!outEnd && System.currentTimeMillis() - guard < 60_000) {
                if (!inEnd) {
                    int ii = cd.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer ib = cd.getInputBuffer(ii);
                        int sz = ex.readSampleData(ib, 0);
                        long t = ex.getSampleTime();
                        if (sz < 0 || t - startUs > lim) { cd.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEnd = true; }
                        else { cd.queueInputBuffer(ii, 0, sz, t, 0); ex.advance(); }
                    }
                }
                int oi = cd.dequeueOutputBuffer(bi, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = cd.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding")) enc = of.getInteger("pcm-encoding");
                } else if (oi >= 0) {
                    if (bi.presentationTimeUs >= startUs && bi.size > 0) {
                        ByteBuffer ob = cd.getOutputBuffer(oi);
                        ob.position(bi.offset); ob.limit(bi.offset + bi.size);
                        ob = ob.slice().order(ByteOrder.nativeOrder());
                        boolean fl = enc == 4;
                        int frames = bi.size / ((fl ? 4 : 2) * Math.max(1, ch));
                        for (int k = 0; k < frames; k++) {
                            double s = 0;
                            for (int q = 0; q < ch; q++) s += fl ? ob.getFloat() : ob.getShort() / 32768.0;
                            acc += s / ch; accN++;
                            if (accN == dec) {
                                if (cnt >= buf.length) { float[] nb = new float[buf.length * 2]; System.arraycopy(buf, 0, nb, 0, cnt); buf = nb; }
                                buf[cnt++] = (float) (acc / dec); acc = 0; accN = 0;
                            }
                        }
                    }
                    cd.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEnd = true;
                }
            }
            try { cd.stop(); } catch (Exception ignored) {}
            cd.release();
            n[0] = cnt; sr[0] = outRate;
            return buf;
        } finally {
            ex.release();
            if (afd != null) try { afd.close(); } catch (Exception ignored) {}
        }
    }

    /** 노래 지문 (한 번 만들면 앱 폴더에 보관) */
    static float[][] songPrint(Context c, String uri) {
        File f = new File(dir(c), "song_" + Integer.toHexString(uri.hashCode()) + ".bin");
        try {
            if (f.exists()) {
                try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new FileInputStream(f)))) {
                    int n = in.readInt(), b = in.readInt();
                    float[][] o = new float[n][b];
                    for (int i = 0; i < n; i++) for (int j = 0; j < b; j++) o[i][j] = in.readFloat();
                    return o;
                }
            }
            int[] n = new int[1], sr = new int[1];
            float[] pcm = decode(c, uri, 0, 0, n, sr);
            if (pcm == null) return null;
            float[][] o = SoundPrint.delta(SoundPrint.features(pcm, n[0], sr[0]));
            try (DataOutputStream w = new DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(f)))) {
                w.writeInt(o.length); w.writeInt(SoundPrint.BANDS);
                for (float[] r : o) for (float x : r) w.writeFloat(x);
            }
            return o;
        } catch (Exception e) { return null; }
    }

    /**
     * 소리로 종류 정하기. songs = 무비 앱 노래 목록(줄넘기 노래).
     * 반환 {sound:"song"|"silent"|"other", song:노래 이름, score}
     */
    static JSONObject listen(Context c, Uri u, JSONArray songs) throws Exception {
        JSONObject r = new JSONObject();
        int[] n = new int[1], sr = new int[1];
        float[] pcm = null;
        try { pcm = decode(c, u.toString(), 0, 32_000_000L, n, sr); } catch (Exception ignored) {}
        if (pcm == null || n[0] < sr[0]) { r.put("sound", "silent"); r.put("rms", 0); return r; }
        double rms = SoundPrint.rms(pcm, n[0]);
        r.put("rms", Math.round(rms * 10000) / 10000.0);
        if (rms < 0.004) { r.put("sound", "silent"); return r; }   // 소리가 거의 없음 = 음소거로 찍은 것
        // 앞 1초(녹화 시작 소리)는 빼고 최대 25초
        int s0 = Math.min(n[0] / 4, sr[0]);
        int len = Math.min(n[0] - s0, sr[0] * 25);
        float[] seg = new float[len]; System.arraycopy(pcm, s0, seg, 0, len);
        float[][] v = SoundPrint.delta(SoundPrint.features(seg, len, sr[0]));
        double best = 0; String hit = "";
        for (int k = 0; k < songs.length(); k++) {
            JSONObject s = songs.optJSONObject(k); if (s == null) continue;
            float[][] sp = songPrint(c, s.optString("uri"));
            if (sp == null) continue;
            double[] m = SoundPrint.judge(v, sp);
            if (m[2] > 0 && m[0] > best) { best = m[0]; hit = s.optString("name"); }
            else if (hit.isEmpty() && m[0] > best) best = m[0];
        }
        r.put("score", Math.round(best * 1000) / 1000.0);
        if (!hit.isEmpty()) { r.put("sound", "song"); r.put("song", hit); }
        else r.put("sound", "other");
        return r;
    }

    /* ---------- 2) 사람 따라가기 ---------- */

    static PoseLandmarker pose(Context c) {
        try {
            c.getAssets().open(MODEL).close();
            BaseOptions bo = BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(Delegate.CPU).build();
            PoseLandmarker.PoseLandmarkerOptions op = PoseLandmarker.PoseLandmarkerOptions.builder()
                    .setBaseOptions(bo).setRunningMode(RunningMode.IMAGE).setNumPoses(5)
                    .setMinPoseDetectionConfidence(0.4f).setMinPosePresenceConfidence(0.4f).setMinTrackingConfidence(0.4f)
                    .build();
            return PoseLandmarker.createFromOptions(c, op);
        } catch (Exception e) { return null; }
    }

    /** 한 장면에서 사람 상자들 */
    static List<PersonTrack.Det> people(PoseLandmarker pl, Bitmap bm) {
        List<PersonTrack.Det> out = new ArrayList<>();
        if (bm.getConfig() != Bitmap.Config.ARGB_8888) bm = bm.copy(Bitmap.Config.ARGB_8888, false);
        MPImage img = new BitmapImageBuilder(bm).build();
        PoseLandmarkerResult res = pl.detect(img);
        for (List<NormalizedLandmark> lm : res.landmarks()) {
            float x0 = 1, y0 = 1, x1 = 0, y1 = 0; int vis = 0;
            for (NormalizedLandmark q : lm) {
                float v = q.visibility().isPresent() ? q.visibility().get() : 1f;
                if (v < 0.3f) continue;
                vis++;
                x0 = Math.min(x0, q.x()); y0 = Math.min(y0, q.y()); x1 = Math.max(x1, q.x()); y1 = Math.max(y1, q.y());
            }
            if (vis < 6 || x1 <= x0 || y1 <= y0) continue;
            float h = y1 - y0; y0 = Math.max(0, y0 - h * 0.12f);   // 머리 꼭대기까지
            x0 = Math.max(0, x0); x1 = Math.min(1, x1); y1 = Math.min(1, y1);
            out.add(new PersonTrack.Det((x0 + x1) / 2, (y0 + y1) / 2, x1 - x0, y1 - y0, hist(bm, x0, y0, x1, y1)));
        }
        return out;
    }

    /** 상자 안 색 분포 (머리 · 띠 · 피부 · 바지 색으로 아이 구분) */
    static float[] hist(Bitmap bm, float x0, float y0, float x1, float y1) {
        float[] h = new float[27];
        int W = bm.getWidth(), H = bm.getHeight();
        int a = (int) (x0 * W), b = (int) (y0 * H), cc = Math.max(a + 1, (int) (x1 * W)), d = Math.max(b + 1, (int) (y1 * H));
        int step = Math.max(1, Math.min(cc - a, d - b) / 24);
        float[] hsv = new float[3]; int n = 0;
        for (int y = b; y < Math.min(H, d); y += step) for (int x = a; x < Math.min(W, cc); x += step) {
            Color.colorToHSV(bm.getPixel(x, y), hsv);
            int k;
            if (hsv[1] < 0.2f || hsv[2] < 0.15f) k = 24 + Math.min(2, (int) (hsv[2] * 3));
            else k = Math.min(11, (int) (hsv[0] / 30)) * 2 + (hsv[1] > 0.55f ? 1 : 0);
            h[k]++; n++;
        }
        if (n > 0) for (int i = 0; i < h.length; i++) h[i] /= n;
        return h;
    }

    /** 영상 전체를 1초에 4번 보며 사람들을 찾음 */
    static List<PersonTrack.Det[]> scan(Context c, Uri u, PoseLandmarker pl, long durMs, Prog prog) {
        List<PersonTrack.Det[]> fr = new ArrayList<>();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, u);
            int steps = (int) Math.max(1, Math.floor(durMs / 1000.0 * FPS));
            for (int i = 0; i < steps; i++) {
                if (prog != null && prog.stopped()) break;
                long us = (long) (i / FPS * 1_000_000L);
                Bitmap bm = null;
                try { bm = r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 480, 480); } catch (Exception ignored) {}
                if (bm == null) { fr.add(new PersonTrack.Det[0]); continue; }
                List<PersonTrack.Det> l;
                try { l = people(pl, bm); } catch (Exception e) { l = new ArrayList<>(); }
                fr.add(l.toArray(new PersonTrack.Det[0]));
                bm.recycle();
                if (prog != null && i % 8 == 0) prog.step(i * 100 / steps);
            }
        } catch (Exception ignored) {
        } finally { try { r.release(); } catch (Exception ignored) {} }
        return fr;
    }

    interface Prog { void step(int pct); boolean stopped(); }

    /** 따라가기 결과를 저장 형식으로 */
    static void putTrack(JSONObject a, PersonTrack.Path p) throws Exception {
        JSONArray xs = new JSONArray(), ys = new JSONArray();
        for (int i = 0; i < p.x.length; i++) { xs.put(Math.round(p.x[i] * 1000) / 1000.0); ys.put(Math.round(p.y[i] * 1000) / 1000.0); }
        a.put("tx", xs); a.put("ty", ys); a.put("z", Math.round(p.z * 1000) / 1000.0); a.put("found", Math.round(p.found * 100) / 100.0);
        a.put("track", p.z < 0.999f);
    }

    /** 결과 영상에 넣을 '따라가는 화면' (영상 시간 → 화면 확대 · 이동) */
    static MatrixTransformation effect(JSONObject a) {
        JSONArray tx = a.optJSONArray("tx"), ty = a.optJSONArray("ty");
        final float z = (float) a.optDouble("z", 1);
        if (tx == null || ty == null || tx.length() == 0 || z >= 0.999f) return null;
        final float[] xs = new float[tx.length()], ys = new float[ty.length()];
        for (int i = 0; i < xs.length; i++) { xs[i] = (float) tx.optDouble(i, 0.5); ys[i] = (float) ty.optDouble(i, 0.5); }
        final float k = 1f / z;
        return presentationTimeUs -> {
            float[] cxy = PersonTrack.at(xs, ys, z, presentationTimeUs / 1_000_000.0 * FPS);
            float cx = 2 * cxy[0] - 1, cy = 1 - 2 * cxy[1];
            Matrix m = new Matrix();
            m.setScale(k, k);
            m.postTranslate(-k * cx, -k * cy);
            return m;
        };
    }

    /** 그 장면을 사진으로 + 사람 상자 (사람 다시 고르기 화면용) */
    static JSONObject frame(Context c, Uri u, PoseLandmarker pl, long ms) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, u);
            Bitmap bm = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 720, 720);
            if (bm == null) return null;
            JSONObject o = new JSONObject();
            o.put("w", bm.getWidth()); o.put("h", bm.getHeight()); o.put("ms", ms);
            JSONArray ps = new JSONArray();
            if (pl != null) for (PersonTrack.Det d : people(pl, bm)) ps.put(new JSONArray().put(d.x - d.w / 2).put(d.y - d.h / 2).put(d.w).put(d.h));
            o.put("people", ps);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.JPEG, 80, bo);
            o.put("img", "data:image/jpeg;base64," + android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP));
            return o;
        } finally { try { r.release(); } catch (Exception ignored) {} }
    }

    /* ---------- 3) 배경음악 ---------- */

    /** 받아 둔 배경음악 중 하나 (없으면 받아 옴). 다 실패하면 null */
    static File bgm(Context c, Random rnd) {
        File d = new File(c.getFilesDir(), "bgm"); if (!d.exists()) d.mkdirs();
        List<File> have = new ArrayList<>();
        for (String[] b : BGM) { File f = new File(d, "pixabay_" + b[0] + ".mp3"); if (f.exists() && f.length() > 50_000) have.add(f); }
        if (have.size() < BGM.length) for (String[] b : BGM) {
            File f = new File(d, "pixabay_" + b[0] + ".mp3");
            if (f.exists() && f.length() > 50_000) continue;
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(b[1]).openConnection();
                h.setConnectTimeout(15000); h.setReadTimeout(30000);
                h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) JungdoMovie");
                if (h.getResponseCode() / 100 != 2) continue;
                File tmp = new File(d, f.getName() + ".part");
                try (InputStream in = h.getInputStream(); FileOutputStream w = new FileOutputStream(tmp)) { byte[] buf = new byte[1 << 16]; int k; while ((k = in.read(buf)) > 0) w.write(buf, 0, k); }
                if (tmp.length() > 50_000 && tmp.renameTo(f)) have.add(f); else tmp.delete();
            } catch (Exception ignored) {}
            if (!have.isEmpty() && have.size() >= 2) break;   // 처음엔 두 곡만 받아도 시작 (나머지는 다음에)
        }
        return have.isEmpty() ? null : have.get(rnd.nextInt(have.size()));
    }

    static byte[] readAll(InputStream in) throws Exception {
        try (InputStream i = in) { java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int k; while ((k = i.read(b)) > 0) o.write(b, 0, k); return o.toByteArray(); }
    }
}
