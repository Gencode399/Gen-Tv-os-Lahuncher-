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
    try:
        text = urllib.request.urlopen(r, timeout=20).read().decode()
    except urllib.error.HTTPError as e:
        print("http:", e.code, path, e.read()[:200], flush=True)
        raise
    return json.loads(text) if text.strip() else None


def patient(act, seconds=240):
    end = time.time() + seconds
    while True:
        try:
            r = act()
            if r is not None:
                return r
        except (OSError, ValueError) as e:
            if time.time() > end:
                raise
            print("waiting:", e, flush=True)
        if time.time() > end:
            raise TimeoutError
        time.sleep(3)


def sh(*a):
    print("+", *a, flush=True)
    subprocess.run(a, check=True)


def step(name):
    print("setup", name, flush=True)


def login(server):
    a = call(server, "/Users/AuthenticateByName", {"Username": "gen", "Pw": "gen"})
    return a["AccessToken"], a["User"]["Id"]


def films(server):
    token, user = login(server)
    path = f"/Items?userId={user}" if server == "jellyfin" else f"/Users/{user}/Items?"
    return call(server, path + "&Recursive=true&IncludeItemTypes=Movie&Fields=ProviderIds", token=token)["Items"]


def configure(server):
    step(f"{server}:public")
    patient(lambda: call(server, "/System/Info/Public"))
    # Asking for the first user also initializes the user database; without it the
    # next step answers 404 "no user" (Jellyfin 12 UpdateStartupUser).
    step(f"{server}:first-user")
    patient(lambda: call(server, "/Startup/User"))
    step(f"{server}:configuration")
    call(server, "/Startup/Configuration", {"UICulture": "en-US", "MetadataCountryCode": "US", "PreferredMetadataLanguage": "en"})
    step(f"{server}:user")
    call(server, "/Startup/User", {"Name": "gen", "Password": "gen"})
    if server == "emby":  # In some versions its first user begins without a password.
        step(f"{server}:complete")
        call(server, "/Startup/Complete", {})
        try:
            login(server)
        except urllib.error.HTTPError:
            a = call(server, "/Users/AuthenticateByName", {"Username": "gen", "Pw": ""})
            call(server, f"/Users/{a['User']['Id']}/Password", {"Id": a["User"]["Id"], "CurrentPw": "", "NewPw": "gen"}, a["AccessToken"])
    else:
        step(f"{server}:remote")
        call(server, "/Startup/RemoteAccess", {"EnableRemoteAccess": True, "EnableAutomaticPortMapping": False})
        step(f"{server}:complete")
        call(server, "/Startup/Complete", {})
    step(f"{server}:login")
    token, user = login(server)
    step(f"{server}:library")
    q = urllib.parse.urlencode({"name": "Films", "collectionType": "movies", "refreshLibrary": "true"})
    call(server, "/Library/VirtualFolders?" + q, {"Name": "Films", "CollectionType": "movies", "Paths": ["/media"], "RefreshLibrary": True, "LibraryOptions": {"PathInfos": [{"Path": "/media"}]}}, token)
    return token, user


def items(server, token, user):
    path = f"/Items?userId={user}" if server == "jellyfin" else f"/Users/{user}/Items?"
    return call(server, path + "&Recursive=true&IncludeItemTypes=Movie&Fields=ProviderIds", token=token)["Items"]


def scan(server, token, user):
    polls = [0]

    def look():
        polls[0] += 1
        if polls[0] % 8 == 0:  # The first scan sometimes comes too early.
            try:
                call(server, "/Library/Refresh", {}, token)
            except urllib.error.HTTPError as e:
                # Jellyfin 12's first user is not always an administrator, and a denied
                # rescan must not stop us: the initial scan usually finds the film anyway.
                print("refresh denied:", e.code, "- going on with the initial scan", flush=True)
        try:
            return items(server, token, user) or None
        except urllib.error.HTTPError as e:
            # A 401 with a fresh token needs its reason in the record.
            print("scan:", e.code, e.read()[:200], flush=True)
            raise

    return patient(look, 300)


IMAGES = {"jellyfin": "jellyfin/jellyfin", "emby": "emby/embyserver"}


def start():
    # Long enough: Jellyfin does not remember the place in anything shorter than five minutes.
    sh("docker", "run", "-d", "--name", "jellyfin", "-p", "8096:8096", "-v", "/tmp/media:/media", "jellyfin/jellyfin")
    sh("docker", "exec", "jellyfin", "mkdir", "-p", f"/media/{FILM}")
    sh("docker", "exec", "jellyfin", "/usr/lib/jellyfin-ffmpeg/ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=24", "-f", "lavfi", "-i", "sine=frequency=330",
       "-t", "480", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart", f"/media/{FILM}/{FILM}.mp4")
    sh("docker", "run", "-d", "--name", "emby", "-p", "8097:8096", "-v", "/tmp/media:/media", "emby/embyserver")
    bad = 0
    for s in PORTS:
        found = None
        for attempt in (1, 2):
            try:
                token, user = configure(s)
                if attempt > 1:
                    print(f"RECOVERED: {s} on try {attempt}", flush=True)
                found = ""
                break
            except Exception as e:
                detail = e.read()[:300] if isinstance(e, urllib.error.HTTPError) else ""
                print(f"could not set up {s} (try {attempt})", repr(e), getattr(e, "url", ""), detail, flush=True)
                if attempt == 1:
                    # One clean second try: a busy first boot can leave the wizard half done.
                    sh("docker", "rm", "-f", s)
                    sh("docker", "run", "-d", "--name", s, "-p", f"{PORTS[s]}:8096", "-v", "/tmp/media:/media", IMAGES[s])
                else:
                    subprocess.run(["docker", "logs", "--tail", "60", s])
                    # The MISSING verdict goes to the log only when both tries are done,
                    # so a recovery on the second try cannot fail the walk.
                    print("MISSING: could not set up", s, flush=True)
                    bad = 1
        if found == "":
            # A slow first scan needs waiting, not a fresh container: recreating it
            # wipes the scan's progress. One restart keeps the library and re-triggers
            # the startup scan instead.
            step(f"{s}:scan")
            try:
                found = scan(s, token, user)
            except Exception as e:
                print(f"{s}: first scan window passed", repr(e), flush=True)
                found = None
            if found is None:
                sh("docker", "restart", s)
                try:
                    found = scan(s, token, user)
                except Exception as e:
                    print(f"{s}: second scan window passed", repr(e), flush=True)
                    found = None
        if found:
            print(s, "has", found[0]["Name"], found[0].get("ProviderIds"), flush=True)
        elif not bad:
            subprocess.run(["docker", "logs", "--tail", "60", s])
            print("MISSING: could not set up", s, flush=True)
            bad = 1
    sys.exit(bad)


if __name__ == "__main__":
    what, *rest = sys.argv[1:]
    if what == "start":
        start()
    elif what == "approve":
        token, user = login("jellyfin")
        ok = call("jellyfin", f"/QuickConnect/Authorize?code={rest[0]}&userId={user}", {}, token)
        print("approved:", ok)
        sys.exit(0 if ok else 1)
    elif what == "resume":
        found = films(rest[0])
        if not found:
            print("MISSING:", rest[0], "has no films")
            sys.exit(1)
        data = found[0].get("UserData", {})
        ticks = data.get("PlaybackPositionTicks", 0)
        if ticks:
            print(f"{rest[0]} remembers {ticks // 10_000_000} s")
        else:
            print(f"MISSING: {rest[0]} does not know where the film was left: {data}")
            sys.exit(1)
