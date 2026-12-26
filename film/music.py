#!/usr/bin/env python3
"""The music of the advertisement, played by numpy: 80 beats a minute, 20 bars, exactly 60 seconds.

  music.py <out.wav>           needs numpy and scipy; the clicks are the app's own interface sounds
"""
import pathlib, sys
import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, fftconvolve, sosfilt

R, BEAT = 48000, 0.75
N = R * 60
rng = np.random.default_rng(7)
dry, wet = np.zeros((N + R * 8, 2)), np.zeros((N + R * 8, 2))
A4 = 440.0
NAMES = {"C": 0, "C#": 1, "D": 2, "D#": 3, "E": 4, "F": 5, "F#": 6, "G": 7, "G#": 8, "A": 9, "A#": 10, "B": 11}


def hz(n):
    return A4 * 2 ** ((NAMES[n[:-1]] + 12 * int(n[-1]) - 57) / 12)


def put(x, beat, level=1.0, pan=0.0, room=0.3, late=0.0):
    i = int((beat * BEAT + late) * R)
    if i < 0:
        x = x[-i:]; i = 0
    x = x[:len(dry) - i]
    if x.ndim == 1:
        a = (pan + 1) * np.pi / 4
        x = np.stack([x * np.cos(a), x * np.sin(a)], 1) * 1.2
    dry[i:i + len(x)] += x * level * (1 - room * 0.5)
    wet[i:i + len(x)] += x * level * room


def band(x, lo=None, hi=None, order=2):
    if lo: x = sosfilt(butter(order, lo, "high", fs=R, output="sos"), x, axis=0)
    if hi: x = sosfilt(butter(order, hi, "low", fs=R, output="sos"), x, axis=0)
    return x


def piano(f, seconds=5.0, force=0.6):
    """Felt on strings: stiff strings ring a little sharp in their overtones, and each tone dies in two stages."""
    t = np.arange(int(R * seconds)) / R
    out = np.zeros((len(t), 2))
    stiff = 0.00035 * (f / 261) ** 1.1
    for k in range(1, 26):
        g = k * f * np.sqrt(1 + stiff * k * k)
        if g > 11000: break
        a = k ** -1.15 * abs(np.sin(np.pi * k * 0.127)) * np.exp(-k * (0.42 - 0.3 * force) * (f / 330) ** 0.55)
        fast = (0.9 + 0.33 * k) * (f / 261) ** 0.55
        env = 0.72 * np.exp(-t * fast * 1.5) + 0.28 * np.exp(-t * fast * 0.32)
        for cents, side in ((-0.7, 0.62), (0.0, 0.5), (0.8, 0.38)):
            s = np.sin(2 * np.pi * g * 2 ** (cents / 1200) * t + rng.uniform(0, 0.6)) * env * a
            out[:, 0] += s * side; out[:, 1] += s * (1 - side)
    knock = band(rng.normal(size=len(t)) * np.exp(-t * 90), 120, 1400) * 0.05 * force
    out += knock[:, None]
    out *= (np.minimum(1, t / 0.004) * np.minimum(1, (seconds - t) / 0.6))[:, None]
    return out * force


def strings(f, seconds, bright=1400.0, rise=1.6, fall=1.8, voices=7):
    t = np.arange(int(R * seconds)) / R
    out = np.zeros((len(t), 2))
    swell = 0.75 + 0.25 * np.sin(np.pi * np.clip(t / seconds, 0, 1))
    for v in range(voices):
        cents = (v - (voices - 1) / 2) * 3.4 + rng.uniform(-1, 1)
        wobble = 0.0016 * np.sin(2 * np.pi * (4.6 + rng.uniform(-0.5, 0.5)) * t + rng.uniform(0, 6)) * np.minimum(1, t / 1.5)
        phase = 2 * np.pi * f * 2 ** (cents / 1200) * (t + np.cumsum(wobble) / R) + rng.uniform(0, 6.28)
        s = np.zeros(len(t))
        for k in range(1, 30):
            if k * f > 9000: break
            a = 1 / k * np.exp(-(k * f / bright) ** 1.2)
            if a < 1e-4: break
            s += a * np.sin(k * phase + k * k * 0.3)
        p = (v / (voices - 1)) * 0.8 + 0.1
        out[:, 0] += s * np.cos(p * np.pi / 2); out[:, 1] += s * np.sin(p * np.pi / 2)
    env = np.minimum(1, t / rise) ** 1.5 * np.minimum(1, (seconds - t) / fall).clip(0) ** 1.3 * swell
    return out * env[:, None] / voices


