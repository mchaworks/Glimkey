#!/usr/bin/env python3
"""
Builds the Fun mode sound set (app/src/main/assets/fun/*.wav) from scratch: no samples, no licences.
Short, bright, marimba-like bells in D major pentatonic (D E F# A B), so every cue sits well with the others and with
the Typing Wrapped sounds. Minimal on purpose: a few notes, a tiny thump, a little air.
Run:  python3 tools/gen_fun_sounds.py   (needs numpy)
Levels are normalised here; the loudness of each cue is set in Fun.kt (FunSound).
"""
import os, wave
import numpy as np

SR = 32000
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "fun")
rng = np.random.default_rng(11)


def t_of(dur): return np.arange(int(SR * dur)) / SR

def smooth(x): return x * x * (3 - 2 * x)

def place(buf, sig, at):
    i = int(at * SR)
    n = min(len(sig), len(buf) - i)
    if n > 0: buf[i:i + n] += sig[:n]

def hz(semi_above_d4):
    """D4 = 293.66 Hz."""
    return 293.66 * 2 ** (semi_above_d4 / 12)

def bell(f, dur=0.5, gain=1.0, tau=0.12):
    """A marimba-ish pluck: fundamental + a quick 4x partial + a faint 10x click, soft attack."""
    t = t_of(dur)
    s = np.sin(2 * np.pi * f * t) * np.exp(-t / tau)
    s += 0.35 * np.sin(2 * np.pi * f * 4.0 * t) * np.exp(-t / (tau * 0.28))
    s += 0.10 * np.sin(2 * np.pi * f * 10.0 * t) * np.exp(-t / (tau * 0.08))
    a = np.clip(t / 0.003, 0, 1)
    return gain * s * smooth(a)

def thump(dur=0.16, f0=170.0, f1=55.0, gain=1.0):
    """A round little kick: a sine that falls fast."""
    t = t_of(dur)
    f = f1 + (f0 - f1) * np.exp(-t / 0.035)
    ph = 2 * np.pi * np.cumsum(f) / SR
    return gain * np.sin(ph) * np.exp(-t / 0.05) * smooth(np.clip(t / 0.002, 0, 1))

def bloop(dur=0.09, f0=330.0, f1=990.0, gain=1.0):
    """A rising 'pop' (bubble), the start of every explosion."""
    t = t_of(dur)
    f = f0 + (f1 - f0) * (t / dur) ** 0.6
    ph = 2 * np.pi * np.cumsum(f) / SR
    return gain * np.sin(ph) * np.exp(-t / 0.035) * smooth(np.clip(t / 0.002, 0, 1))

def air(dur=0.35, lo=5000.0, gain=1.0, tau=0.09):
    """A breath of high noise, the sparkle of the burst."""
    t = t_of(dur)
    n = rng.standard_normal(len(t))
    X = np.fft.rfft(n); f = np.fft.rfftfreq(len(n), 1 / SR)
    X *= 1 / (1 + (lo / np.maximum(f, 1.0)) ** 4)           # high-pass
    n = np.fft.irfft(X, len(n))
    return gain * n * np.exp(-t / tau) * smooth(np.clip(t / 0.01, 0, 1))

def fade_out(x, ms=30):
    n = int(SR * ms / 1000); x = x.copy(); x[-n:] *= np.linspace(1, 0, n); return x

def finish(x, peak=0.85):
    x = x - x.mean()
    idx = np.where(np.abs(x) > 0.003 * np.abs(x).max())[0]
    x = x[: idx[-1] + 1] if len(idx) else x
    return fade_out(x / np.abs(x).max() * peak)

def save(name, x):
    x = np.clip(x, -1, 1)
    with wave.open(os.path.join(OUT, name + ".wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((x * 32767).astype("<i2").tobytes())
    print(f"{name}.wav  {len(x) / SR:.2f}s")


# D major pentatonic, semitones above D4
D4, E4, F4s, A4, B4 = 0, 2, 4, 7, 9
D5, E5, F5s, A5, B5 = 12, 14, 16, 19, 21
D6, E6, F6s, A6 = 24, 26, 28, 31

os.makedirs(OUT, exist_ok=True)

# pop: bubble + soft thump, then a four-note hop up the scale. The ordinary end of a streak.
buf = np.zeros(int(SR * 0.9))
place(buf, bloop(gain=0.8), 0.0)
place(buf, thump(gain=0.9), 0.0)
place(buf, air(0.25, gain=0.10), 0.02)
for i, n in enumerate([D5, F5s, A5, D6]):
    place(buf, bell(hz(n), 0.45, gain=0.55, tau=0.11), 0.07 + i * 0.065)
save("pop", finish(buf))

# big: for a long streak or a fast run: deeper thump, a five-note run to the high A, a shimmer on top.
buf = np.zeros(int(SR * 1.3))
place(buf, bloop(0.11, 300, 1200, gain=0.8), 0.0)
place(buf, thump(0.22, 190, 48, gain=1.0), 0.0)
place(buf, air(0.5, gain=0.16, tau=0.14), 0.02)
for i, n in enumerate([D5, E5, A5, D6, F6s]):
    place(buf, bell(hz(n), 0.6, gain=0.55, tau=0.14), 0.07 + i * 0.06)
place(buf, bell(hz(A6), 0.9, gain=0.45, tau=0.22), 0.42)
place(buf, bell(hz(D6), 0.9, gain=0.35, tau=0.22), 0.42)
save("big", finish(buf))

# milestone: every ten keys of a streak, one bright note and its fifth. Played faster as the streak climbs.
buf = np.zeros(int(SR * 0.5))
place(buf, bell(hz(D6), 0.4, gain=0.6, tau=0.09), 0.0)
place(buf, bell(hz(A6), 0.4, gain=0.35, tau=0.08), 0.045)
save("milestone", finish(buf))

# on: two quick notes up (the button was switched on); off: the same two, down and softer
buf = np.zeros(int(SR * 0.3))
place(buf, bell(hz(A5), 0.25, gain=0.6, tau=0.07), 0.0)
place(buf, bell(hz(D6), 0.25, gain=0.6, tau=0.08), 0.07)
save("on", finish(buf))

buf = np.zeros(int(SR * 0.3))
place(buf, bell(hz(D6), 0.25, gain=0.5, tau=0.06), 0.0)
place(buf, bell(hz(A5), 0.25, gain=0.5, tau=0.07), 0.07)
save("off", finish(buf, 0.7))

# best: a record. Three notes and a held top note, a little brighter than "big".
buf = np.zeros(int(SR * 1.0))
for i, n in enumerate([A5, D6, F6s]):
    place(buf, bell(hz(n), 0.5, gain=0.55, tau=0.12), 0.0 + i * 0.075)
place(buf, bell(hz(A6), 0.8, gain=0.5, tau=0.2), 0.24)
place(buf, air(0.3, lo=6500.0, gain=0.10, tau=0.1), 0.24)
save("best", finish(buf))

# note: one soft pluck for Key notes (every key plays one step of a D major pentatonic ladder). It is B4 here and the
# app plays it at 0.6x to 2x speed to reach D4 up to B5, so it is short and plain: no thump, no air.
buf = np.zeros(int(SR * 0.32))
place(buf, bell(hz(B4), 0.3, gain=0.8, tau=0.07), 0.0)
save("note", finish(buf, 0.8))
