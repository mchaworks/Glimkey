#!/usr/bin/env python3
"""
Builds the Typing Wrapped sound set (app/src/main/assets/wrapped/*.wav) from scratch: no samples, no licences.
Everything is soft sine / filtered noise in D major pentatonic (D E F# A B), so any two sounds sit well together.
Run:  python3 tools/gen_wrapped_sounds.py   (needs numpy)
Levels are normalised here; the loudness of each cue is set in WrappedSound.kt.
"""
import os, wave
import numpy as np

SR = 32000
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "wrapped")
rng = np.random.default_rng(7)


def t_of(dur): return np.arange(int(SR * dur)) / SR

def smooth(x): return x * x * (3 - 2 * x)

def place(buf, sig, at):
    i = int(at * SR)
    n = min(len(sig), len(buf) - i)
    if n > 0: buf[i:i + n] += sig[:n]

def tone(f, dur, attack, tau, partials=((1, 1.0),), taus=None):
    """A decaying sine with optional partials (ratio, gain); partial k decays with taus[k] (default: tau)."""
    t = t_of(dur); out = np.zeros_like(t)
    for k, (r, g) in enumerate(partials):
        tk = taus[k] if taus else tau
        out += g * np.sin(2 * np.pi * f * r * t) * np.exp(-t / tk)
    a = np.clip(t / max(attack, 1e-4), 0, 1)
    return out * smooth(a)

def band(x, lo, hi):
    """Soft band-pass by FFT masking."""
    X = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1 / SR)
    m = 1 / (1 + np.exp(-(f - lo) / (lo * 0.15 + 1))) * (1 - 1 / (1 + np.exp(-(f - hi) / (hi * 0.15 + 1))))
    return np.fft.irfft(X * m, len(x))

def lowpass(x, fc):
    X = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1 / SR)
    return np.fft.irfft(X * (1 / (1 + (f / fc) ** 4)), len(x))

def reverb(x, wet=0.25, tail=0.9, tau=0.28):
    n = int(SR * tail); t = np.arange(n) / SR
    ir = rng.standard_normal(n) * np.exp(-t / tau)
    ir = lowpass(ir, 5200); ir[: int(0.012 * SR)] *= np.linspace(0, 1, int(0.012 * SR))
    ir /= np.sqrt((ir ** 2).sum())
    y = np.fft.irfft(np.fft.rfft(x, len(x) + n) * np.fft.rfft(ir, len(x) + n), len(x) + n)
    x2 = np.concatenate([x, np.zeros(n)])
    return (1 - wet) * x2 + wet * y

def fade_out(x, ms=40):
    n = int(SR * ms / 1000); x = x.copy(); x[-n:] *= np.linspace(1, 0, n); return x

def trim_norm(x, peak=0.8):
    x = x - x.mean()
    idx = np.where(np.abs(x) > 0.002 * np.abs(x).max())[0]
    x = x[: idx[-1] + 1] if len(idx) else x
    return fade_out(x / np.abs(x).max() * peak)

def save(name, x):
    x = trim_norm(x)
    pcm = (np.clip(x, -1, 1) * 32767).astype("<i2")
    os.makedirs(OUT, exist_ok=True)
    with wave.open(os.path.join(OUT, name + ".wav"), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm.tobytes())
    print(f"{name:8s} {len(x) / SR:5.2f}s")

D4, A4, D5, A5, D6 = 293.66, 440.0, 587.33, 880.0, 1174.66
Fs5, Fs6 = 739.99, 1479.98
BELL = ((1, 1.0), (2.0, 0.16), (2.76, 0.07))

# intro: the card rises. A soft open fifth that swells in and breathes out.
t = t_of(1.5); pad = np.zeros_like(t)
for f, g in ((D4, 0.5), (A4, 0.36), (D5, 0.3), (A5, 0.08)):
    for det in (-0.003, 0.0, 0.003):
        pad += g * np.sin(2 * np.pi * f * (1 + det) * t + rng.uniform(0, 6.28))
