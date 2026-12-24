#!/usr/bin/env python3
"""The advertisement for Gen TV OS, 60 seconds: what is where in each of its 3600 pictures.

  film.py words <folder>                                   draws the words (needs pillow)
  film.py frames <from> <to> <step> <width> <samples>      writes the commands for film/render/render.cpp
  film.py parts <count>                                    cuts the work into parts that take equally long, as JSON
  film.py list                                             the shots

Lengths are centimetres: the TV is 163 wide, its feet stand on a black polished floor. Seconds follow the music,
80 beats a minute (film/music.py): it cuts at 9, 15, 19.5, 24, 27.75, 30, 36, 39, 45, 48, 52.5 and 54.75.
Folders come from the environment: RAW (the captured scenes), TRI (the models), WORDS (the words).
"""
import math, os, pathlib, random, sys

HERE = pathlib.Path(__file__).resolve().parent
RAW, TRI, WORDS = (os.environ.get(k, d) for k, d in (("RAW", "raw"), ("TRI", "tri"), ("WORDS", "words")))
FPS, LENGTH = 60, 60.0
LETTERS = ["g", "g1", "e", "n", "t", "v"]
FLOOR = -56.1

LINES = {
    "meet": ("Meet Gen TV OS.", 0.066),
    "home": ("Home.|Made of glass.", 0.054),
    "control": ("Control,|from anywhere.", 0.054),
    "switch": ("Pick up where|you left off.", 0.054),
    "people": ("Everyone gets their own.", 0.062),
    "cinema": ("Gen Cinema", 0.078),
    "films": ("Every film.|One place.", 0.054),
    "keys": ("A few letters.|Found.", 0.054),
    "player": ("The player gets|out of the way.", 0.054),
    "boost": ("Gen Boost.|Fast again.|In one press.", 0.056),
    "end": ("Your TV. All new.", 0.090),
    "credit": ("Films on screen: Sintel, Singularity, Spring, Tears of Steel and others  ©  Blender Foundation, CC BY.", 0.0125),
}


# Movement -----------------------------------------------------------------------------------------

def clamp(x, a=0.0, b=1.0): return min(max(x, a), b)
def mix(a, b, u): return tuple(p + (q - p) * u for p, q in zip(a, b)) if isinstance(a, (tuple, list)) else a + (b - a) * u
def step(a, b, x): x = clamp((x - a) / (b - a)); return x * x * x * (x * (x * 6 - 15) + 10)
def settle(x): return 1 - (1 - clamp(x)) ** 4  # Fast, then a long arrival.
def drift(u): return u * 0.7 + 0.3 * step(0, 1, u)  # Never quite still, never abrupt.


class Out:
    def __init__(self, width, samples):
        self.w, self.h, self.n, self.lines = width, width * 9 // 16, samples, []

    def add(self, *a): self.lines.append(" ".join(f"{x:.6g}" if isinstance(x, float) else str(x) for x in a))

    def begin(self, quality=1.0): self.add("frame", self.w, self.h, max(4, round(self.n * quality)))

    def cam(self, eye, look, fov, roll=0.0, blur=0.0, focus=None):
        self.add("cam", *map(float, eye), *map(float, look), float(fov), float(roll), float(blur), float(focus or math.dist(eye, look)))

    def glass(self, name, at=(0, 0, 0), yaw=0.0, pitch=0.0, roll=0.0, size=100.0, ior=1.5, spread=0.045, tint=(.93, .985, 1.0)):
        self.add("thing", name, 1, *map(float, at), float(yaw), float(pitch), float(roll), float(size), ior, spread, *tint)

    def light(self, x, y, z, w, h, lean, color, k=1.0, soft=0.9):
        if k <= 0.001: return
        a = math.radians(lean); s, c = math.sin(a), math.cos(a)
        self.add("light", float(x), float(y), float(z), w * c, w * s, 0.0, -h * s, h * c, 0.0, *(float(q * k) for q in color), soft)

    def tv(self, picture, at=(0, 0, 0), yaw=0.0, gain=1.0, foot=True):
        for m in ["frame", "back", "neck", "foot"] if foot else ["frame"]:
            self.add("thing", m, 0, *map(float, at), float(yaw), -90.0, 0.0, 100.0, 1.5, 0.0, .8, .84, .9)
        if gain > 0.002 and picture:
            s, c = math.sin(math.radians(yaw)), math.cos(math.radians(yaw))
            self.add("screen", picture, "-", 0, at[0] + s, float(at[1]), at[2] + c, float(yaw), 0.0, 0.0, 160.4, 90.4, float(gain))

    def stage(self, shine=1.0, air=.11):
        self.add("floor", FLOOR, 0.022, shine); self.add("haze", air, -1, 0, 0)


