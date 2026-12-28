"""Turns screen recordings into sheets of frames, to see how one shape becomes the next: frames.py <folder>"""
import glob
import sys

import cv2
import numpy as np

for f in glob.glob(sys.argv[1] + "/*.mp4"):
    v, last, out = cv2.VideoCapture(f), None, []
    while True:
        ok, i = v.read()
        if not ok:
            break
        i = cv2.resize(i, (480, 270))
        # Only frames in which something moved.
        if last is None or np.abs(i.astype(int) - last).mean() > 0.6:
            out.append(i)
            last = i.astype(int)
    if out:
        out = out[:: max(1, len(out) // 32 + (len(out) % 32 > 0))][:32]
        out += [np.zeros_like(out[0])] * (32 - len(out))
        cv2.imwrite(f[:-4] + ".png", np.vstack([np.hstack(out[r:r + 4]) for r in range(0, len(out), 4)]))
