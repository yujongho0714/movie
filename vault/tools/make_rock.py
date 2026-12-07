"""힘차고 신나는 록 배경음악 (애니 주제가풍, 멜로디는 전부 새로 만든 것).
드럼(킥·스네어·하이햇·크래시) + 파워코드 기타 + 베이스 + 리드 멜로디.
사용: python3 make_rock.py <출력폴더>
"""
import sys, os, subprocess
import numpy as np
from scipy.signal import butter, lfilter, fftconvolve

SR = 44100
rng = np.random.default_rng(11)
hz = lambda m: 440.0 * 2 ** ((m - 69) / 12)

def lp(x, f, o=2):
    b, a = butter(o, min(f, SR / 2 - 100) / (SR / 2)); return lfilter(b, a, x)
def hp(x, f, o=2):
    b, a = butter(o, f / (SR / 2), 'high'); return lfilter(b, a, x)
def T(d): return np.arange(int(SR * d)) / SR

def kick():
    t = T(0.35); f = 45 + 110 * np.exp(-t * 28)
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t * 9) + 0.3 * np.exp(-t * 200) * rng.standard_normal(len(t)) * 0.3
def snare():
    t = T(0.25); n = hp(rng.standard_normal(len(t)), 1500) * np.exp(-t * 16)
    return 0.8 * n + 0.5 * np.sin(2 * np.pi * 190 * t) * np.exp(-t * 25)
def hat(open_=False):
    t = T(0.25 if open_ else 0.06); return hp(rng.standard_normal(len(t)), 7000) * np.exp(-t * (12 if open_ else 70)) * 0.35
def crash():
    t = T(1.6); return hp(rng.standard_normal(len(t)), 4500) * np.exp(-t * 2.5) * 0.35

def guitar(root, dur, mute=False):
    # 파워코드(근음·5도·옥타브)를 찌그러뜨려 기타처럼
    t = T(dur); s = np.zeros_like(t)
    for m in (root, root + 7, root + 12):
        for det in (-0.08, 0.08):
            ph = (hz(m) * (1 + det / 100) * t) % 1.0
            s += 2 * ph - 1
    s = np.tanh(lp(s, 3000) * 4.0)
    env = np.minimum(1, t / 0.005) * (np.exp(-t * 14) if mute else np.minimum(1, (dur - t) / 0.02) * (0.75 + 0.25 * np.exp(-t * 3)))
    return lp(s * env, 4200 if not mute else 1800) * 0.22

def bass(m, dur):
    t = T(dur); ph = (hz(m) * t) % 1.0
    s = lp(2 * ph - 1, 700) + 0.6 * np.sin(2 * np.pi * hz(m) * t)
    return s * np.minimum(1, t / 0.004) * np.minimum(1, (dur - t) / 0.01) * 0.32

def lead(m, dur):
    t = T(dur); f = hz(m) * (1 + 0.004 * np.sin(2 * np.pi * 5.5 * t) * np.minimum(1, t / 0.25))
    ph = np.cumsum(f) / SR
    s = np.tanh(2.2 * (np.sin(2 * np.pi * ph) + 0.5 * np.sin(4 * np.pi * ph) + 0.25 * np.sin(6 * np.pi * ph)))
    env = np.minimum(1, t / 0.01) * np.minimum(1, (dur - t) / 0.04)
    return lp(s * env, 5000) * 0.16

def reverb(x, sec=1.4, mix=0.16):
    t = T(sec); ir = lp(rng.standard_normal(len(t)) * np.exp(-t * 4.5), 4000)
    ir /= np.sqrt(np.sum(ir ** 2)); return (1 - mix) * x + mix * fftconvolve(x, ir)[: len(x)]

