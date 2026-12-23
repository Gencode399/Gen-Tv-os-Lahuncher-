#!/usr/bin/env python3
"""Grows the ice that Gen Glass freezes with: tools/frost.py [target.webp]

Simulates crystal growth with Clifford Reiter's model (A local cellular model for snow crystal growth,
2005) on a hexagonal grid that wraps around, so the result tiles. The picture stores, per pixel,
  red    when it froze, evenly spread from 0 (first) to 255 (last), so a threshold makes the ice grow
  green  how thick the ice became
  blue   slow clouds, for places where the ice is milky
Needs numpy and pillow.
"""
import sys

import numpy as np
from PIL import Image

SIZE = 512
ROWS = 592  # Rows of a hexagonal grid lie closer together: 592 * sin(60 deg) = 512.
SEEDS = 70


def around(a, f):
    """Combines the six neighbours of every cell; odd rows are shifted half a cell to the right."""
    left, right = np.roll(a, 1, 1), np.roll(a, -1, 1)
    up, down = np.roll(a, 1, 0), np.roll(a, -1, 0)
    odd = (np.arange(a.shape[0]) % 2 == 1)[:, None]
    up2 = np.where(odd, np.roll(up, -1, 1), np.roll(up, 1, 1))
    down2 = np.where(odd, np.roll(down, -1, 1), np.roll(down, 1, 1))
    return f(f(f(left, right), f(up, down)), f(up2, down2))


def smooth(rng, sigma, rows=ROWS):
    """Noise that tiles."""
    fy, fx = np.fft.fftfreq(rows)[:, None], np.fft.rfftfreq(SIZE)[None, :]
    n = np.fft.irfft2(np.fft.rfft2(rng.standard_normal((rows, SIZE))) * np.exp(-2 * (np.pi * sigma) ** 2 * (fx**2 + fy**2)), (rows, SIZE))
    return (n - n.mean()) / n.std()


def grow(rng):
    # Damp and dry air next to each other: ferns here, plates there.
    vapour = np.clip(0.42 + 0.055 * smooth(rng, 34), 0.3, 0.56)
    gain = np.clip(0.0016 + 0.0013 * smooth(rng, 26), 0.0002, 0.005)
    s = vapour.copy()
    when = np.full(s.shape, -1)
    starts = [(rng.integers(ROWS), rng.integers(SIZE), int(rng.random() ** 1.5 * 420)) for _ in range(SEEDS)]
    for step in range(4000):
        for y, x, t in starts:
            if t == step:
                s[y, x] = max(s[y, x], 1.0)
        ice = s >= 1.0
        when[ice & (when < 0)] = step
        if (when >= 0).mean() > 0.93:
            break
        wet = ice | around(ice, np.logical_or)
        u = np.where(wet, 0.0, s)
        u += 0.5 * (around(u, np.add) / 6 - u)
        s = u + np.where(wet, s + gain, 0.0)
    return s, when


def main():
    rng = np.random.default_rng(27)
    s, when = grow(rng)
    thick = np.where(when >= 0, np.clip(s - 1.0, 0, None), 0)
    # Ranks instead of steps: at a threshold of 30 % exactly 30 % of the surface is frozen.
    order = np.where(when >= 0, when, when.max() + 1) + rng.random(s.shape) * 0.9
    rank = np.empty(s.size)
    rank[np.argsort(order, axis=None)] = np.linspace(0, 1, s.size)
    rank = rank.reshape(s.shape)
    thick = np.clip(thick / np.percentile(thick[when >= 0], 97), 0, 1) ** 0.7
    clouds = np.clip(0.5 + 0.2 * smooth(rng, 22) + 0.09 * smooth(rng, 7), 0, 1)
    # On a real window no two crystals point the same way, so the grid is bent out of shape.
    bx, by = (8 * smooth(rng, 44, SIZE) + 1.5 * smooth(rng, 12, SIZE) for _ in range(2))

    def bend(a):
        y, x = np.mgrid[0:SIZE, 0:SIZE].astype(float)
        x, y = x + bx, y + by
        x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
        fx, fy = x - x0, y - y0
        at = lambda j, i: a[j % SIZE, i % SIZE].astype(float)
        top = at(y0, x0) * (1 - fx) + at(y0, x0 + 1) * fx
        low = at(y0 + 1, x0) * (1 - fx) + at(y0 + 1, x0 + 1) * fx
        return np.clip(top * (1 - fy) + low * fy + 0.5, 0, 255).astype(np.uint8)

    def square(a):
        """From the shifted rows of the grid to square pixels."""
        a = a.copy()
        a[1::2] = (a[1::2] + np.roll(a[1::2], 1, 1)) / 2
        return np.asarray(Image.fromarray((a * 255).astype(np.uint8)).resize((SIZE, SIZE), Image.LANCZOS))

    out = np.dstack([bend(square(rank)), bend(square(thick)), square(clouds)])
    Image.fromarray(out).save(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/frost.webp", lossless=True, quality=100, method=6)


main()