def glass(f, seconds=3.2):
    t = np.arange(int(R * seconds)) / R
    s = sum(a * np.sin(2 * np.pi * f * r * t + p) * np.exp(-t * d) for r, a, d, p in ((1, 1, 1.5, 0), (2.76, 0.42, 2.6, 1), (5.4, 0.2, 4.4, 2), (8.93, 0.08, 7, 3), (1.004, 0.6, 1.4, 1)))
    return s * np.minimum(1, t / 0.002) * np.minimum(1, (seconds - t) / 0.3)


def pluck(f, seconds=0.9):
    t = np.arange(int(R * seconds)) / R
    s = sum(np.sin(2 * np.pi * f * k * t) / k ** 1.6 * np.exp(-t * (4 + 3.2 * k)) for k in range(1, 9))
    return s * np.minimum(1, t / 0.003)


def sub(f, seconds):
    t = np.arange(int(R * seconds)) / R
    s = np.sin(2 * np.pi * f * t) + 0.35 * np.sin(4 * np.pi * f * t) + 0.12 * np.sin(6 * np.pi * f * t)
    return s * np.minimum(1, t / 0.06) * np.minimum(1, (seconds - t) / 0.35).clip(0)


def boom(depth=1.0):
    t = np.arange(int(R * 4.5)) / R
    f = 34 + 52 * np.exp(-t * 11)
    s = np.sin(2 * np.pi * np.cumsum(f) / R) * np.exp(-t * 1.5)
    skin = band(rng.normal(size=len(t)), 60, 420) * np.exp(-t * 9) * 0.55
    air = band(rng.normal(size=len(t)), 1800, 7000) * np.exp(-t * 3.2) * 0.02
    return (s + skin + air) * np.minimum(1, t / 0.003) * depth


def kick():
    t = np.arange(int(R * 0.55)) / R
    f = 44 + 70 * np.exp(-t * 32)
    return np.sin(2 * np.pi * np.cumsum(f) / R) * np.exp(-t * 7.5) * np.minimum(1, t / 0.002)


def breath(seconds, top=6500, back=False):
    """Air that rises and closes: the wind before a new picture."""
    n = int(R * seconds); t = np.arange(n) / n
    x = rng.normal(size=(n, 2)); out = np.zeros((n, 2)); step = n // 40
    for i in range(41):  # A filter that opens while it moves.
        a, b = max(0, (i - 1) * step), min(n, (i + 1) * step)
        if a >= b: continue
        q = i / 40
        c = 300 + (top - 300) * (1 - q if back else q) ** 2
        w = np.hanning(b - a + 2)[1:-1][:, None]
        out[a:b] += band(x[max(0, a - 2000):b], c * 0.45, min(c, 20000))[-(b - a):] * w
    e = (1 - t) ** 2.2 if back else t ** 2.6 * np.minimum(1, (1 - t) / 0.02)
    return out * e[:, None]


# The harmony, one line per bar: bass, strings, notes for the plucks.
D = ("D2", "D3 A3 E4 F#4", "D4 F#4 A4 E5")
A = ("C#2", "C#3 A3 E4 G#4", "C#4 E4 A4 E5")
B = ("B1", "B2 F#3 D4 A4", "B3 D4 F#4 A4")
G = ("G1", "G2 D3 B3 F#4", "B3 D4 G4 A4")
E = ("E2", "E3 B3 D4 G4", "B3 E4 G4 A4")
F = ("F#1", "F#2 C#3 A3 E4", "C#4 F#4 A4 C#5")
bars = [None, None, None, D, A, B, G, D, F, G, D, A, B, G, D, A, G, D]

