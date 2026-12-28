#!/usr/bin/env python3
"""Turns a 1280 x 720 picture from design/wallpapers/ into a 7680 x 4320 wallpaper.

    tools/upscale.py design/wallpapers/forest.jpg out/forest.jpg

The network (Real-ESRGAN x4plus, BSD-3-Clause) runs twice: the first pass draws detail at 5120 x 2880,
which is reduced to 1920 x 1080, and the second pass draws detail at the final size.
Needs: pip install ncnn numpy pillow realesrgan-ncnn-py (the last one only for the model files).
"""
import glob
import os
import sys
import sysconfig

import ncnn
import numpy as np
from PIL import Image

MODEL = os.environ.get("ESRGAN") or next(iter(glob.glob(sysconfig.get_paths()["purelib"] + "/realesrgan_ncnn_py/models") + glob.glob("esr/realesrgan_ncnn_py/models")))
TILE, PAD = 240, 16

net = ncnn.Net()
net.opt.num_threads = os.cpu_count()
net.opt.use_vulkan_compute = False
net.load_param(MODEL + "/realesrgan-x4plus.param")
net.load_model(MODEL + "/realesrgan-x4plus.bin")


def x4(image):
    a = np.asarray(image, np.float32) / 255
    height, width, _ = a.shape
    out = np.zeros((height * 4, width * 4, 3), np.float32)
    padded = np.pad(a, ((PAD, PAD), (PAD, PAD), (0, 0)), "reflect")
    for y in range(0, height, TILE):
        for x in range(0, width, TILE):
            h, w = min(TILE, height - y), min(TILE, width - x)
            piece = padded[y:y + h + 2 * PAD, x:x + w + 2 * PAD].transpose(2, 0, 1).copy()
            run = net.create_extractor()
            run.input("data", ncnn.Mat(piece).clone())
            _, r = run.extract("output")
            r = np.array(r).transpose(1, 2, 0)
            out[y * 4:(y + h) * 4, x * 4:(x + w) * 4] = r[PAD * 4:(PAD + h) * 4, PAD * 4:(PAD + w) * 4]
    return Image.fromarray((out.clip(0, 1) * 255 + 0.5).astype("uint8"))


source, target = sys.argv[1:]
picture = Image.open(source).convert("RGB")
picture = x4(picture).resize((1920, 1080), Image.LANCZOS)
picture = x4(picture)
assert picture.size == (7680, 4320), picture.size
picture.save(target, quality=95, subsampling=0)