def scene(name, n):
    """Picture [n] of a captured scene, held at its ends."""
    if name not in scene.sizes:
        d = pathlib.Path(RAW) / name
        scene.sizes[name] = len(list(d.glob("*.jpg"))) if d.is_dir() else 0
    count = scene.sizes[name]
    if not count: sys.exit(f"{RAW}/{name} is missing")
    return f"{RAW}/{name}/{clamp(int(round(n)), 0, count - 1):05d}.jpg"


scene.sizes = {}
SIZES = {}


def words(o, key, t, start, end, x=0.5, y=0.5, left=False, gap=0.13, color=(1, 1, 1), grow=0.018):
    """A headline: its words come out of a blur one after another, a light runs over them, and they never quite stop."""
    if t < start or t > end: return
    if not SIZES:
        for l in (pathlib.Path(WORDS) / "sizes.txt").read_text().splitlines():
            k, *v = l.split(); SIZES[k] = [float(q) for q in v]
    text, size = LINES[key]
    k = size * o.h / SIZES["cap"][0]  # Capital letters are [size] of the picture high.
    k *= 1 + grow * (0.6 - (t - start))  # Slowly going away from us.
    rows = text.split("|"); n = 0; space = SIZES["space"][0] * k; pitch = SIZES["cap"][0] * k * 1.72
    leave = 1 - step(end - 0.35, end, t)
    for r, row in enumerate(rows):
        names = [(f"{key}-{r}-{i}", SIZES[f"{key}-{r}-{i}"]) for i in range(len(row.split()))]
        whole = sum(s[2] for _, s in names) * k + space * (len(names) - 1)
        px = x * o.w if left else x * o.w - whole / 2
        py = y * o.h + (r - (len(rows) - 1) / 2) * pitch
        for f, (W, H, wide) in names:
            a = clamp((t - start - n * gap) / 0.95); e = settle(a)
            if a > 0:
                s = clamp((t - start - n * gap - 0.1) / 1.1)
                light = tuple(c * 1.0 for c in color); dim = tuple(c * 0.36 for c in color)
                # Its picture has the word in the middle, with room around for the blur.
                o.add("word", f"{WORDS}/{f}.png", px + wide * k / 2, py + (1 - e) * 0.022 * o.h, k * (1 + 0.05 * (1 - e)), step(0, .7, a) * leave,
                      ((1 - e) * 0.012 + (1 - leave) * 0.008) * o.h, *light, *dim, s * 1.4)
            px += wide * k + space; n += 1


# The coloured light behind the glass ----------------------------------------------------------------
CYAN, BLUE, VIOLET, ROSE, FIRE = (.05, .95, 1.35), (.10, .25, 2.0), (.80, .10, 1.55), (1.9, .12, .55), (2.2, .62, .10)


def aurora(o, t, k=1.0, size=1.0, z=-420.0, lean=18, away=0.0, lines=1.0):
    """Tall, narrow bands of colour that slowly wander behind the glass, with darkness between them.
    [size] 1 suits the logo at its full 6 metres."""
    for i, c in enumerate((CYAN, BLUE, VIOLET, ROSE, FIRE)):
        x = (-430 + i * 215 + 70 * math.sin(t * .55 + i * 1.7) + away * (i - 2)) * size
        o.light(x, 30 * math.sin(t * .4 + i) * size, z, (52 + 16 * math.sin(t * .7 + i * 2.3)) * size, 460 * size, lean + 6 * math.sin(t * .3 + i), c, k * (.95 + .25 * math.sin(t * .9 + i * 1.3)))
        x = (-330 + i * 190 - 110 * math.sin(t * .42 + i * 2.1)) * size  # Fine white lines, which the edges break into rainbows.
        o.light(x, 0, z - 30 * size, 7 * size, 420 * size, -lean * .8 + 9 * math.sin(t * .37 + i * 1.1), (1.5, 1.6, 1.8), k * lines * (.7 + .5 * math.sin(t * .8 + i * 2.9)), .7)