# Bars 1 to 3: darkness, one low tone, and light touching glass.
put(strings(hz("D2"), 11.5, 420, 5.0, 3.0), 0, 0.32, room=0.5)
put(strings(hz("A2"), 10.5, 600, 5.0, 3.0), 1, 0.24, room=0.5)
put(strings(hz("E4"), 7.0, 1500, 4.0, 2.5), 5, 0.10, room=0.7)
for b, n, l, p in ((0.6, "A5", .10, -.5), (2.5, "E6", .07, .5), (3.75, "D6", .06, -.2), (5, "F#6", .075, .35), (6, "A6", .05, -.6), (6.75, "E6", .06, .6), (7.5, "B5", .07, 0), (8.25, "D7", .035, .4)):
    put(glass(hz(n)), b, l, p, 0.85)
for b, n, v in ((3, "D4", .42), (4.5, "A4", .40), (6, "E5", .46), (7, "F#5", .38), (9, "D3", .5), (9, "A4", .42), (10, "E4", .36), (10.5, "F#4", .40)):
    put(piano(hz(n), 5.5, v), b, 0.42, room=0.55)
put(breath(2.4, 7000), 12 - 3.2, 0.085, room=0.5)

# Bar 4: the TV wakes. From here every bar has its chord.
put(boom(1.0), 12, 0.55, room=0.45)
for i, c in enumerate(bars):
    if not c: continue
    beat, late = i * 4, i >= 10
    lift = 1.0 + 0.35 * late
    for n in c[1].split():
        put(strings(hz(n), 4 * BEAT + 1.6, 1100 + 900 * late, 0.7, 1.7), beat, 0.155 * lift, room=0.45, late=-0.12)
    if late:
        put(strings(hz(c[1].split()[-1]) * 2, 4 * BEAT + 1.4, 2600, 1.0, 1.5), beat, 0.055, room=0.65, late=-0.1)
    put(sub(hz(c[0]) * (2 if hz(c[0]) < 40 else 1), 4 * BEAT + 0.2), beat, 0.075 * lift, room=0.05)
# The melody, for the piano. (beat, tone, force)
for b, n, v in ((12, "F#4", .55), (12, "D3", .5), (13.5, "E5", .5), (15, "D5", .42), (16, "C#5", .5), (16, "A3", .4), (17.5, "A4", .42), (19, "E5", .5),
                (20, "D5", .55), (20, "B2", .45), (21.5, "F#5", .5), (23, "E5", .42), (24, "D5", .5), (24, "G3", .42), (26, "B4", .42), (27, "A4", .4),
                (28, "F#5", .55), (28, "D3", .5), (29.5, "A5", .5), (31, "E5", .42), (32, "C#5", .5), (32, "F#3", .42), (34, "A4", .42), (35, "E5", .45),
                (36, "D5", .52), (36, "G3", .45), (37.5, "B4", .42), (38.5, "D5", .45), (39, "E5", .48), (39.5, "F#5", .5),
                (40, "A5", .72), (40, "D3", .62), (40, "D5", .5), (41.5, "F#5", .58), (43, "E5", .52), (44, "E5", .62), (44, "A3", .52), (45.5, "C#5", .52), (47, "A5", .6),
                (48, "B5", .7), (48, "B2", .58), (49.5, "A5", .58), (51, "F#5", .55), (52, "G5", .66), (52, "G3", .55), (53.5, "F#5", .55), (55, "D5", .55),
                (56, "F#5", .68), (56, "D3", .58), (57.5, "A5", .6), (59, "D6", .6), (60, "C#6", .66), (60, "A3", .55), (61.5, "A5", .56), (63, "E5", .55),
                (64, "D6", .74), (64, "G2", .62), (64, "B4", .5), (65.5, "B5", .58), (67, "A5", .58), (68, "F#5", .62), (68, "D3", .55), (69, "E5", .5), (69.5, "D5", .46)):
    put(piano(hz(n), 5.0, v), b, 0.66, room=0.4, late=rng.uniform(0, 0.012))
