#!/usr/bin/env python3
"""Writes the other models of the film as Sculta scripts: shapes.py glass | tv

  glass   the shapes of Liquid Glass, as real thick glass: a capsule, a round button and a panel
  tv      a thin television on its foot
"""
import math, sys
from shapely.geometry import LineString, Point, box
from shapely.geometry.polygon import orient
from logo import ring


def plate(name, shape, thick, edge, n=12, flat=1.0):
    side = [(thick / 2 - edge + edge * math.sin(a), edge * flat * (1 - math.cos(a))) for a in (math.pi / 2 * i / n for i in range(n + 1))]
    prof = [(-z, d) for z, d in reversed(side)] + side
    rows = ", ".join(f"({z:.4f}, {ring(orient(shape, 1).exterior, -d, 0.5)})" for z, d in prof)
    print(f'{name} = loft([{rows}], exact=true)\n  | move(298, -58, 0)\n  | mat("glass", color=(0.95, 0.99, 1.0), transmission=1.0, roughness=0.0, ior=1.5)')


if sys.argv[1] == "glass":
    print("# Written by shapes.py.\nunits(\"cm\")\nsmooth(40)")
    plate("capsule", LineString([(-24, 0), (24, 0)]).buffer(11, quad_segs=48), 7, 3.49, flat=1.6)
    plate("button", Point(0, 0).buffer(11, quad_segs=64), 7, 3.49, flat=1.6)
    plate("panel", box(-14, -17, 14, 17).buffer(8, quad_segs=48), 7, 3.49, flat=1.6)
else:
    print('''# A thin television, 160 wide. The picture itself is laid on it by the renderer.
units("cm")
smooth(35)
frame = box(163.2, 3.0, 93.4)
  | bevel(vertical, 1.1, segs=6)
  | cut(box(160.6, 1.0, 90.6, at=(0, -1.4, 0)))
  | mat("anodised", color=(0.05, 0.05, 0.06), metallic=1.0, roughness=0.3)
back = box(110, 4.2, 52, at=(0, 3.4, -8))
  | bevel(all, 1.6, segs=4)
  | mat("anodised", color=(0.05, 0.05, 0.06), metallic=1.0, roughness=0.3)
neck = box(16, 2.2, 12, at=(0, 3.0, -50))
  | mat("anodised", color=(0.05, 0.05, 0.06), metallic=1.0, roughness=0.3)
foot = box(62, 24, 1.0, at=(0, 2, -55.6))
  | bevel(vertical, 6, segs=8)
  | bevel(top_rim, 0.35, segs=3)
  | mat("anodised", color=(0.05, 0.05, 0.06), metallic=1.0, roughness=0.3)''')