def logo(o, at=(0, 0, 0), yaw=0.0, pitch=0.0, size=100.0, apart=None):
    for i, n in enumerate(LETTERS):
        p, r = (0, 0, 0), (0, 0, 0)
        if apart: p, r = apart(n)
        o.glass(n, tuple(a + b for a, b in zip(at, p)), yaw + r[0], pitch + r[1], r[2], size)


# The shots: (start, end, function(o, time in the shot, 0..1)) ----------------------------------------

def dark_one(o, t, u):
    """0 s. Light finds the edges of something in the dark."""
    o.begin(1.8)
    o.cam(mix((-215, 30, 215), (-130, 40, 240), drift(u)), mix((-128, 10, 0), (-52, 12, 0), drift(u)), 25, -7 + 4 * u, 1.3, 225)
    k = step(.2, 2.6, t)
    logo(o, yaw=-26 + 7 * u, pitch=7)
    aurora(o, t * 1.2 + 1, k * .95, away=-60 * (1 - u))
    o.light(mix(-900, 300, u), 620, 260, 120, 60, 20, (2.4, 2.6, 2.9), k * 1.2)
    o.add("look", .13, step(0, 1.0, t))


def dark_two(o, t, u):
    """3.75 s. Closer, and from the other side."""
    o.begin(1.8)
    o.cam(mix((330, -70, 215), (225, -20, 250), drift(u)), mix((235, 6, 0), (140, 12, 0), drift(u)), 27, 7 - 3 * u, 1.3, 245)
    logo(o, yaw=30 - 8 * u, pitch=-6)
    aurora(o, t * 1.2 + 6, 1.0, away=20 * u)
    o.light(mix(800, -200, u), 640, 240, 140, 60, -20, (2.4, 2.6, 2.9), 1.2)
    o.add("look", .13, 1)


S = 0.19  # The logo as it stands in front of the TV.


def full_logo(o, t, u):
    """6.375 s. The whole name, in front of a TV nobody has seen yet."""
    o.begin(1.3)
    o.cam(mix((0, 3, 205), (0, 3, 232), drift(u)), (0, -1, 0), 26)
    out = 1 - step(2.0, 2.55, t)
    logo(o, (0, 0, 40), yaw=-13 + 11 * drift(u), pitch=3 - 3 * u, size=100 * S)
    aurora(o, t * 1.1 + 11, 1.05 * out, S * 1.1, -60, away=30 * u)
    o.light(mix(-160, 120, u), 150, 100, 60, 14, 10, (2.2, 2.4, 2.7), out)
    o.add("look", .13, 1)


def awake(o, t, u):
    """9 s. The TV wakes behind the glass, and the letters float off."""
    o.begin(1.2 if t < 2 else 1)
    e = step(0, 1, u)
    o.cam(mix((0, 3, 232), (0, 4, 292), e * .8 + u * .2), mix((0, -1, 0), (0, 7.5, 0), e), 26)
    on = settle(t / .8)
    away = {"g": (-1.25, .1), "g1": (-1.2, -.28), "e": (-.55, .5), "n": (.05, -.62), "t": (.72, .55), "v": (1.3, -.1)}

    def apart(n):
        w = clamp((t - .35) / 2.0) ** 2.1; x, y = away[n]
        return (x * 95 * w, y * 95 * w, 175 * w), (x * 46 * w, -y * 60 * w, x * 20 * w)
    if t < 2.35: logo(o, (0, 0, 40), yaw=-2 + 2 * u, size=100 * S, apart=apart)
    o.tv(scene("home", 6 + t * 34), gain=on * 1.0)
    for x, c in ((-330, CYAN), (-120, VIOLET), (150, ROSE), (340, FIRE)): o.light(x + 60 * t, 190 - 40 * t, 330, 40, 160, 24, c, 1.6 * on * (1 - step(1.6, 2.3, t)))  # Seen in the front of the glass only.
    o.light(0, 160, 110, 90, 14, 0, (.9, 1.0, 1.15), on * .7)
    o.stage()
    o.add("look", .06 + .16 * (1 - on), 1)
    words(o, "meet", t, 1.15, 3.2, .5, .105)