MAJ = [0, 2, 4, 5, 7, 9, 11]
def make_melody(key, prog, bars, seed):
    """화음에 맞춰 리듬이 통통 튀는 새 멜로디(8분음표 격자) 만들기"""
    r = np.random.default_rng(seed)
    rhythms = [[2, 1, 1, 2, 2], [1, 1, 2, 1, 1, 2], [3, 1, 2, 2], [2, 2, 1, 1, 2], [1, 1, 1, 1, 4]]
    notes, cur = [], key + 12 + 4
    motif = [rhythms[r.integers(len(rhythms))] for _ in range(2)]
    for b in range(bars):
        root = prog[b % len(prog)]
        chord = [root + 12, root + 16 if (root - key) % 12 in (0, 5, 7) else root + 15, root + 19]
        rh = motif[(b // 2) % 2] if b % 4 != 3 else [4, 4]
        pos = 0
        for i, d in enumerate(rh):
            if i == 0 or r.random() < 0.45:
                tgt = min(chord, key=lambda c: abs(c - cur) + r.random() * 3)
            else:
                step = r.choice([-2, -1, 1, 2])
                sc = [key + 12 + o + 12 * k for k in (0, 1) for o in MAJ]
                tgt = min(sc, key=lambda c: abs(c - (cur + step)))
            cur = int(np.clip(tgt, key + 9, key + 28))
            notes.append((b, pos, d, cur)); pos += d
    return notes

SONGS = [
    # 이름, bpm, 조(midi), 진행(근음, 4마디 반복)
    ('jungdo_bgm_01_hero', 152, 52, [52, 48, 50, 47]),      # E  C  D  B 느낌
    ('jungdo_bgm_02_dash', 160, 57, [57, 53, 55, 52]),      # A  F  G  E
    ('jungdo_bgm_03_fight', 146, 50, [50, 46, 48, 45]),     # D  Bb C  A
    ('jungdo_bgm_04_victory', 156, 55, [55, 52, 48, 50]),   # G  E  C  D
]

def song(bpm, key, prog, seed, bars=32):
    beat = 60 / bpm; e8 = beat / 2; bar = beat * 4
    out = np.zeros(int(SR * (bars * bar + 2)))
    def add(sig, at, g=1.0):
        i = int(at * SR); j = min(len(out), i + len(sig)); out[i:j] += g * sig[: j - i]
    K, Sn, Cr = kick(), snare(), crash()
    mel = make_melody(key, prog, bars, seed)
    for b in range(bars):
        t0 = b * bar; root = prog[b % len(prog)]
        intro = b < 2; outro = b >= bars - 2
        if b % 8 == 0 or b == 2: add(Cr, t0)
        # 드럼
        for i in range(8):
            at = t0 + i * e8
            if not intro: add(hat(open_=(i == 7)), at, 0.9 if i % 2 == 0 else 0.6)
            if i in (0, 3, 4) or (i == 6 and b % 2): add(K, at, 0.9 if not intro else 0.5)
            if i in (2, 6) and not intro: add(Sn, at, 0.75)
        if b % 4 == 3 and not outro:  # 필인
            for i in range(4): add(Sn, t0 + 3 * beat + i * beat / 4, 0.35 + 0.1 * i)
        # 기타: 8분음표로 달리다가 마디 끝은 길게
        for i in range(8):
            add(guitar(root, e8 * (0.95 if i < 7 else 1.0), mute=(i % 2 == 1 and b % 4 != 3)), t0 + i * e8)
        # 베이스: 8분음표 + 옥타브 튀기기
        for i in range(8):
            add(bass(root - 12 + (12 if i in (3, 7) else 0), e8 * 0.9), t0 + i * e8)
    # 리드 멜로디 (처음 2마디는 쉬고 시작)
    for b, pos, d, m in mel:
        if 2 <= b < bars - 1:
            add(lead(m, d * e8 * 0.95), b * bar + pos * e8)
    out = reverb(out)
    fo = int(SR * 2.0); out[-fo:] *= np.linspace(1, 0, fo)
    out = np.tanh(out / np.max(np.abs(out)) * 1.6) / np.tanh(1.6) * 0.85   # 살짝 압축해서 힘 있게
    return out

def main(dst):
    os.makedirs(dst, exist_ok=True)
    for f in os.listdir(dst):
        if f.endswith('.mp3'): os.remove(os.path.join(dst, f))
    for n, (name, bpm, key, prog) in enumerate(SONGS):
        x = song(bpm, key, prog, seed=100 + n)
        st = np.stack([x, np.roll(x, int(SR * 0.008))], 1)
        out = os.path.join(dst, name + '.mp3')
        subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-f', 's16le', '-ar', str(SR), '-ac', '2', '-i', '-',
                        '-c:a', 'libmp3lame', '-b:a', '160k', out], input=(st * 32767).astype('<i2').tobytes(), check=True)
        print(out, round(len(x) / SR, 1), 's')

if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'out')
