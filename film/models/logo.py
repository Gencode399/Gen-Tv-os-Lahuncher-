#!/usr/bin/env python3
"""Writes the "gen tv" wordmark as a Sculta script: the strokes of ui/Wordmark.kt, cut out of thick glass.

  logo.py > logo.sculta        npx -y sculta-3d eval --strict --out logo.glb logo.sculta
"""
import math
from shapely.geometry import LineString, Polygon
from shapely.geometry.polygon import orient
from shapely.ops import unary_union

HALF, THICK, BEVEL, DOME = 11.5, 24.0, 9.4, 8.6  # BEVEL: how far the rounding reaches in from the edge. DOME: how high it is.


def arc(cx, cy, rx, ry, a0, sweep, n=128):
    return [(cx + rx * math.cos(math.radians(a0 + sweep * i / n)), cy + ry * math.sin(math.radians(a0 + sweep * i / n))) for i in range(n + 1)]


def bez(p, n=64):
    out = []
    for i in range(n + 1):
        t = i / n; q = list(p)
        while len(q) > 1:
            q = [((1 - t) * a[0] + t * b[0], (1 - t) * a[1] + t * b[1]) for a, b in zip(q, q[1:])]
        out.append(q[0])
    return out


letters = {
    "g": [arc(50, 50, 50, 50, 0, 360), bez([(4, 124), (12, 166), (88, 166), (97, 116)])],
    "e": [[(138, 50), (232, 50)] + arc(185, 50, 47, 49, 0, -315)],
    "n": [[(268, 2), (268, 100)], [(268, 46)] + bez([(268, 46), (268, -15), (353, -15), (353, 46)]) + [(353, 100)]],
    "t": [[(445, -30), (445, 72)] + bez([(445, 72), (445, 100), (472, 100)]) + [(481, 100)], [(419, 4), (477, 4)]],
    "v": [[(510, 4), (553, 98), (596, 4)]],
}


def ring(line, out, step=1.6):
    """Evenly spaced points of a closed outline, moved [out] along its normal."""
    line = LineString(line.coords)
    n = max(24, round(line.length / step))
    p = [line.interpolate(i / n, normalized=True) for i in range(n)]
    moved = []
    for i in range(n):
        a, b = p[i - 1], p[(i + 1) % n]
        dx, dy = b.x - a.x, b.y - a.y
        k = math.hypot(dx, dy)
        moved.append((p[i].x + out * dy / k - 298, 58 - p[i].y + out * dx / k))
    return "[" + ", ".join(f"({x:.4f}, {y:.4f})" for x, y in moved) + "]"


def orient_ring(r):
    return orient(Polygon(r), 1).exterior


def profile():
    """Height and inset of the rounded edge, from the back of the plate to its front."""
    n = 18
    side = [(THICK / 2 - DOME + DOME * math.sin(a), BEVEL - BEVEL * math.cos(a)) for a in (math.pi / 2 * i / n for i in range(n + 1))]
    return [(-z, d) for z, d in reversed(side)] + side


if __name__ != "__main__":
    letters = {}
else:
    print("# The Gen TV OS wordmark in cut glass. Written by logo.py.\nunits(\"cm\")\nsmooth(40)")
for name, strokes in letters.items():
    shape = unary_union([LineString(s).buffer(HALF, quad_segs=48) for s in strokes])
    for i, p in enumerate(getattr(shape, "geoms", [shape])):
        p = orient(p.buffer(5, quad_segs=24).buffer(-5, quad_segs=24), 1)  # No sharp inner corners.
        body = "loft([" + ", ".join(f"({z:.4f}, {ring(p.exterior, -d)})" for z, d in profile()) + "], exact=true)"
        for h in p.interiors:
            wall = [(-THICK, BEVEL)] + profile() + [(THICK, BEVEL)]
            body += "\n  | cut(loft([" + ", ".join(f"({z:.4f}, {ring(orient_ring(h), d)})" for z, d in wall) + "], exact=true))"
        print(f'{name}{i or ""} = {body}\n  | mat("glass", color=(0.92, 0.99, 1.0), transmission=1.0, roughness=0.0, ior=1.52)')
