/*
  © 2026 유종호 (용인대 정도 태권도 2관). All rights reserved.
  줄넘기 실시간 판정 — 촬영하는 동안 아이마다(칸마다) 뛴 횟수와 걸린 횟수를 세요.
  · 12/23 새로 고침: 어깨 · 골반 · 두 발목이 "같이" 떴다 내려와야 1번 (무릎 굽히기 · 팔 흔들기 · 걷기는 안 세요)
  · 3번 이어서 뛰면 그때부터 인정하고, 앞의 것까지 한꺼번에 넣어요 (한두 번 들썩인 건 안 세요)
  · 뛰다가 발이 0.9초 넘게 멈추면(줄에 걸리거나 줄이 멈추면) 걸림 1번
  · 마지막에 멈춘 건(심사 끝) 걸림으로 안 세요
  · 자동으로 센 값이라 틀릴 수 있어요 (참고용)
*/
package kr.jungdo.video;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.pose.Pose;
import com.google.mlkit.vision.pose.PoseDetection;
import com.google.mlkit.vision.pose.PoseDetector;
import com.google.mlkit.vision.pose.PoseLandmark;
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions;

import org.json.JSONArray;

public class RopeJudge implements ImageAnalysis.Analyzer {
    public interface Boxes { float[][] get(); }          // 칸 위치 (영상 기준 0~1: 왼쪽, 위, 오른쪽, 아래)
    public interface Listener { void onUpdate(int[] miss, int[] jumps); }

    private final int n;
    private final PoseDetector[] det;
    private final Track[] tr;
    private final Boxes boxes;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean on = false;
    private long t0 = 0, fpsT = 0; private int fpsN = 0;
    /** 1초에 몇 장이나 보는지 (12장보다 적으면 빨리 뛰는 걸 놓칠 수 있어요). 0 = 아직 모름 */
    public volatile int fps = 0;

    public RopeJudge(int n, Boxes boxes, Listener l) {
        this.n = Math.max(1, n); this.boxes = boxes; this.listener = l;
        det = new PoseDetector[this.n]; tr = new Track[this.n];
        for (int i = 0; i < this.n; i++) {
            det[i] = PoseDetection.getClient(new PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build());
            tr[i] = new Track();
        }
    }

    public void start() { synchronized (tr) { for (int i = 0; i < n; i++) tr[i] = new Track(); } t0 = SystemClock.uptimeMillis(); fps = 0; fpsN = 0; fpsT = t0; on = true; post(); }
    public void stop() { on = false; synchronized (tr) { for (Track t : tr) t.finish(); } post(); }
    public void close() { on = false; for (PoseDetector d : det) try { d.close(); } catch (Exception ignored) {} }

    public String json() {
        JSONArray a = new JSONArray();
        // [걸림, 뛴 횟수, [걸린 때(ms)], [뛴 때(ms)]] — 영상에 숫자를 시간에 맞춰 넣을 때 써요
        synchronized (tr) { for (Track t : tr) { JSONArray o = new JSONArray(); o.put(t.miss); o.put(t.jumps);
            JSONArray mt = new JSONArray(); for (long x : t.missT) mt.put(x - t0); JSONArray jt = new JSONArray(); for (long x : t.jumpT) jt.put(x - t0);
            o.put(mt); o.put(jt); a.put(o); } }
        return a.toString();
    }

    private void post() {
        final int[] m = new int[n], j = new int[n];
        synchronized (tr) { for (int i = 0; i < n; i++) { m[i] = tr[i].miss; j[i] = tr[i].jumps; } }
        main.post(() -> listener.onUpdate(m, j));
    }