env = smooth(np.clip(t / 0.62, 0, 1)) * smooth(np.clip((1.5 - t) / 0.6, 0, 1))
save("intro", reverb(pad * env, wet=0.3, tail=1.0))

# flip: the card turns over. A breath of air that peaks mid-turn, and a small settle at the end.
t = t_of(1.0); n = rng.standard_normal(len(t)); air = np.zeros_like(t)
for (lo, hi), c in (((350, 900), 0.32), ((800, 2200), 0.45), ((1800, 4200), 0.55)):
    air += band(n, lo, hi) * np.exp(-((t - c) / 0.17) ** 2)
air *= np.sin(np.pi * np.clip(t / 0.95, 0, 1)) ** 2
settle = np.zeros_like(t); place(settle, tone(150, 0.3, 0.006, 0.07, ((1, 1.0), (2, 0.2))), 0.93)  # kept faint: it should read as a landing, not a thump
save("flip", reverb(air / np.abs(air).max() * 0.8 + settle * 0.22, wet=0.18, tail=0.5))

# scratch: two tiny grains of foil. Played often, so very short and dry.
for i in (1, 2):
    t = t_of(0.075); g = band(rng.standard_normal(len(t)), 1700 + 300 * i, 6200)
    g *= smooth(np.clip(t / 0.006, 0, 1)) * np.exp(-t / 0.018)
    save(f"scratch{i}", g)

# scan: a glass glide that follows the light across the card (0 -> 1 -> 0 -> 1 over 2 s, like the animation).
t = t_of(2.0); u = t / 2.0
x = np.interp(u, [0, 1 / 3, 2 / 3, 1], [0, 1, 0, 1])
freq = 392.0 * 2 ** x; ph = 2 * np.pi * np.cumsum(freq) / SR
sig = np.sin(ph) + 0.18 * np.sin(2 * ph) + 0.05 * np.sin(3 * ph)
sig *= smooth(np.clip(t / 0.14, 0, 1)) * smooth(np.clip((2.0 - t) / 0.25, 0, 1)) * (0.75 + 0.25 * x)
save("scan", reverb(sig, wet=0.2, tail=0.6))

# ok: verified. A rising triad of small bells, then air.
buf = np.zeros(int(SR * 2.4))
for f, at, g in ((A5, 0.00, 0.5), (D6, 0.11, 0.46), (Fs6, 0.22, 0.42)):
    place(buf, g * tone(f, 1.6, 0.003, 0.5, BELL, taus=(0.5, 0.22, 0.12)), at)
save("ok", reverb(buf, wet=0.32, tail=1.1, tau=0.35))

# no: not yet. Two low, rounded notes that step down and fade, nothing harsh.
buf = np.zeros(int(SR * 1.1))
place(buf, 0.5 * tone(370.0, 0.6, 0.008, 0.13, ((1, 1.0), (2, 0.22), (3, 0.06))), 0.0)
place(buf, 0.46 * tone(D4, 0.8, 0.008, 0.18, ((1, 1.0), (2, 0.22), (3, 0.06))), 0.13)
save("no", reverb(lowpass(buf, 1500), wet=0.18, tail=0.5))

# slide: one soft pluck at D5; the app bends it up the pentatonic scale from slide to slide.
p = tone(D5, 0.7, 0.002, 0.2, ((1, 1.0), (2, 0.24), (3, 0.07)), taus=(0.22, 0.09, 0.04))
save("slide", reverb(p, wet=0.14, tail=0.4, tau=0.2))

# end: the week is told. A short D major arpeggio that settles into a held fifth.
buf = np.zeros(int(SR * 3.0))
for f, at, g in ((D5, 0.00, 0.5), (Fs5, 0.13, 0.46), (A5, 0.26, 0.44), (D6, 0.39, 0.4)):
    place(buf, g * tone(f, 1.4, 0.003, 0.4, BELL, taus=(0.42, 0.18, 0.1)), at)
