#!/usr/bin/env python3
"""Real media servers for the walk through the app (tools/tour.sh), each with one short film.

  home_server.py start             starts Jellyfin (8096) and Emby (8097) in Docker and sets them up
  home_server.py approve <code>    confirms a Quick Connect code, as a phone would
  home_server.py resume <server>   prints where the film was left there
"""
import json, subprocess, sys, time, urllib.error, urllib.parse, urllib.request

WHO = 'MediaBrowser Client="Tour", Device="CI", DeviceId="ci", Version="1"'
FILM = "Big Buck Bunny (2008)"
PORTS = {"jellyfin": 8096, "emby": 8097}


def call(server, path, body=None, token="", method=None):
    url = f"http://127.0.0.1:{PORTS[server]}{path}"
    auth = WHO + (f', Token="{token}"' if token else "")
    head = {"Content-Type": "application/json", "Accept": "application/json", "Authorization" if server == "jellyfin" else "X-Emby-Authorization": auth}
    if token and server == "emby":
        head["X-Emby-Token"] = token
    data = None if body is None else json.dumps(body).encode()
    r = urllib.request.Request(url, data, head, method=method or ("GET" if body is None else "POST"))
    text = urllib.request.urlopen(r, timeout=20).read().decode()
    return json.loads(text) if text.strip() else None


def patient(act, seconds=180):
    end = time.time() + seconds
    while True:
        try:
            r = act()
            if r is not None:
                return r
        except (OSError, ValueError) as e:
            if time.time() > end:
                raise
            print("waiting:", e)
        if time.time() > end:
            raise TimeoutError
        time.sleep(3)


def sh(*a):
    print("+", *a, flush=True)
    subprocess.run(a, check=True)


def login(server):
    a = call(server, "/Users/AuthenticateByName", {"Username": "gen", "Pw": "gen"})
    return a["AccessToken"], a["User"]["Id"]


def films(server):
    token, user = login(server)
    path = f"/Items?userId={user}" if server == "jellyfin" else f"/Users/{user}/Items?"
    return call(server, path + "&Recursive=true&IncludeItemTypes=Movie&Fields=ProviderIds", token=token)["Items"]


def setup(server):
    patient(lambda: call(server, "/System/Info/Public"))
    patient(lambda: call(server, "/Startup/User"))
    call(server, "/Startup/Configuration", {"UICulture": "en-US", "MetadataCountryCode": "US", "PreferredMetadataLanguage": "en"})
    call(server, "/Startup/User", {"Name": "gen", "Password": "gen"})
    if server == "emby":  # In some versions its first user begins without a password.
        call(server, "/Startup/Complete", {})
        try:
            login(server)
        except urllib.error.HTTPError:
            a = call(server, "/Users/AuthenticateByName", {"Username": "gen", "Pw": ""})
            call(server, f"/Users/{a['User']['Id']}/Password", {"Id": a["User"]["Id"], "CurrentPw": "", "NewPw": "gen"}, a["AccessToken"])
    else:
        call(server, "/Startup/RemoteAccess", {"EnableRemoteAccess": True, "EnableAutomaticPortMapping": False})
        call(server, "/Startup/Complete", {})
    token, _ = login(server)
    q = urllib.parse.urlencode({"name": "Films", "collectionType": "movies", "refreshLibrary": "true"})
    call(server, "/Library/VirtualFolders?" + q, {"Name": "Films", "CollectionType": "movies", "Paths": ["/media"], "RefreshLibrary": True, "LibraryOptions": {"PathInfos": [{"Path": "/media"}]}}, token)
    tries = [0]

    def look():
        tries[0] += 1
        if tries[0] % 8 == 0:  # The first scan sometimes comes too early.
            call(server, "/Library/Refresh", {}, token)
        return films(server) or None

    found = patient(look)
    print(server, "has", found[0]["Name"], found[0].get("ProviderIds"))


def start():
    # Long enough: Jellyfin does not remember the place in anything shorter than five minutes.
    sh("docker", "run", "-d", "--name", "jellyfin", "-p", "8096:8096", "-v", "/tmp/media:/media", "jellyfin/jellyfin")
    sh("docker", "exec", "jellyfin", "mkdir", "-p", f"/media/{FILM}")
    sh("docker", "exec", "jellyfin", "/usr/lib/jellyfin-ffmpeg/ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=24", "-f", "lavfi", "-i", "sine=frequency=330",
       "-t", "480", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart", f"/media/{FILM}/{FILM}.mp4")
    sh("docker", "run", "-d", "--name", "emby", "-p", "8097:8096", "-v", "/tmp/media:/media", "emby/embyserver")
    bad = 0
    for s in PORTS:
        try:
            setup(s)
        except Exception as e:
            detail = e.read()[:300] if isinstance(e, urllib.error.HTTPError) else ""
            print("MISSING: could not set up", s, repr(e), getattr(e, "url", ""), detail)
            bad = 1
    sys.exit(bad)


if __name__ == "__main__":
    what, *rest = sys.argv[1:]
    if what == "start":
        start()
    elif what == "approve":
        token, user = login("jellyfin")
        print("approved:", call("jellyfin", f"/QuickConnect/Authorize?code={rest[0]}&userId={user}", {}, token))
    elif what == "resume":
        data = films(rest[0])[0].get("UserData", {})
        ticks = data.get("PlaybackPositionTicks", 0)
        print(f"{rest[0]} remembers {ticks // 10_000_000} s" if ticks else f"MISSING: {rest[0]} does not know where the film was left: {data}")
