#!/usr/bin/env python3
"""Finds the freely licensed films of Blender Studio, saves them and prints sheets to choose pictures from.

  scout.py <folder> <number of machines> <this machine>
"""
import json, pathlib, subprocess, sys, time, urllib.parse, urllib.request

WHO = {"User-Agent": "GenTVOSFilm/1.0 (https://github.com/Gencode399/Gen-Tv-os-Lahuncher-)"}
API = "https://commons.wikimedia.org/w/api.php?format=json&"
# What to look for, and a word that has to be in the name of the file.
FILMS = {
    "big-buck-bunny": (["Big Buck Bunny 4K", "Big Buck Bunny"], "bunny"),
    "cosmos-laundromat": (["Cosmos Laundromat First Cycle", "Cosmos Laundromat"], "cosmos"),
    "spring": (["Spring Blender Open Movie full movie", "Spring Blender animated short"], "spring"),
    "sprite-fright": (["Sprite Fright Blender Open Movie full movie", "Sprite Fright"], "sprite"),
    "charge": (["CHARGE Blender Open Movie full movie", "Charge Blender Studio"], "charge"),
    "agent-327": (["Agent 327 Operation Barbershop", "Agent 327 Blender"], "327"),
    "caminandes": (["Caminandes 3 Llamigos", "Caminandes"], "caminandes"),
    "elephants-dream": (["Elephants Dream 1080p", "Elephants Dream"], "elephant"),
    "hero": (["HERO Blender Open Movie full movie", "Hero Blender Grease Pencil"], "hero"),
    "wing-it": (["WING IT Blender Open Movie full movie", "Wing It Blender Studio"], "wing"),
    "daily-dweebs": (["The Daily Dweebs Blender"], "dweebs"),
    "project-gold": (["Project Gold Blender Studio", "Gold Blender Open Movie full movie"], "gold"),
}


def search(words):
    for tries in range(4):
        for kind in (" filetype:video", " filemime:webm", ""):
            try:
                r = get({"action": "query", "generator": "search", "gsrnamespace": 6, "gsrsearch": words + kind, "gsrlimit": 20, "prop": "imageinfo", "iiprop": "url|size|extmetadata"})
            except OSError as e:
                print("  ", words + kind, e); time.sleep(15); continue
            pages = [p for p in r.get("query", {}).get("pages", {}).values() if p["imageinfo"][0].get("duration", 0) > 40]
            if pages:
                return pages
            print("  nothing for", words + kind, str(r)[:200])
            time.sleep(5)
    return []


def get(q):
    return json.load(urllib.request.urlopen(urllib.request.Request(API + urllib.parse.urlencode(q), headers=WHO), timeout=40))


out = pathlib.Path(sys.argv[1]); out.mkdir(exist_ok=True)
for n, (film, (asks, word)) in enumerate(FILMS.items()):
    if n % int(sys.argv[2]) != int(sys.argv[3]):
        continue
    print("==", film)
    pages = []
    for words in asks:
        pages = [p for p in search(words) if word in p["title"].lower()]
        if pages:
            break
    pages.sort(key=lambda p: -p["imageinfo"][0]["width"] * 10**6 - p["imageinfo"][0]["size"] / 1e6)
    good = []
    for p in pages:
        i = p["imageinfo"][0]; m = i["extmetadata"]
        print(f"  {p['title']} {i['width']}x{i['height']} {i.get('duration', 0):.0f}s {i['size'] >> 20}MB {m.get('LicenseShortName', {}).get('value')} | {m.get('Artist', {}).get('value', '')[:80]} | {i['url']}")
        if word in p["title"].lower() and i.get("duration", 0) > 40 and "CC BY" in m.get("LicenseShortName", {}).get("value", "") and "trailer" not in p["title"].lower():
            good.append((i["url"], i["duration"]))
    if not good:
        print("MISSING:", film); continue
    url, length = good[0]
    f = out / (film + ".webm")
    try:
        urllib.request.install_opener(urllib.request.build_opener())
        with urllib.request.urlopen(urllib.request.Request(url, headers=WHO), timeout=60) as s, open(f, "wb") as d:
            while b := s.read(1 << 20):
                d.write(b)
    except OSError as e:
        print("MISSING:", url, e); continue
    step = length / 49
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(f), "-vf", f"fps=1/{step},scale=400:-2,drawtext=text='%{{pts\\:hms}}':fontcolor=yellow:fontsize=22:x=6:y=6:box=1:boxcolor=black,tile=7x7", "-frames:v", "1", "-q:v", "4", str(out / (f.stem + ".jpg"))])
    print("GOT", f.name, url, f"{length:.0f}s", f.stat().st_size >> 20, "MB")
