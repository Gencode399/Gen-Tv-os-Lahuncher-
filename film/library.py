#!/usr/bin/env python3
"""The films on the screens of the advertisement: open films of the Blender Foundation, as a Stremio-type add-on.

  library.py make <folder>      takes stills and one film from Wikimedia Commons, draws the posters (ffmpeg, pillow)
  library.py serve <folder>     the add-on, on port 8098
"""
import functools, http.server, json, pathlib, re, subprocess, sys, time

C = "https://upload.wikimedia.org/wikipedia/commons/"
WHO = "GenTVOSFilm/1.0 (https://github.com/Gencode399/Gen-Tv-os-Lahuncher-)"
FONT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/fonts/inter.ttf"
# id: name, year, minutes, licence, file, background second, poster second, poster centre 0-1, title colour, genre, story
F = {
    "sintel": ("Sintel", 2010, 15, "CC BY 3.0", "f/f1/Sintel_movie_4K.webm", 290, 272, .5, "#ffd9a0", "Fantasy  Adventure", "A young woman crosses deserts, cities and mountains in search of the one friend she ever had: a small dragon."),
    "singularity": ("Singularity", 2024, 7, "CC BY 4.0", "f/f2/SINGULARITY_-_Blender_Open_Movie-full_movie.webm", 207, 311, .5, "#ffffff", "Science fiction", "At the edge of everything known, light itself begins to bend."),
    "spring": ("Spring", 2019, 8, "CC BY 4.0", "a/a5/Spring_-_Blender_Open_Movie.webm", 379, 227.4, .55, "#ffe2c4", "Fantasy  Family", "A shepherd girl and her dog face ancient spirits to let the cycle of life go on."),
    "tears": ("Tears of Steel", 2012, 12, "CC BY 3.0", "1/10/Tears_of_Steel_in_4k_-_Official_Blender_Foundation_release.webm", 345, 75, .5, "#bfe9ff", "Science fiction  Drama", "A group of warriors and scientists gathers in Amsterdam for one last attempt to save the world from its own machines."),
    "charge": ("Charge", 2022, 4, "CC BY 4.0", "7/7a/Charge_-_Blender_Open_Movie-full_movie.webm", 139.4, 96.6, .5, "#ff8fc4", "Science fiction  Action", "In a cold and dark world, an old man breaks into a battery factory. Something is guarding it."),
    "sprite": ("Sprite Fright", 2021, 10, "CC BY 4.0", "7/76/Sprite_Fright_-_Blender_Open_Movie-full_movie.webm", 167.2, 205.8, .5, "#fff0b8", "Comedy  Horror", "A group of teenagers on a trip through the forest meets the small creatures who live there."),
    "bunny": ("Big Buck Bunny", 2008, 10, "CC BY 3.0", "c/c0/Big_Buck_Bunny_4K.webm", 103.6, 155.4, .47, "#ffffff", "Comedy  Family", "A gentle giant of a rabbit finds out who has been bullying the forest, and makes a plan."),
    "wingit": ("Wing It!", 2023, 4, "CC BY 4.0", "3/38/WING_IT%21_-_Blender_Open_Movie-full_movie.webm", 24.3, 116.6, .5, "#ffe08a", "Comedy  Adventure", "A cat with a plan and a dog with a spaceship. What could go wrong?"),
    "hero": ("Hero", 2018, 4, "CC BY 4.0", "a/a9/HERO_-_Blender_Open_Movie-full_movie.webm", 67.6, 101.4, .5, "#ffd0e6", "Action  Drama", "Between dream and memory, a fighter meets the one opponent who knows every move."),
    "llama": ("Caminandes", 2016, 3, "CC BY 3.0", "a/ab/Caminandes_3_-_Llamigos_-_Blender_Animated_Short.webm", 113.3, 79.6, .5, "#ffffff", "Comedy  Family", "Koro the llama wants one red berry. So does a small penguin."),
    "coffee": ("Coffee Run", 2020, 3, "CC BY 4.0", "3/3f/Coffee_Run_-_Blender_Open_Movie-full_movie.webm", 60, 90, .5, "#ffd7b0", "Drama", "One cup of coffee, and a race through the memories of a whole relationship."),
    "elephants": ("Elephants Dream", 2006, 11, "CC BY 2.5", "a/a2/Elephants_Dream_%282006%29.webm", 40.3, 26.9, .5, "#d8fff6", "Science fiction", "Two men walk through a machine that has no end, and only one of them can see it."),
    "glass": ("Glass Half", 2015, 3, "CC BY 4.0", "0/02/Glass_Half_-_Blender_Open_Movie-full_movie.webm", 60, 90, .5, "#ffffff", "Comedy", "Two art critics, one gallery, and no agreement about anything."),
}
ROWS = [("popular", "Popular", ["sintel", "singularity", "spring", "sprite", "tears", "bunny", "charge", "wingit", "coffee", "elephants"]),
        ("scifi", "Science Fiction", ["charge", "singularity", "tears", "elephants", "sintel", "wingit", "sprite"]),
        ("family", "For Everyone", ["bunny", "spring", "wingit", "coffee", "llama", "sprite", "glass", "sintel"])]