    @Override
    public void analyze(@NonNull ImageProxy p) {
        try {
            if (!on) return;
            Bitmap b = p.toBitmap();
            int rot = p.getImageInfo().getRotationDegrees();
            if (rot != 0) { Matrix m = new Matrix(); m.postRotate(rot); b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
            float[][] bx = boxes.get();
            long t = SystemClock.uptimeMillis();
            int W = b.getWidth(), H = b.getHeight();
            for (int i = 0; i < n && on; i++) {
                float[] q = bx != null && i < bx.length ? bx[i] : new float[]{0, 0, 1, 1};
                int bx0 = clamp((int) (q[0] * W), 0, W - 2), by0 = clamp((int) (q[1] * H), 0, H - 2);
                int bx1 = clamp((int) (q[2] * W), bx0 + 2, W), by1 = clamp((int) (q[3] * H), by0 + 2, H);
                // 아이가 작게 찍혀도 또렷하게: 지난번에 찾은 아이 둘레만 크게 잘라서 봐요 (못 찾으면 칸 전체)
                Track T = tr[i];
                int x = bx0, y = by0, x2 = bx1, y2 = by1;
                if (T.roi != null) { x = Math.max(bx0, (int) T.roi[0]); y = Math.max(by0, (int) T.roi[1]); x2 = Math.min(bx1, (int) T.roi[2]); y2 = Math.min(by1, (int) T.roi[3]); if (x2 - x < 40 || y2 - y < 60) { T.roi = null; x = bx0; y = by0; x2 = bx1; y2 = by1; } }
                Bitmap c = Bitmap.createBitmap(b, x, y, x2 - x, y2 - y);
                float[] body = null;
                try {
                    Pose pose = Tasks.await(det[i].process(InputImage.fromBitmap(c, 0)));
                    int[] K = {PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP, PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE};
                    float[] X = new float[K.length], Y = new float[K.length]; boolean ok = true;
                    // 꼭! 자른 그림 안의 위치에 자른 자리(x, y)를 더해요. 안 더하면 자르는 칸이 움직인 것까지 뛴 걸로 세요
                    for (int k = 0; k < K.length && ok; k++) { PoseLandmark l = pose.getPoseLandmark(K[k]); if (l == null || l.getInFrameLikelihood() < 0.6f) ok = false; else { X[k] = l.getPosition().x + x; Y[k] = l.getPosition().y + y; } }
                    if (ok) {
                        float sh = (Y[0] + Y[1]) / 2f, hip = (Y[2] + Y[3]) / 2f, ank = (Y[4] + Y[5]) / 2f;
                        if (sh < hip && hip < ank && ank - sh > 40) { body = new float[]{sh, hip, Y[4], Y[5]}; T.follow(X, sh, ank); }
                    }
                } catch (Exception ignored) {}
                synchronized (tr) { T.feed(t, body); }
            }
            fpsN++; if (t - fpsT >= 2000) { fps = Math.max(1, Math.round(fpsN * 1000f / (t - fpsT))); fpsN = 0; fpsT = t; }
            post();
        } catch (Throwable ignored) {
        } finally { p.close(); }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** 한 아이: 몸 전체(어깨 · 골반 · 두 발목)가 같이 떴다 내려오면 1번 뜀. 높이는 모두 어깨~발목 길이로 나눈 값 */
    static class Track {
        int jumps = 0, miss = 0, since = 0;   // since: 마지막 걸림 뒤로 뛴 횟수
        boolean up = false, active = false, missed = false;
        float scale = 0;
        float[] roi, lo, hi;                  // lo: 바닥에 있을 때, hi: 가장 높이 떴을 때 {평균, 어깨, 골반, 왼발목, 오른발목}
        long lastJump = 0, lastSeen = 0, tUp = 0, tHi = 0;
        final java.util.ArrayList<Long> missT = new java.util.ArrayList<>(), jumpT = new java.util.ArrayList<>(), wait = new java.util.ArrayList<>();
        static final float THR = 0.03f, BODY = 0.02f, FOOT = 0.015f;   // 전체 평균 · 어깨와 골반 · 발목마다 이만큼은 떠야 해요
        static final int NEED = 3;            // 이만큼 이어서 뛰어야 인정
        static final long STOP_MS = 900, LOST_MS = 300;                 // 뛰다가 멈추면 걸림 · 아이를 놓친 시간

        /** 자를 자리는 천천히 따라가게 (갑자기 움직이면 관절 찾기가 흔들려요) */
        void follow(float[] X, float sh, float ank) {
            float mn = 1e9f, mx = -1e9f; for (float v : X) { mn = Math.min(mn, v); mx = Math.max(mx, v); }
            float bd = (ank - sh) * 1.35f, cx = (mn + mx) / 2f, cy = (sh + ank) / 2f - 0.1f * bd;
            float[] q = {cx - bd * 0.6f, cy - bd * 0.8f, cx + bd * 0.6f, cy + bd * 0.8f};
            if (roi == null) roi = q; else for (int k = 0; k < 4; k++) roi[k] = roi[k] * 0.85f + q[k] * 0.15f;
        }
        void feed(long t, float[] p) {
            if (p == null) { if (t - lastSeen > LOST_MS) { lo = hi = null; up = false; roi = null; } }
            else {
                lastSeen = t;
                float len = (p[2] + p[3]) / 2f - p[0];
                scale = scale <= 0 ? len : scale * 0.95f + len * 0.05f;
                float s = Math.max(1f, scale);
                float[] v = {0, p[0] / s, p[1] / s, p[2] / s, p[3] / s};
                v[0] = (v[1] + v[2] + (v[3] + v[4]) / 2f) / 3f;           // 화면 위쪽 = 값이 작음
                if (lo == null) { lo = hi = v; tHi = t; up = false; }
                else if (!up) { if (v[0] > lo[0]) lo = v; else if (lo[0] - v[0] > THR) { up = true; hi = v; tUp = tHi = t; } }
                else if (v[0] < hi[0]) { hi = v; tHi = t; }
                else if (v[0] - hi[0] > THR) {
                    up = false;
                    boolean all = lo[1] - hi[1] > BODY && lo[2] - hi[2] > BODY && lo[3] - hi[3] > FOOT && lo[4] - hi[4] > FOOT;
                    boolean quick = t - tUp < 800;                          // 진짜 점프는 떴다 내려오는 데 0.8초 안 걸려요
                    lo = v;
                    if (all && quick) hop(tHi);
                }
            }
            if (active && t - lastJump > STOP_MS) { miss++; since = 0; missed = true; active = false; wait.clear(); missT.add(lastJump + 300); }
        }
        void hop(long t) {
            if (t - lastJump < 150) return;
            if (t - lastJump > STOP_MS) wait.clear();
            lastJump = t;
            if (active) { jumps++; since++; jumpT.add(t); return; }
            wait.add(t);
            if (wait.size() >= NEED) { active = true; jumps += wait.size(); since += wait.size(); jumpT.addAll(wait); wait.clear(); }
        }
        void finish() {
            // 마지막 걸림 뒤로 한 번도 안 뛰었으면 그건 심사가 끝나서 멈춘 것
            if (missed && since == 0 && miss > 0) { miss--; if (!missT.isEmpty()) missT.remove(missT.size() - 1); }
            active = false;
        }
    }
}