t = t_of(2.4); held = (np.sin(2 * np.pi * D5 * t) + 0.8 * np.sin(2 * np.pi * A5 * t) + 0.5 * np.sin(2 * np.pi * D4 * t))
held *= smooth(np.clip((t - 0.2) / 0.7, 0, 1)) * smooth(np.clip((2.4 - t) / 1.2, 0, 1)) * 0.16
place(buf, held, 0.35)
save("end", reverb(buf, wet=0.34, tail=1.3, tau=0.4))

# ---- the small ones: everything else that moves ----

# rise: an element settles into place (staggered text, buttons, hints). A tiny, rounded tap.
p = tone(659.25, 0.25, 0.004, 0.05, ((1, 1.0), (2, 0.12)), taus=(0.06, 0.03))
save("rise", reverb(p, wet=0.1, tail=0.25, tau=0.12))

# tick: one step of a number counting up. Dry and tiny; the app bends its pitch up as the number grows.
save("tick", tone(880.0, 0.14, 0.002, 0.028, ((1, 1.0), (2, 0.1))))

# fill: a bar, ring, gauge or dial filling. The glide follows the same ease-out curve as the animation (fast, then settling).
t = t_of(1.7)
sgrid = np.linspace(0, 1, 2000)
bx = 3 * (1 - sgrid) ** 2 * sgrid * 0.2 + sgrid ** 3
by = 3 * (1 - sgrid) * sgrid ** 2 + sgrid ** 3
k = np.interp(np.clip(t / 1.4, 0, 1), bx, by)
f1 = 293.66 * 2 ** k; f2 = 440.0 * 2 ** k
ph1 = 2 * np.pi * np.cumsum(f1) / SR; ph2 = 2 * np.pi * np.cumsum(f2) / SR
sig = np.sin(ph1) + 0.45 * np.sin(ph2) + 0.1 * np.sin(2 * ph1)
sig *= smooth(np.clip(t / 0.09, 0, 1)) * smooth(np.clip((1.7 - t) / 0.45, 0, 1))
save("fill", reverb(sig, wet=0.25, tail=0.7))

# swish: the slide changes. A short, quiet breath.
t = t_of(0.3); air = lowpass(band(rng.standard_normal(len(t)), 700, 3200), 3600)
air *= np.sin(np.pi * np.clip(t / 0.28, 0, 1)) ** 2
save("swish", reverb(air, wet=0.12, tail=0.3, tau=0.14))

# foil: the scratched foil lets go. A short shimmer of grains with two tiny high bells.
t = t_of(0.5); g = band(rng.standard_normal(len(t)), 3200, 9500)
spark = np.clip(band(rng.standard_normal(len(t)), 20, 60) * 40 + 0.4, 0, 1)
g = g * spark * smooth(np.clip(t / 0.01, 0, 1)) * np.exp(-t / 0.13)
bells = np.zeros_like(t)
place(bells, tone(1760.0, 0.3, 0.002, 0.06), 0.0); place(bells, 0.8 * tone(2349.3, 0.3, 0.002, 0.06), 0.07)
save("foil", reverb(g / np.abs(g).max() * 0.6 + bells * 0.5, wet=0.2, tail=0.4, tau=0.15))

# ---- the last few: what still moved in silence ----

# check: the hairline ring on the card draws itself, then its tick lands. A short glass glide, then one small bell.
t = t_of(0.95); u = np.clip(t / 0.45, 0, 1); ease = 1 - (1 - u) ** 3
freq = D5 * (A5 / D5) ** ease; ph = 2 * np.pi * np.cumsum(freq) / SR
glide = np.sin(ph) + 0.12 * np.sin(2 * ph)
glide *= smooth(np.clip(t / 0.08, 0, 1)) * smooth(np.clip((0.5 - t) / 0.12, 0, 1)) * 0.7
buf = np.zeros(int(SR * 1.5)); place(buf, glide, 0.0)
place(buf, 0.6 * tone(Fs6, 1.0, 0.003, 0.3, BELL, taus=(0.3, 0.14, 0.08)), 0.45)
save("check", reverb(buf, wet=0.26, tail=0.8, tau=0.3))