PLAYED, FROM, TO = "singularity", 170, 250  # What the player shows, and the seconds in which every picture can be reached at once.


def run(*a):
    for tries in range(4):
        if subprocess.run(a).returncode == 0:
            return True
        time.sleep(10)
    print("MISSING:", a[-1]); return False


def still(url, at, to):
    run("ffmpeg", "-v", "error", "-y", "-user_agent", WHO, "-ss", str(at), "-i", url, "-frames:v", "1", "-q:v", "2", str(to))


def make(d):
    from PIL import Image, ImageDraw, ImageEnhance, ImageFont, ImageFilter
    d.mkdir(exist_ok=True)
    for key, (name, year, _, _, file, wide, tall, mid, color, *_) in F.items():
        still(C + file, wide, d / f"{key}-wide.jpg"); still(C + file, tall, d / f"{key}-tall.jpg")
        if not (d / f"{key}-tall.jpg").exists() or not (d / f"{key}-wide.jpg").exists():
            continue
        w = Image.open(d / f"{key}-wide.jpg").convert("RGB")
        W, H = w.size  # A 16:9 cut out of the middle, for the whole screen.
        x = max(0, (W - H * 16 / 9) / 2); y = max(0, (H - W * 9 / 16) / 2)
        w.crop((int(x), int(y), int(W - x), int(H - y))).resize((3840, 2160), Image.LANCZOS).save(d / f"{key}.jpg", quality=93)
        p = Image.open(d / f"{key}-tall.jpg").convert("RGB"); W, H = p.size; cut = H * 2 / 3
        x = min(max(0, W * mid - cut / 2), W - cut)
        p = p.crop((int(x), 0, int(x + cut), H)).resize((800, 1200), Image.LANCZOS)
        p = ImageEnhance.Contrast(ImageEnhance.Color(p).enhance(1.15)).enhance(1.06)
        shade = Image.new("L", (1, 1200)); shade.putdata([int(235 * max(0, (i - 640) / 560) ** 1.1) for i in range(1200)])
        p = Image.composite(Image.new("RGB", p.size, "#05070c"), p, shade.resize(p.size))
        g = ImageDraw.Draw(p); words = name.upper().split(); lines = words if len(words) > 1 else [name.upper()]
        if key == "tears": lines = ["TEARS", "OF STEEL"]
        if key == "bunny": lines = ["BIG BUCK", "BUNNY"]
        size = 150
        while True:
            f = ImageFont.truetype(str(FONT), size); f.set_variation_by_axes([32, 820] if len(f.get_variation_axes()) > 1 else [820])
            if max(g.textlength(l, f) for l in lines) < 690: break
            size -= 4
        y = 1130 - len(lines) * size * 1.0
        for l in lines:
            g.text((400, y), l, color, f, anchor="ma"); y += size * 1.0
        p.save(d / f"{key}-poster.jpg", quality=93)
    file = F[PLAYED][4]
    subprocess.run(["curl", "-sfL", "-A", WHO, "-o", str(d / "whole.webm"), C + file])
    run("ffmpeg", "-v", "error", "-y", "-i", str(d / "whole.webm"), "-an", "-r", "24", "-vf", "scale=3840:1608,format=yuv420p", "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-g", "24", "-bf", "0", "-refs", "1",
        "-force_key_frames", f"expr:if(between(t,{FROM},{TO}),1,gte(t,n_forced*4))", "-movflags", "+faststart", str(d / "played.mp4"))
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", str(FROM), "-t", str(TO - FROM), "-i", str(d / "whole.webm"), "-vf", "fps=1,scale=360:-2,drawtext=text='%{pts\\:flt}':fontcolor=yellow:fontsize=22:x=6:y=6:box=1:boxcolor=black,tile=8x10", "-frames:v", "1", str(d / "sheet-played.jpg")])
    (d / "whole.webm").unlink(missing_ok=True)
    for f in d.glob("*-wide.jpg"): f.unlink()
    for f in d.glob("*-tall.jpg"): f.unlink()


