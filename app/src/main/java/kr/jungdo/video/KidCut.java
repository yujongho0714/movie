package kr.jungdo.video;

import java.util.ArrayList;
import java.util.List;

/** 1/1 여러 명 나누기의 구간 계산만 모은 것 (폰 없이도 시험할 수 있게 안드로이드 기능은 안 써요). 구간 = 원본 영상 기준 {시작 ms, 끝 ms} */
final class KidCut {
    /** 이보다 짧게 남은 토막은 없는 것으로 봐요 */
    static final long TINY = 300;

    private KidCut() {}

    static long total(List<long[]> a) { long t = 0; for (long[] g : a) t += g[1] - g[0]; return t; }

    static List<long[]> copy(List<long[]> a) { List<long[]> o = new ArrayList<>(); for (long[] g : a) o.add(new long[]{g[0], g[1]}); return o; }

    /** 시간 순서로 놓고, 겹치거나 맞닿은 것은 하나로 */
    static List<long[]> join(List<long[]> a, List<long[]> b) {
        List<long[]> all = copy(a); all.addAll(copy(b));
        all.sort((p, q) -> Long.compare(p[0], q[0]));
        List<long[]> o = new ArrayList<>();
        for (long[] g : all) {
            if (g[1] <= g[0]) continue;
            if (!o.isEmpty() && g[0] <= o.get(o.size() - 1)[1]) { long[] l = o.get(o.size() - 1); l[1] = Math.max(l[1], g[1]); }
            else o.add(g);
        }
        return o;
    }

    /** a 에서 cut 을 뺀 나머지 (아주 짧은 토막은 버림) */
    static List<long[]> minus(List<long[]> a, List<long[]> cut) {
        List<long[]> o = new ArrayList<>(), cs = join(cut, new ArrayList<>());
        for (long[] g : join(a, new ArrayList<>())) {
            long cur = g[0];
            for (long[] c : cs) {
                if (c[1] <= cur || c[0] >= g[1]) continue;
                if (c[0] - cur >= TINY) o.add(new long[]{cur, c[0]});
                cur = Math.max(cur, c[1]);
            }
            if (g[1] - cur >= TINY) o.add(new long[]{cur, g[1]});
        }
        return o;
    }

    /** 이어 붙여 보이는 시간 t0 ~ t1 이 원본에서는 어디인지 */
    static List<long[]> slice(List<long[]> segs, long t0, long t1) {
        List<long[]> o = new ArrayList<>(); long acc = 0;
        for (long[] g : segs) {
            long len = g[1] - g[0], a = Math.max(t0, acc), z = Math.min(t1, acc + len);
            if (z > a) o.add(new long[]{g[0] + a - acc, g[0] + z - acc});
            acc += len;
        }
        return o;
    }

    /** 이어진 자리에서 딸려 온 아주 짧은 토막 빼기 (옆 아이가 번쩍 나오지 않게). 다 짧으면 그대로 */
    static List<long[]> clean(List<long[]> a) {
        List<long[]> o = new ArrayList<>(); for (long[] g : a) if (g[1] - g[0] >= TINY) o.add(new long[]{g[0], g[1]});
        return o.isEmpty() ? copy(a) : o;
    }

    private static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";

    /** 이름 찾기: 글자 그대로 또는 첫소리(ㄱㄷㅇ → 김도윤) */
    static boolean match(String name, String q) {
        q = q == null ? "" : q.trim();
        if (q.isEmpty() || name.contains(q)) return true;
        StringBuilder b = new StringBuilder();
        for (char c : name.toCharArray()) b.append(c >= 0xAC00 && c <= 0xD7A3 ? CHO.charAt((c - 0xAC00) / 588) : c);
        return b.indexOf(q) >= 0;
    }
}
