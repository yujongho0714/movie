"""잔잔한 배경음악을 직접 합성해서 만든다 (저작권 걱정 없음: 처음부터 새로 만든 소리).
피아노 비슷한 아르페지오 + 부드러운 패드 + 낮은 베이스 + 간단한 리버브.
사용: python3 make_bgm.py <출력폴더>
"""
import sys, os, subprocess
import numpy as np
from scipy.signal import fftconvolve, butter, lfilter

SR = 44100
rng = np.random.default_rng(7)

def midi_hz(m):
    return 440.0 * 2 ** ((m - 69) / 12)

def piano(f, dur, vel=0.5):
    t = np.arange(int(SR * dur)) / SR
    env = np.exp(-t * 2.2) * (1 - np.exp(-t * 300))
    tone = np.zeros_like(t)
    for k, a in [(1, 1.0), (2, 0.42), (3, 0.18), (4, 0.09), (5, 0.04)]:
        tone += a * np.sin(2 * np.pi * f * k * t * (1 + 0.0004 * k)) * np.exp(-t * (0.8 * k))
    return vel * env * tone

def pad(freqs, dur):
    t = np.arange(int(SR * dur)) / SR
    att = min(1.0, dur / 3)
    env = np.minimum(1, t / att) * np.minimum(1, (dur - t) / att)
    s = np.zeros_like(t)
    for f in freqs:
        for d in (-0.6, 0.0, 0.7):
            s += np.sin(2 * np.pi * (f + d) * t + rng.uniform(0, 6.28))
    b, a = butter(2, 1800 / (SR / 2))
    return lfilter(b, a, s * env / (len(freqs) * 3))

def bass(f, dur):
    t = np.arange(int(SR * dur)) / SR
    env = np.minimum(1, t / 0.05) * np.exp(-t * 0.9)
    return env * (np.sin(2 * np.pi * f * t) + 0.25 * np.sin(4 * np.pi * f * t))

def reverb(x, sec=2.4, mix=0.28):
    n = int(SR * sec)
    t = np.arange(n) / SR
    ir = rng.standard_normal(n) * np.exp(-t * 3.0)
    b, a = butter(1, 3500 / (SR / 2))
    ir = lfilter(b, a, ir)
    ir /= np.sqrt(np.sum(ir ** 2))
    wet = fftconvolve(x, ir)[: len(x)]
    return (1 - mix) * x + mix * wet

# 화음: (근음 midi, 종류) — 종류: maj, min, maj7, add9
SHAPES = {'maj': [0, 4, 7], 'min': [0, 3, 7], 'maj7': [0, 4, 7, 11], 'm7': [0, 3, 7, 10], 'add9': [0, 4, 7, 14], 'sus2': [0, 2, 7]}

SONGS = [
    # 이름, 빠르기(bpm), 화음 진행, 아르페지오 무늬
    ('jungdo_bgm_01_morning', 76, [(60, 'add9'), (55, 'maj'), (57, 'm7'), (53, 'maj7')], [0, 1, 2, 3, 2, 1, 2, 3]),
    ('jungdo_bgm_02_sunny', 88, [(62, 'maj'), (57, 'maj'), (59, 'min'), (55, 'add9')], [0, 2, 1, 3, 0, 2, 1, 3]),
    ('jungdo_bgm_03_calm', 68, [(57, 'm7'), (53, 'maj7'), (60, 'add9'), (55, 'sus2')], [0, 1, 2, 3, 3, 2, 1, 2]),
    ('jungdo_bgm_04_warm', 82, [(65, 'maj7'), (62, 'm7'), (58, 'maj7'), (60, 'sus2')], [0, 2, 3, 1, 2, 3, 1, 2]),
]

def song(bpm, prog, pat, bars=16):
    beat = 60 / bpm
    bar = beat * 4
    total = bars * bar + 3
    out = np.zeros(int(SR * total))
    def add(sig, at):
        i = int(at * SR)
        j = min(len(out), i + len(sig))
        out[i:j] += sig[: j - i]
    for b in range(bars):
        root, kind = prog[b % len(prog)]
        notes = [root + s for s in SHAPES[kind]]
        t0 = b * bar
        add(0.22 * pad([midi_hz(n - 12) for n in notes[:3]], bar + 0.8), t0)
        add(0.30 * bass(midi_hz(root - 24), bar), t0)
        up = notes + [n + 12 for n in notes]
        for k, p in enumerate(pat):
            n = up[p % len(up)] + (12 if (b % 4 == 3 and k >= 4) else 0)
            vel = 0.20 + 0.06 * (k % 4 == 0) + rng.uniform(-0.02, 0.02)
            add(piano(midi_hz(n), beat * 2.5, vel), t0 + k * beat / 2 + rng.uniform(0, 0.012))
        if b % 2 == 1:  # 가끔 높은 멜로디 한 음
            add(piano(midi_hz(notes[-1] + 12), beat * 3, 0.12), t0 + beat * 3)
    out = reverb(out)
    # 처음·끝 부드럽게 (반복 재생에도 자연스럽게)
    fi, fo = int(SR * 1.5), int(SR * 3)
    out[:fi] *= np.linspace(0, 1, fi)
    out[-fo:] *= np.linspace(1, 0, fo)
    out /= np.max(np.abs(out)) / 0.8
    return out

def main(dst):
    os.makedirs(dst, exist_ok=True)
    for name, bpm, prog, pat in SONGS:
        x = song(bpm, prog, pat)
        st = np.stack([x, np.roll(x, int(SR * 0.012))], 1)  # 살짝 넓게
        pcm = (st * 32767).astype('<i2').tobytes()
        out = os.path.join(dst, name + '.mp3')
        subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', '-f', 's16le', '-ar', str(SR), '-ac', '2', '-i', '-',
                        '-c:a', 'libmp3lame', '-b:a', '128k', out], input=pcm, check=True)
        print(out, round(len(x) / SR, 1), 's')

if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else 'out')