def under(d, scene, play):
    """Lays the pictures of the played film under the captured controls, each one exactly where 60 pictures a second need it."""
    from concurrent.futures import ProcessPoolExecutor
    ui = sorted(scene.glob("*.png")); at = [(play + int(p.stem) * 1000 // 60) * 24 // 1000 for p in ui]
    raw = d / "pictures"; raw.mkdir(exist_ok=True)
    run("ffmpeg", "-v", "error", "-y", "-i", str(d / "played.mp4"), "-vf", f"select=between(n\\,{at[0]}\\,{at[-1]})", "-fps_mode", "passthrough", "-start_number", str(at[0]), "-q:v", "1", "-qmin", "1", str(raw / "%05d.jpg"))
    with ProcessPoolExecutor() as e: list(e.map(lay, ui, [raw / f"{n:05d}.jpg" for n in at]))
    print(len(ui), "controls over pictures", at[0], "to", at[-1])


def lay(ui, picture):
    from PIL import Image
    top = Image.open(ui).convert("RGBA"); film = Image.open(picture).convert("RGB")
    h = round(film.height * top.width / film.width)
    if film.width != top.width: film = film.resize((top.width, h), Image.LANCZOS)
    base = Image.new("RGBA", top.size, (0, 0, 0, 255)); base.paste(film, (0, (top.height - h) // 2))
    Image.alpha_composite(base, top).convert("RGB").save(ui.with_suffix(".jpg"), quality=96, subsampling=0); ui.unlink()


HOST = "http://10.0.2.2:8098/"


def meta(k):
    n, year, m, lic, _, _, _, _, _, genre, story = F[k]
    return {"id": "open:" + k, "type": "movie", "name": n, "poster": f"{HOST}{k}-poster.jpg", "background": f"{HOST}{k}.jpg", "description": story, "releaseInfo": f"{year}   {genre}", "runtime": f"{m} min"}


def answer(path):
    if path == "/manifest.json":
        return {"id": "tv.gen.film.open", "version": "1.0.0", "name": "Open Films", "description": "Films anyone may watch and share", "types": ["movie"], "idPrefixes": ["open:"], "resources": ["catalog", "meta", "stream"],
                "catalogs": [{"type": "movie", "id": i, "name": n, **({"extra": [{"name": "search"}]} if i == "popular" else {})} for i, n, _ in ROWS]}
    if m := re.match(r"/catalog/movie/popular/search=(.*)\.json", path):
        q = m[1].lower()
        shown = [k for k in F if k != "hero"]  # Its film has no picture that works as a poster.
        return {"metas": sorted((meta(k) for k in shown if q in F[k][0].lower()), key=lambda m: m["name"].lower().index(q)) + [meta(k) for k in shown if q not in F[k][0].lower() and q in (F[k][-1] + F[k][-2]).lower()]}
    if m := re.match(r"/catalog/movie/(\w+)\.json", path):
        return {"metas": [meta(k) for i, _, l in ROWS if i == m[1] for k in l]}
    if m := re.match(r"/meta/movie/open(?::|%3A)(\w+)\.json", path):
        return {"meta": meta(m[1])}
    if re.match(r"/stream/movie/", path):
        return {"streams": [{"name": "4K", "description": "Original quality", "url": HOST + "played.mp4"}, {"name": "1080p", "description": "Smaller, for slow connections", "url": HOST + "played.mp4"}]}


class Serve(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        a = answer(self.path)
        if a is not None:
            b = json.dumps(a).encode()
            self.send_response(200); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b))); self.end_headers()
            return self.wfile.write(b)
        f = pathlib.Path(self.directory) / self.path.lstrip("/").split("?")[0]
        if not f.is_file():
            return self.send_error(404)
        size = f.stat().st_size; r = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", "")); a, b = (int(r[1]), int(r[2] or size - 1)) if r else (0, size - 1)
        self.send_response(206 if r else 200); self.send_header("Content-Type", self.guess_type(str(f))); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(b - a + 1))
        if r: self.send_header("Content-Range", f"bytes {a}-{b}/{size}")
        self.end_headers()
        with open(f, "rb") as s:
            s.seek(a); left = b - a + 1
            while left > 0 and (x := s.read(min(left, 1 << 18))):
                try: self.wfile.write(x)
                except OSError: return
                left -= len(x)


if __name__ == "__main__":
    folder = pathlib.Path(sys.argv[2])
    if sys.argv[1] == "make": make(folder)
    elif sys.argv[1] == "under": under(folder, pathlib.Path(sys.argv[3]), int(sys.argv[4]))
    else: http.server.ThreadingHTTPServer(("0.0.0.0", 8098), functools.partial(Serve, directory=str(folder))).serve_forever()