# Plucks like drops, soft at first, then carrying everything.
for i, c in enumerate(bars):
    if not c or i < 5: continue
    tones = c[2].split()
    for k in range(8):
        b = i * 4 + k / 2
        if b >= 69.5: break
        l = (0.032 + 0.028 * min(1, (i - 5) / 6)) * (1.35 if i >= 10 else 1) * (1.0 if k % 2 == 0 else 0.72)
        for echo in range(3):
            put(pluck(hz(tones[(k * 3 + i) % 4]) * (2 if k % 3 == 2 else 1)), b + echo * 0.75, l * 0.45 ** echo, (-1) ** (k + echo) * (0.35 + 0.2 * echo), 0.45)
# A heartbeat, from the middle on.
for b in range(28, 70):
    late = b >= 40
    if late or b % 2 == 0:
        put(kick(), b, 0.20 if late and b % 2 == 0 else 0.11, room=0.06)
    if late:
        t = np.arange(int(R * 0.09)) / R
        for h in (0.5, 0.75):
            put(band(rng.normal(size=len(t)), 6500) * np.exp(-t * 70), b + h, 0.016 if h == 0.5 else 0.008, 0.3 if b % 2 else -0.3, 0.25)
for b, l in ((40, 0.8), (52, 0.4), (64, 0.62)):
    put(boom(1.0), b, l * 0.75, room=0.45)
put(breath(3.0, 9000), 40 - 4, 0.11, room=0.45)
put(breath(2.2, 7000), 64 - 2.95, 0.07, room=0.45)
for b in (20, 26, 32, 37, 48, 52, 60):  # The cuts between scenes.
    put(breath(0.9, 5200), b - 1.2, 0.035, room=0.5)
    put(glass(hz("A6"), 2.0), b, 0.022, 0.3, 0.9)

# The end: silence, one line, the logo and its three tones.
put(breath(1.6, 5000, back=True), 70, 0.05, room=0.8)
put(strings(hz("D2"), 8.0, 380, 2.0, 3.0), 70, 0.18, room=0.5)
put(strings(hz("A3"), 7.0, 900, 2.0, 3.0), 71, 0.10, room=0.6)
put(boom(0.8), 73, 0.5, room=0.6)
for b, n, v in ((73, "D3", .6), (73, "A4", .62), (73.75, "E5", .6), (74.5, "F#5", .66), (74.5, "D4", .5), (74.5, "D2", .55)):
    put(piano(hz(n), 7.0, v), b, 0.60, room=0.6)
for b, n, l in ((73, "A5", .07), (73.75, "E6", .07), (74.5, "F#6", .08), (74.5, "D6", .06), (75.5, "A6", .03)):
    put(glass(hz(n), 4.5), b, l, 0.2 if n[0] == "E" else -0.2, 0.9)

# Where somebody presses a key on screen: the sounds of the app itself. (seconds, name) come from the film.
raw = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/raw"
try:
    sys.path.insert(0, str(pathlib.Path(__file__).parent))
    from film import presses
    for s, name in presses():
        r, x = wavfile.read(raw / f"{name}.wav")
        x = np.interp(np.arange(int(len(x) * R / r)) * r / R, np.arange(len(x)), x / 32768.0)
        put(x, s / BEAT, 0.30, 0.0, 0.35)
except (ImportError, OSError) as e:
    print("NOTE: without the sounds of the interface,", e)

# One large, soft room.
t = np.arange(int(R * 4.2)) / R
ir = rng.normal(size=(len(t), 2)) * np.exp(-t * 1.75)[:, None] * np.minimum(1, t / 0.012)[:, None]
ir = band(ir, 180, 5200)
ir[:, :] /= np.sqrt((ir ** 2).sum(0))
tail = np.stack([fftconvolve(wet[:, c], ir[:, c]) for c in (0, 1)], 1)[:len(dry)]
mix = band(dry + tail * 0.75, 24)[:N]
fade = np.ones(N); fade[-int(R * 1.1):] = np.cos(np.linspace(0, np.pi / 2, int(R * 1.1))) ** 1.5
mix *= fade[:, None]
mix /= np.abs(mix).max()
mix = np.tanh(mix * 1.9) / np.tanh(1.9)  # A little glue, no clipping.
wavfile.write(sys.argv[1], R, (mix / np.abs(mix).max() * 0.70 * 32767).astype(np.int16))
