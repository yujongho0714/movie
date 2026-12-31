package kr.jungdo.video;

import java.util.Arrays;
import java.util.List;

/**
 * 12/17 무비1(솔로캠) 따라가기를 앱에 옮긴 것 — 계산만 (안드로이드 기능 없음).
 * 프레임마다 찾은 사람 상자들 중에서 '처음 고른 그 아이'만 이어 붙여요.
 *  · 바로 앞 위치에서 너무 멀거나, 크기가 갑자기 달라지거나, 옷 · 머리 색이 다르면 다른 사람으로 보고 안 넘어가요.
 *  · 잠깐 가려져서 못 찾으면 그 자리에 멈춰 있다가, 원래 자리 근처에 다시 나타날 때만 이어서 따라가요.
 *  · 다 찾은 뒤에 흔들림 없이 부드럽게 다듬고, 줌은 영상 내내 같은 크기로 고정해요(울렁거림 방지).
 */
public final class PersonTrack {
    /** 한 사람 상자: 가운데(0~1), 크기(0~1), 색 분포 */
    public static final class Det {
        public final float x, y, w, h;
        public final float[] hist;
        public Det(float x, float y, float w, float h, float[] hist) { this.x = x; this.y = y; this.w = w; this.h = h; this.hist = hist; }
    }

    /** 결과: 샘플마다 가운데 x,y (0~1), 고정 줌 z (1 = 줌 없음), 찾은 비율 */
    public static final class Path {
        public float[] x, y;
        public float z = 1f, found;
        public float lo = 0f, hi = 1f;   // 12/31 칸 가운데가 갈 수 있는 끝 (옆 아이 자리로는 못 넘어가요)
        public int start = -1;
    }

    private PersonTrack() {}

    /** 색 분포 거리 (0 = 같음, 1 = 완전히 다름) */
    public static float dist(float[] a, float[] b) {
        if (a == null || b == null) return 0f;
        double s = 0;
        for (int i = 0; i < a.length; i++) s += Math.sqrt(Math.max(0, a[i]) * Math.max(0, b[i]));
        return (float) Math.sqrt(Math.max(0, 1 - s));
    }

    /** 처음 따라갈 사람: 화면에서 크고 가운데 있는 아이 (처음 3초 안) */
    private static int[] autoSeed(List<Det[]> fr, int first) {
        double best = -1; int bf = -1, bi = -1;
        for (int f = 0; f < fr.size() && f < first; f++) {
            Det[] d = fr.get(f);
            for (int i = 0; i < d.length; i++) {
                double sc = d[i].h * d[i].w * (1 - 0.8 * Math.abs(d[i].x - 0.5) * 2);
                if (sc > best) { best = sc; bf = f; bi = i; }
            }
        }
        if (bf < 0) {   // 처음 3초에 아무도 없으면 처음 나오는 사람
            for (int f = 0; f < fr.size(); f++) if (fr.get(f).length > 0) {
                Det[] d = fr.get(f); int k = 0;
                for (int i = 1; i < d.length; i++) if (d[i].h * d[i].w > d[k].h * d[k].w) k = i;
                return new int[]{f, k};
            }
            return null;
        }
        // 가장 좋은 점수의 80% 넘는 아이가 더 일찍 나오면 그 프레임부터 (같은 아이일 가능성이 높아서)
        for (int f = 0; f < bf; f++) {
            Det[] d = fr.get(f);
            for (int i = 0; i < d.length; i++) {
                double sc = d[i].h * d[i].w * (1 - 0.8 * Math.abs(d[i].x - 0.5) * 2);
                if (sc >= best * 0.8 && Math.hypot(d[i].x - fr.get(bf)[bi].x, d[i].y - fr.get(bf)[bi].y) < 0.15) return new int[]{f, i};
            }
        }
        return new int[]{bf, bi};
    }

    /** 사용자가 고른 점(0~1)에 있는 사람 */
    private static int[] pickSeed(List<Det[]> fr, int f0, float sx, float sy) {
        for (int f = Math.max(0, f0); f < fr.size(); f++) {
            Det[] d = fr.get(f);
            if (d.length == 0) continue;
            int k = -1; double bd = 1e9;
            for (int i = 0; i < d.length; i++) {
                boolean in = Math.abs(sx - d[i].x) <= d[i].w * 0.6 && Math.abs(sy - d[i].y) <= d[i].h * 0.6;
                double dd = Math.hypot(sx - d[i].x, sy - d[i].y) - (in ? 1 : 0);
                if (dd < bd) { bd = dd; k = i; }
            }
            return new int[]{f, k};
        }
        return null;
    }

