#!/usr/bin/env python3
"""Finds the freely licensed films of Blender Studio, saves them and prints sheets to choose pictures from.

  scout.py <folder> <number of machines> <this machine>
"""
import json, pathlib, subprocess, sys, urllib.parse, urllib.request

WHO = {"User-Agent": "GenTVOSFilm/1.0 (https://github.com/Gencode399/Gen-Tv-os-Lahuncher-)"}
API = "https://commons.wikimedia.org/w/api.php?format=json&"
FILMS = ["Big Buck Bunny", "Sintel", "Tears of Steel", "Elephants Dream", "Cosmos Laundromat", "Spring Blender Open Movie", "Sprite Fright",
         "Charge Blender Open Movie", "Coffee Run Blender", "Agent 327 Operation Barbershop", "Caminandes Llamigos", "Hero Blender Grease Pencil", "Wing It Blender", "Glass Half Blender",
         "Caminandes Gran Dillama", "The Daily Dweebs", "Singularity Blender", "Project Gold Blender", "Big Buck Bunny 4K"]


def get(q):
    return json.load(urllib.request.urlopen(urllib.request.Request(API + urllib.parse.urlencode(q), headers=WHO), timeout=40))


out = pathlib.Path(sys.argv[1]); out.mkdir(exist_ok=True)
for n, film in enumerate(FILMS):
    if n % int(sys.argv[2]) != int(sys.argv[3]):
        continue
    print("==", film)
    r = get({"action": "query", "generator": "search", "gsrnamespace": 6, "gsrsearch": film + " filetype:video", "gsrlimit": 12, "prop": "imageinfo", "iiprop": "url|size|extmetadata"})
    pages = sorted(r.get("query", {}).get("pages", {}).values(), key=lambda p: -p["imageinfo"][0]["width"] * 10**6 - p["imageinfo"][0]["size"] / 1e6)
    word = film.split()[0].lower()
    good = []
    for p in pages:
        i = p["imageinfo"][0]; m = i["extmetadata"]
        print(f"  {p['title']} {i['width']}x{i['height']} {i.get('duration', 0):.0f}s {i['size'] >> 20}MB {m.get('LicenseShortName', {}).get('value')} | {m.get('Artist', {}).get('value', '')[:80]} | {i['url']}")
        if word in p["title"].lower() and i.get("duration", 0) > 40 and "CC BY" in m.get("LicenseShortName", {}).get("value", "") and "trailer" not in p["title"].lower():
            good.append((i["url"], i["duration"]))
    if not good:
        print("MISSING:", film); continue
    url, length = good[0]
    f = out / (film.replace(" ", "-").lower() + ".webm")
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