def side(name, first, line, speed=60.0, start=.45, right=False):
    """The words stand on one side, the TV on the other and a little turned towards them."""
    def shot(o, t, u):
        o.begin()
        m = -1 if right else 1  # [right]: the words are on the right.
        o.cam(mix((-16 * m, 0, 290), (-23 * m, 2, 304), drift(u)), mix((-22 * m, -2, 0), (-24 * m, -1.5, 0), drift(u)), 28.6, 0, .5, 285)
        o.tv(scene(name, first + t * speed), (18 * m, 0, 0), (-25 + 5 * drift(u)) * m)
        o.light(120 * m, 170, 60, 60, 12, 0, (.9, 1.0, 1.15), .6)
        o.stage(); o.add("look", .055, 1)
        words(o, line, t, start, 99, .708 if right else .052, .46, True)
        if name in ("cinema", "player"): words(o, "credit", t, .1, 99, .052, .955, True, 0, (.42, .43, .46), 0)
    return shot


def front(name, first, a, b, look=((0, 0, 0), (0, 0, 0)), fov=26, line=None, y=.105, blur=0.0, roll=(0, 0), credit=False, speed=60.0, start=.35):
    """Straight on, or from wherever [a] and [b] are."""
    def shot(o, t, u):
        o.begin(1.0 if not blur else 1.3)
        o.cam(mix(a, b, drift(u)), mix(*look, drift(u)), fov, mix(*roll, u), blur)
        o.tv(scene(name, first + t * speed))
        o.light(0, 160, 110, 90, 14, 0, (.9, 1.0, 1.15), .5)
        o.stage(); o.add("look", .055, 1)
        if line: words(o, line, t, start, 99, .5, y)
        if credit: words(o, "credit", t, .1, 99, .5, .965, False, 0, (.42, .43, .46), 0)
    return shot


def capsule(o, t, u):
    """27.75 s. A title in a piece of real glass."""
    o.begin(1.4)
    e = settle(t / 1.5)
    o.cam((0, 2, mix(118, 138, drift(u))), (0, 0, 0), 24)
    o.glass("capsule", (0, 0, 0), mix(-58, -7, e) + 9 * u, mix(18, 3, e) - 3 * u, mix(-7, 0, e))
    o.glass("button", (mix(70, 49, e), mix(-14, 0, e), mix(-40, -3, e)), mix(80, 14, e), mix(-20, 4, e))
    aurora(o, t * 1.5 + 3, .62 * step(0, .5, t), .165, -55, 24, lines=.3)
    o.light(mix(-80, 60, u), 90, 60, 40, 9, 12, (2.2, 2.4, 2.7), 1)
    o.add("look", .12, 1 - .9 * step(2.05, 2.25, t))
    words(o, "cinema", t, .45, 2.25, .5, .497, grow=.01)


def wall(o, t, u):
    """48 s. Everything at once, all of it alive."""
    o.begin()
    e = drift(u) * .55 + settle(u) * .45
    o.cam((mix(-26, 34, u), mix(4, 26, e), mix(178, 560, e)), (mix(0, 6, u), mix(0, 22, e), 0), 34)
    spots = [("player", 110, 0, 0), ("home", 30, -1, 0), ("cinema", 60, 1, 0), ("control", 10, -.5, 1), ("switcher", 20, .5, 1), ("profiles", 20, -1.5, 1), ("boost", 20, 1.5, 1), ("keyboard", 10, -2, 0), ("switcher", 60, 2, 0)]
    for n, first, x, y in spots:
        a = x * 27.0; r = 380.0
        rise = settle((t - .12 * abs(x) - .22 * y) / 1.1)
        o.tv(scene(n, first + t * 60), (r * math.sin(math.radians(a)), y * 100 - 40 * (1 - rise) * (y + abs(x) > 0), r * (1 - math.cos(math.radians(a)))), -a, 1 if y + abs(x) == 0 else rise, foot=y == 0)
    o.stage(); o.add("look", .06, 1 - step(4.05, 4.5, t))