    /**
     * @param fr    샘플마다 찾은 사람들
     * @param fps   1초에 몇 번 샘플했는지
     * @param aspect 화면 가로/세로 (거리 계산용)
     * @param seedF 사용자가 고른 프레임 (없으면 -1)
     */
    public static Path run(List<Det[]> fr, double fps, float aspect, int seedF, float sx, float sy) {
        int n = fr.size();
        Path p = new Path();
        p.x = new float[n]; p.y = new float[n];
        int[] seed = seedF >= 0 ? pickSeed(fr, seedF, sx, sy) : autoSeed(fr, (int) Math.ceil(fps * 3));
        if (seed == null || n == 0) { Arrays.fill(p.x, 0.5f); Arrays.fill(p.y, 0.5f); return p; }
        p.start = seed[0];
        Det[] hit = new Det[n];
        Det s0 = fr.get(seed[0])[seed[1]];
        hit[seed[0]] = s0;
        follow(fr, hit, seed[0], +1, s0, aspect);
        follow(fr, hit, seed[0], -1, s0, aspect);

        // 못 찾은 칸은 앞뒤를 이어서 채움 (처음 · 끝은 가장 가까운 위치 그대로)
        float[] hs = new float[n], ws = new float[n];
        int cnt = 0, last = -1;
        for (int i = 0; i < n; i++) if (hit[i] != null) {
            cnt++;
            p.x[i] = hit[i].x; p.y[i] = hit[i].y; hs[i] = hit[i].h; ws[i] = hit[i].w;
            if (last < 0) for (int j = 0; j < i; j++) { p.x[j] = p.x[i]; p.y[j] = p.y[i]; }
            else for (int j = last + 1; j < i; j++) { float k = (j - last) / (float) (i - last); p.x[j] = p.x[last] + (p.x[i] - p.x[last]) * k; p.y[j] = p.y[last] + (p.y[i] - p.y[last]) * k; }
            last = i;
        }
        for (int j = last + 1; j < n; j++) { p.x[j] = p.x[last]; p.y[j] = p.y[last]; }
        p.found = cnt / (float) n;

        // 부드럽게 (0.6초)
        p.x = gauss(p.x, 0.6 * fps); p.y = gauss(p.y, 0.6 * fps);

        // 줌: 아이 키의 1.6배가 화면 높이가 되게 (발차기로 커지는 것까지 생각해서 85% 지점 크기 기준)
        float[] hh = new float[cnt], ww = new float[cnt]; int q = 0;
        for (int i = 0; i < n; i++) if (hit[i] != null) { hh[q] = hs[i]; ww[q] = ws[i]; q++; }
        Arrays.sort(hh); Arrays.sort(ww);
        float ph = hh[Math.min(cnt - 1, (int) (cnt * 0.85))], pw = ww[Math.min(cnt - 1, (int) (cnt * 0.85))];
        float z = Math.max(1.6f * ph, 1.45f * pw);
        z = Math.max(0.45f, Math.min(1f, z));
        if (z > 0.92f || p.found < 0.3f) z = 1f;
        p.z = z;
        return p;
    }

    /**
     * 12/29 여러 명 나눠 찍기: 칸마다 그 안에 있던 아이를 따라가요. crops = 아이마다 {왼쪽,위,오른쪽,아래} (0~1).
     * 못 믿을 때(칸 안에 아이가 없음 · 반 넘게 놓침 · 다른 칸 아이와 같은 사람을 따라감)는 그 아이만 null → 멈춘 칸 그대로 써요.
     */
    public static Path[] group(List<Det[]> fr, double fps, float aspect, float[][] crops, int f0) {
        Path[] out = new Path[crops.length];
        for (int c = 0; c < crops.length; c++) {
            float[] q = crops[c]; float mx = (q[0] + q[2]) / 2, my = (q[1] + q[3]) / 2; Det s = null; int sf = -1;
            for (int f = Math.max(0, f0); f < fr.size() && s == null; f++) {
                double bd = 1e9;
                for (Det d : fr.get(f)) if (d.x >= q[0] && d.x <= q[2] && d.y >= q[1] && d.y <= q[3]) {
                    double dd = Math.hypot(d.x - mx, d.y - my); if (dd < bd) { bd = dd; s = d; sf = f; }
                }
            }
            if (s == null) continue;
            Path p = run(fr, fps, aspect, sf, s.x, s.y);
            // 12/31 이름과 자리는 관장님이 정한 그대로: 옆 칸과의 가운데 선을 넘지 않아요. 자주 넘어가려 하면 다른 아이를 따라간 것이라 멈춘 칸을 써요
            for (int o = 0; o < crops.length; o++) if (o != c) {
                float ox = (crops[o][0] + crops[o][2]) / 2, half = (mx + ox) / 2;
                if (ox > mx) p.hi = Math.min(p.hi, half); else if (ox < mx) p.lo = Math.max(p.lo, half);
            }
            int over = 0; for (float x : p.x) if (x < p.lo || x > p.hi) over++;
            if (p.found >= 0.5f && over <= p.x.length * 0.1f) out[c] = p;
        }
        boolean[] bad = new boolean[crops.length];
        for (int a = 0; a < out.length; a++) for (int b = a + 1; b < out.length; b++) if (out[a] != null && out[b] != null) {
            int same = 0, n = out[a].x.length;
            for (int i = 0; i < n; i++) if (Math.abs(out[a].x[i] - out[b].x[i]) < 0.03f && Math.abs(out[a].y[i] - out[b].y[i]) < 0.06f) same++;
            if (same > n * 0.15f) { bad[a] = true; bad[b] = true; }
        }
        for (int c = 0; c < out.length; c++) if (bad[c]) out[c] = null;
        return out;
    }

