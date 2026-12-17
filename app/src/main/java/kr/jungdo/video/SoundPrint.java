package kr.jungdo.video;

/**
 * 12/17 소리 지문: 영상 소리에 줄넘기 노래가 들어 있는지 찾기 (안드로이드 기능 없이 계산만).
 * 0.1초마다 16개 음역의 세기(로그)를 재고, 이웃 칸과의 차이(박자·멜로디 변화)로 비교해요.
 * 스피커로 틀고 찍어서 소리가 울리거나 작아도 변화 모양은 남아서 찾을 수 있어요.
 */
public final class SoundPrint {
    public static final int BANDS = 16;
    public static final double HOP_S = 0.1;

    private SoundPrint() {}

    /** 모노 PCM(-1~1) → 지문 [프레임][음역] */
    public static float[][] features(float[] pcm, int n, int sr) {
        int hop = Math.max(1, (int) Math.round(sr * HOP_S));
        int win = 1;
        while (win < sr * 0.09) win <<= 1;
        int frames = n < win ? 0 : 1 + (n - win) / hop;
        float[][] out = new float[frames][BANDS];
        // 음역 경계: 150Hz ~ 6000Hz 로그 간격
        int[] edge = new int[BANDS + 1];
        for (int b = 0; b <= BANDS; b++) {
            double f = 150 * Math.pow(6000.0 / 150, b / (double) BANDS);
            edge[b] = Math.min(win / 2, Math.max(1, (int) Math.round(f * win / sr)));
        }
        double[] hann = new double[win];
        for (int i = 0; i < win; i++) hann[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (win - 1));
        double[] re = new double[win], im = new double[win];
        for (int f = 0; f < frames; f++) {
            int o = f * hop;
            for (int i = 0; i < win; i++) { re[i] = pcm[o + i] * hann[i]; im[i] = 0; }
            fft(re, im);
            for (int b = 0; b < BANDS; b++) {
                double e = 0;
                int a = edge[b], z = Math.max(edge[b + 1], a + 1);
                for (int k = a; k < z; k++) e += re[k] * re[k] + im[k] * im[k];
                out[f][b] = (float) Math.log10(e / (z - a) + 1e-9);
            }
        }
        return out;
    }

    /** 시간 변화(다음 칸 - 이전 칸) — 스피커 음색 차이를 없애 줌 */
    public static float[][] delta(float[][] f) {
        if (f.length < 3) return new float[0][BANDS];
        float[][] d = new float[f.length - 2][BANDS];
        for (int t = 1; t < f.length - 1; t++)
            for (int b = 0; b < BANDS; b++) d[t - 1][b] = f[t + 1][b] - f[t - 1][b];
        return d;
    }

    /**
     * 영상 지문 v 가 노래 지문 s 의 어느 자리와 가장 닮았는지 (피어슨 상관 0~1).
     * 반환 [최고 점수, 그 자리(프레임)]
     */
    public static double[] match(float[][] v, float[][] s) {
        int n = v.length;
        if (n < 30 || s.length < n) return new double[]{0, -1};
        int len = n * BANDS;
        double vm = 0;
        for (float[] r : v) for (float x : r) vm += x;
        vm /= len;
        double vv = 0;
        double[] vz = new double[len];
        int p = 0;
        for (float[] r : v) for (float x : r) { double d = x - vm; vz[p++] = d; vv += d * d; }
        if (vv < 1e-6) return new double[]{0, -1};
        double best = 0; int at = -1;
        for (int o = 0; o + n <= s.length; o++) {
            double sm = 0, ss = 0, sv = 0;
            for (int t = 0; t < n; t++) { float[] r = s[o + t]; for (int b = 0; b < BANDS; b++) sm += r[b]; }
            sm /= len;
            p = 0;
            for (int t = 0; t < n; t++) {
                float[] r = s[o + t];
                for (int b = 0; b < BANDS; b++) { double d = r[b] - sm; ss += d * d; sv += d * vz[p++]; }
            }
            if (ss < 1e-6) continue;
            double c = sv / Math.sqrt(ss * vv);
            if (c > best) { best = c; at = o; }
        }
        return new double[]{best, at};
    }

    /**
     * 줄넘기 노래인지 판단: 전체가 아주 닮았거나(0.6 이상),
     * 꽤 닮았고(0.38 이상) 앞쪽 · 뒤쪽 절반이 각각 노래의 같은 흐름 자리(±0.3초)에서 찾아지면 노래.
     * 반환 [점수, 노래 위치(초), 노래면 1]
     */
    public static double[] judge(float[][] v, float[][] s) {
        double[] m = match(v, s);
        if (m[0] >= 0.6) return new double[]{m[0], m[1] * HOP_S, 1};
        if (m[0] < 0.38 || v.length < 80) return new double[]{m[0], m[1] * HOP_S, 0};
        int h = v.length / 2;
        float[][] a = java.util.Arrays.copyOfRange(v, 0, h), b = java.util.Arrays.copyOfRange(v, h, v.length);
        double[] ma = match(a, s), mb = match(b, s);
        boolean ok = ma[0] >= 0.3 && mb[0] >= 0.3 && Math.abs((mb[1] - ma[1]) - h) <= 3 && Math.abs(ma[1] - m[1]) <= 3;
        return new double[]{m[0], m[1] * HOP_S, ok ? 1 : 0};
    }

    /** 소리 크기 (RMS) */
    public static double rms(float[] pcm, int n) {
        if (n <= 0) return 0;
        double e = 0;
        for (int i = 0; i < n; i++) e += pcm[i] * pcm[i];
        return Math.sqrt(e / n);
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }
}