def line_end(o, t, u):
    """52.5 s."""
    o.begin()
    words(o, "end", t, .12, 2.2, .5, .5, gap=.2)
    o.add("look", 0, 1)


def last(o, t, u):
    """54.75 s. The name, alone. Then black."""
    o.begin(1.5)
    o.cam(mix((0, 4, 1330), (0, 4, 1500), settle(u) * .5 + u * .5), (0, -8, 0), 26)
    logo(o, yaw=mix(-24, 5, settle(t / 3.6)), pitch=mix(6, 0, settle(t / 3)))
    aurora(o, t * 1.1 + 20, 1.1 * step(0, .35, t), 1.05, away=70 * (1 - settle(t / 3)))
    o.light(mix(-900, 700, u), 700, 300, 300, 60, 8, (2.2, 2.4, 2.6), 1)
    o.add("look", .13, 1 - step(3.1, 4.05, t))


def black(o, t, u):
    o.begin(); o.add("look", 0, 0)


SHOTS = [
    (0, 3.75, dark_one), (3.75, 6.375, dark_two), (6.375, 9, full_logo),
    (9, 12.375, awake), (12.375, 15, side("home", 130, "home")),
    (15, 17.25, front("control", 0, (42, 16, 84), (34, 15, 92), ((41, 21, 0), (38, 19, 0)), 30, blur=.5, roll=(-2, 0))), (17.25, 19.5, side("control", 135, "control")),
    (19.5, 21.75, front("switcher", 0, (0, 0, 176), (0, 0, 190), fov=26)), (21.75, 24, side("switcher", 90, "switch", right=True)),
    (24, 27.75, front("profiles", 0, (0, 4, 288), (0, 4, 300), ((0, 7.5, 0), (0, 7.5, 0)), line="people")),
    (27.75, 30, capsule),
    (30, 33, front("cinema", 0, (0, 1, 172), (0, 1, 190), fov=26, credit=False)), (33, 36, side("cinema", 180, "films", right=True)),
    (36, 37.5, front("keyboard", 0, (-66, -26, 74), (-52, -20, 80), ((-34, 4, 0), (-27, 6, 0)), 34, blur=.6, roll=(3, 1))), (37.5, 39, side("keyboard", 90, "keys", start=.1)),
    (39, 42.375, front("player", 0, (0, 6, 330), (0, 4, 262), ((0, -7, 0), (0, -3, 0)), credit=True)), (42.375, 45, side("player", 195, "player")),
    (45, 48, side("boost", 10, "boost", start=.2, right=True)),
    (48, 52.5, wall), (52.5, 54.75, line_end), (54.75, 58.875, last), (58.875, 60, black),
]
# Which captured picture stands at the start of which shot, for the sounds of the keys.
HEARD = [("home", 130, 12.375, 15), ("control", 0, 15, 17.25), ("control", 135, 17.25, 19.5), ("switcher", 0, 19.5, 21.75), ("switcher", 90, 21.75, 24), ("profiles", 0, 24, 27.75),
         ("cinema", 0, 30, 33), ("cinema", 180, 33, 36), ("keyboard", 0, 36, 37.5), ("keyboard", 90, 37.5, 39), ("player", 0, 39, 42.375), ("player", 195, 42.375, 45), ("boost", 10, 45, 48)]