# hold: a finger rests on the story and time pauses (and the same, a little higher, when it lets go). A tiny low, rounded tap.
p = tone(D4, 0.3, 0.006, 0.07, ((1, 1.0), (2, 0.14)), taus=(0.08, 0.04))
save("hold", reverb(lowpass(p, 1800), wet=0.1, tail=0.25, tau=0.12))

# bar: one bar of a chart rising. The app plays it once per bar, a step higher each time.
p = tone(D5, 0.3, 0.003, 0.06, ((1, 1.0), (2, 0.1)), taus=(0.07, 0.03))
save("bar", reverb(p, wet=0.1, tail=0.25, tau=0.12))

# ---- fill, one voice per story slide: the same glide (same ease-out, same length), but each slide starts on a higher note of the scale ----
def fill_voice(name, lo, hi):
    t = t_of(1.7)
    sgrid = np.linspace(0, 1, 2000)
    bx = 3 * (1 - sgrid) ** 2 * sgrid * 0.2 + sgrid ** 3
    by = 3 * (1 - sgrid) * sgrid ** 2 + sgrid ** 3
    k = np.interp(np.clip(t / 1.4, 0, 1), bx, by)
    ph1 = 2 * np.pi * np.cumsum(lo * 2 ** k) / SR; ph2 = 2 * np.pi * np.cumsum(hi * 2 ** k) / SR
    sig = np.sin(ph1) + 0.45 * np.sin(ph2) + 0.1 * np.sin(2 * ph1)
    sig *= smooth(np.clip(t / 0.09, 0, 1)) * smooth(np.clip((1.7 - t) / 0.45, 0, 1))
    save(name, reverb(sig, wet=0.25, tail=0.7))

# speed keeps the original "fill" (D4 + A4); days, hours, letters and clean climb the scale from there
fill_voice("fill1", 329.63, 493.88)     # E4 + B4
fill_voice("fill2", 369.99, 493.88)     # F#4 + B4
fill_voice("fill3", 440.00, 659.25)     # A4 + E5
fill_voice("fill4", 493.88, 739.99)     # B4 + F#5

# ---- ambient: a quiet pad that sits under the whole story and loops without a seam ----
# Every frequency is a multiple of 1/LOOP Hz and every swell fits a whole number of times in LOOP seconds, so the end
# meets the start exactly. Nothing here is trimmed, faded or reverbed (that would break the loop). Level is set in WrappedSound.kt.
SR2 = 16000; LOOP = 8.0
n2 = int(SR2 * LOOP); t2 = np.arange(n2) / SR2
snap = lambda f: round(f * LOOP) / LOOP
pad = np.zeros(n2)
# (frequency, gain, swells per loop, swell phase): an open D fifth with the 9th and the 3rd breathing in and out of it
for f, g, m, ph in ((146.83, 0.50, 1, 0.0), (220.00, 0.40, 2, 1.3), (293.66, 0.30, 1, 2.6), (329.63, 0.12, 3, 0.7),
                    (369.99, 0.10, 2, 4.1), (440.00, 0.18, 1, 5.2)):
    swell = 0.65 + 0.35 * np.sin(2 * np.pi * m * t2 / LOOP + ph)
    for det in (-0.25, 0.0, 0.25):                     # tiny detune: the slow beating makes it feel alive
        pad += g / 3 * swell * np.sin(2 * np.pi * snap(f + det) * t2 + ph)
# a faint breath of air; FFT filtering is circular, so it loops too
air = np.fft.irfft(np.fft.rfft(rng.standard_normal(n2)) * (np.fft.rfftfreq(n2, 1 / SR2) > 180) / (1 + (np.fft.rfftfreq(n2, 1 / SR2) / 900) ** 4), n2)
pad += 0.5 * air / np.abs(air).max() * (0.5 + 0.5 * np.sin(2 * np.pi * t2 / LOOP + 3.0))
pad = pad / np.abs(pad).max() * 0.8
pcm = (np.clip(pad, -1, 1) * 32767).astype("<i2")
with wave.open(os.path.join(OUT, "ambient.wav"), "wb") as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR2); w.writeframes(pcm.tobytes())
print(f"ambient  {LOOP:5.2f}s (loops)")
