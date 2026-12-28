#!/usr/bin/env python3
"""Builds icons, launcher art and interface sounds.

  tools/assets.py <@phosphor-icons/core package folder>      (needs pillow)
"""
import math, pathlib, re, struct, sys, wave
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"

# Same strokes as ui/Wordmark.kt.
WORDMARK = [
    "M50,0 A50,50 0 1 1 49.9,0 Z", "M4,124 C12,166 88,166 97,116",
    "M138,50 L232,50 A47,49 0 1 0 218.2,84.6", "M268,2 L268,100",
    "M268,46 C268,-15 353,-15 353,46 L353,100", "M445,-30 L445,72 Q445,100 472,100 L481,100",
    "M419,4 L477,4", "M510,4 L553,98 L596,4",
]


def vector(name, width, height, body, group=""):
    text = f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{width}dp" android:height="{height}dp"
    android:viewportWidth="{width if group else 256}" android:viewportHeight="{height if group else 256}">
{body}</vector>
'''
    (RES / "drawable").mkdir(parents=True, exist_ok=True)
    (RES / f"drawable/ic_{name}.xml").write_text(text)


def icons(package):
    names = set()
    for p in (ROOT / "app/src/main").rglob("*"):
        if p.suffix in (".kt", ".java"):
            names |= set(re.findall(r"R\.drawable\.ic_(\w+)", p.read_text()))
    for name in sorted(names - {"wordmark"}):
        weight = next((w for w in ("bold", "fill") if name.endswith("_" + w)), "regular")
        svg = (package / f"assets/{weight}/{name.replace('_', '-')}.svg").read_text()
        inner = svg[svg.index(">") + 1:]
        tags = re.findall(r"<(\w+)", inner)
        if set(tags) != {"path"}:
            sys.exit(f"{name}: unsupported shapes {tags}")
        body = "".join(f'    <path android:fillColor="#ffffffff" android:pathData="{d}"/>\n' for d in re.findall(r' d="([^"]+)"', inner))
        vector(name, 48, 48, body)
    paths = "".join(f'''        <path android:pathData="{d}" android:strokeColor="#ffffffff" android:strokeWidth="20"
            android:strokeLineCap="round" android:strokeLineJoin="round"/>\n''' for d in WORDMARK)
    vector("wordmark", 640, 232, f'    <group android:translateX="18" android:translateY="50">\n{paths}    </group>\n', "g")


def art():
    src = Image.open(ROOT / "design/icon-concepts/c-wordmark.png").convert("RGB")
    def save(im, size, path):
        (RES / path).parent.mkdir(parents=True, exist_ok=True)
        im.resize(size, Image.LANCZOS).save(RES / path, quality=92)
    save(src, (432, 432), "drawable-xxxhdpi/icon_full.jpg")
    # Older launchers show the picture as it is, so crop closer to keep the letters readable.
    save(src.crop((155, 155, 875, 875)), (192, 192), "mipmap-xxxhdpi/ic_launcher.png")
    save(src.crop((116, 295, 916, 745)), (640, 360), "drawable-xhdpi/banner.jpg")


def sound(name, seconds, voices, level):
    rate, frames = 44100, []
    n = int(rate * seconds)
    for i in range(n):
        t = i / rate
        v = sum(a * math.sin(2 * math.pi * (f0 * t + (f1 - f0) * t * t / (2 * seconds))) * math.exp(-t * d) for f0, f1, a, d in voices)
        v *= min(1, t / 0.0015) * min(1, (n - i) / (rate * 0.004))
        frames.append(struct.pack("<h", int(max(-1, min(1, v * level)) * 32767)))
    (RES / "raw").mkdir(parents=True, exist_ok=True)
    with wave.open(str(RES / f"raw/{name}.wav"), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"".join(frames))


icons(pathlib.Path(sys.argv[1]))
art()
# (start Hz, end Hz, volume, decay): a dull tick, a glass tap and the same tap falling.
sound("ui_move", 0.05, [(1500, 1100, 0.7, 120), (420, 380, 0.5, 90)], 0.28)
sound("ui_select", 0.16, [(880, 890, 0.6, 32), (1760, 1765, 0.3, 45), (2650, 2640, 0.15, 70)], 0.4)
sound("ui_back", 0.14, [(700, 560, 0.7, 36), (1400, 1150, 0.25, 55)], 0.38)