    /** 칸 크기는 그대로 두고 옮긴 칸 가운데 (영상 밖으로 안 나가게) */
    public static float[] center(Path p, float[] crop, double fi) {
        int n = p.x.length; fi = Math.max(0, Math.min(n - 1, fi));
        int i = (int) Math.floor(fi), j = Math.min(n - 1, i + 1); float k = (float) (fi - i), hw = (crop[2] - crop[0]) / 2, hh = (crop[3] - crop[1]) / 2;
        int s = Math.max(0, Math.min(n - 1, p.start)); float up = Math.max(-0.12f, Math.min(0.12f, (crop[1] + crop[3]) / 2 - p.y[s]));   // 위아래 여유는 처음 칸 그대로
        float x = p.x[i] + (p.x[j] - p.x[i]) * k, y = p.y[i] + (p.y[j] - p.y[i]) * k + up;
        x = Math.max(p.lo, Math.min(p.hi, x));
        return new float[]{Math.max(hw, Math.min(1 - hw, x)), Math.max(hh, Math.min(1 - hh, y))};
    }

    private static void follow(List<Det[]> fr, Det[] hit, int from, int dir, Det s0, float aspect) {
        float lx = s0.x, ly = s0.y, lh = s0.h, lw = s0.w;
        float vx = 0, vy = 0;
        float[] ref = s0.hist == null ? null : s0.hist.clone();
        int miss = 0;
        for (int f = from + dir; f >= 0 && f < fr.size(); f += dir) {
            Det[] d = fr.get(f);
            float gate = Math.min(2.2f, 0.7f + 0.25f * miss);   // 못 찾은 시간이 길수록 조금 넓게
            float px = lx + vx * Math.min(miss + 1, 3), py = ly + vy * Math.min(miss + 1, 3);
            int bi = -1; float bc = 1e9f, second = 1e9f;
            for (int i = 0; i < d.length; i++) {
                float dx = (d[i].x - px) * aspect, dy = d[i].y - py;
                float dd = (float) Math.hypot(dx, dy) / Math.max(0.05f, lh);
                float sz = (float) Math.abs(Math.log(d[i].h / Math.max(0.02f, lh)));
                float ap = dist(d[i].hist, ref);
                if (dd > gate || sz > 0.55f + 0.1f * Math.min(miss, 4) || ap > 0.5f) continue;
                float c = dd + 1.2f * sz + 1.6f * ap;
                if (c < bc) { second = bc; bc = c; bi = i; } else if (c < second) second = c;
            }
            // 두 사람이 겹쳐서 누가 누군지 애매하면 이번 칸은 건너뜀 (엉뚱한 아이로 넘어가지 않게)
            if (bi >= 0 && second - bc < 0.12f && miss == 0 && d.length > 1) {
                float ap1 = dist(d[bi].hist, ref);
                if (ap1 > 0.25f) bi = -1;
            }
            if (bi < 0) { miss++; vx *= 0.5f; vy *= 0.5f; continue; }
            Det h = d[bi];
            hit[f] = h;
            vx = (h.x - lx) * 0.5f + vx * 0.5f; vy = (h.y - ly) * 0.5f + vy * 0.5f;
            lx = h.x; ly = h.y; lh = lh * 0.6f + h.h * 0.4f; lw = lw * 0.6f + h.w * 0.4f;
            if (ref != null && h.hist != null && dist(h.hist, ref) < 0.3f)
                for (int k = 0; k < ref.length; k++) ref[k] = ref[k] * 0.9f + h.hist[k] * 0.1f;
            miss = 0;
        }
    }

    public static float[] gauss(float[] a, double sig) {
        int n = a.length; float[] o = new float[n];
        if (sig < 0.5) { System.arraycopy(a, 0, o, 0, n); return o; }
        int r = (int) Math.ceil(sig * 3);
        for (int i = 0; i < n; i++) {
            double t = 0, w = 0;
            for (int d = -r; d <= r; d++) { int j = i + d; if (j < 0 || j >= n) continue; double g = Math.exp(-d * d / (2 * sig * sig)); t += a[j] * g; w += g; }
            o[i] = (float) (t / w);
        }
        return o;
    }

    /** 이 시각(샘플 단위 실수)에 화면 가운데 — 영상 밖으로 안 나가게 */
    public static float[] at(float[] xs, float[] ys, float z, double fi) {
        int n = xs.length;
        if (n == 0) return new float[]{0.5f, 0.5f};
        fi = Math.max(0, Math.min(n - 1, fi));
        int i = (int) Math.floor(fi), j = Math.min(n - 1, i + 1); float k = (float) (fi - i);
        float x = xs[i] + (xs[j] - xs[i]) * k, y = ys[i] + (ys[j] - ys[i]) * k;
        float hz = z / 2;
        return new float[]{Math.max(hz, Math.min(1 - hz, x)), Math.max(hz, Math.min(1 - hz, y))};
    }
}
