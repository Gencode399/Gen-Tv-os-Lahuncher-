#!/usr/bin/env python3
"""Decodes the QR codes printed by `cargo test dump_for_external_decoder -- --nocapture` with OpenCV."""
import sys
import cv2, numpy as np

blocks, seen = [], 0
for line in sys.stdin.read().splitlines():
    if "QR http" in line:
        blocks.append((line[line.index("QR ") + 3:], []))
    elif blocks and line and set(line) <= {"#", "."}:
        blocks[-1][1].append([0 if c == "#" else 255 for c in line])
for text, rows in blocks:
    img = np.pad(np.array(rows, np.uint8), 4, constant_values=255).repeat(8, 0).repeat(8, 1)
    got = cv2.QRCodeDetector().detectAndDecode(img)[0]
    print("ok" if got == text else "WRONG", text)
    seen += got == text
sys.exit(0 if blocks and seen == len(blocks) else "QR check failed")