def presses():
    keys = {}
    for l in (HERE / "shots.txt").read_text().splitlines():
        if l.startswith("#") or not l.strip(): continue
        p = [q.strip() for q in l.split("|")]
        keys[p[0]] = [(int(k.split(":")[0]), k.split(":")[1]) for k in p[4].split(";") if k]
    for name, first, a, b in HEARD:
        for n, k in keys[name]:
            t = a + (n - first) / 60
            if a <= t < b - .05: yield t, {"O": "ui_select", "B": "ui_back"}.get(k, "ui_select" if k.startswith("go") else "ui_move")


def draw(folder):
    from PIL import Image, ImageDraw, ImageFont
    folder = pathlib.Path(folder); folder.mkdir(exist_ok=True)
    f = ImageFont.truetype(str(HERE.parent / "app/src/main/assets/fonts/inter.ttf"), 420)
    f.set_variation_by_axes([32, 640])
    top, cap = f.getbbox("H", anchor="ls")[1], -f.getbbox("H", anchor="ls")[1]
    sizes = [f"cap {cap}", f"space {f.getlength(' ') * .92}"]
    room = 110
    for key, (text, _) in LINES.items():
        for r, row in enumerate(text.split("|")):
            for i, w in enumerate(row.split()):
                # Letters a little closer together than for reading, as large type wants it.
                pen = 0; places = []
                for j, c in enumerate(w):
                    places.append(pen); pen += f.getlength(w[j:j + 2]) - f.getlength(w[j + 1:j + 2]) - 420 * .016
                wide = pen + 420 * .016
                W, H = int(wide) + 2 * room, cap + 2 * (room + 130)
                p = Image.new("L", (W, H), 0); d = ImageDraw.Draw(p)
                for c, x in zip(w, places): d.text((room + x, (H + cap) / 2), c, 255, f, anchor="ls")
                p.save(folder / f"{key}-{r}-{i}.png"); sizes.append(f"{key}-{r}-{i} {W} {H} {wide}")
    (folder / "sizes.txt").write_text("\n".join(sizes))


def frames(a, b, by, width, samples):
    for m in LETTERS + ["frame", "back", "neck", "foot", "capsule", "button"]: print("mesh", m, f"{TRI}/{m}.tri")
    for n in range(a, b, by):
        t = (n + .5) / FPS
        s = next(s for s in SHOTS if s[0] <= t < s[1])
        o = Out(width, samples); s[2](o, t - s[0], (t - s[0]) / (s[1] - s[0])); o.add("end")
        print("\n".join(o.lines), flush=True)


# How long one picture takes, next to the others.
WEIGHT = {"dark_one": 5.5, "dark_two": 5.5, "full_logo": 4, "awake": 3, "capsule": 3, "wall": 3, "last": 4.5, "line_end": .1, "black": .1}


def parts(count):
    import json
    w = []
    for n in range(int(FPS * LENGTH)):
        t = (n + .5) / FPS
        w.append(WEIGHT.get(next(s for s in SHOTS if s[0] <= t < s[1])[2].__name__, 1.0))
    whole, out, at, done = sum(w), [], 0, 0.0
    for n, x in enumerate(w):
        done += x
        if done >= whole * (len(out) + 1) / count - 1e-6 or n == len(w) - 1: out.append([at, n + 1]); at = n + 1
    global scene
    real, seen = scene, set()
    def scene(name, n): seen.add(name); return "x"
    here = []
    for i, (a, b) in enumerate(out):
        seen.clear()
        for n in range(a, b):
            t = (n + .5) / FPS
            s = next(s for s in SHOTS if s[0] <= t < s[1])
            s[2](Out(3840, 1), t - s[0], (t - s[0]) / (s[1] - s[0]))
        here.append({"part": f"{i:02d}", "from": a, "to": b, "scenes": " ".join(sorted(seen))})
    print(json.dumps(here))


if __name__ == "__main__":
    what = sys.argv[1]
    if what == "words": draw(sys.argv[2])
    elif what == "parts": parts(int(sys.argv[2]))
    elif what == "list":
        for a, b, f in SHOTS: print(f"{a:7.3f} {b:7.3f} {f.__qualname__.split('.')[0]}")
    else: frames(*map(int, sys.argv[2:7]))
