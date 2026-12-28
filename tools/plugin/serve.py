#!/usr/bin/env python3
"""Serves the test plugin and a film the way difficult video hosts do (for tools/tour.sh).

/hls/film is an HLS list without an ending in its name, sent as plain text. It is only given to who
looks like a browser, comes from the right page and brings the cookie it was handed on the way.
/dead/film.m3u8 never works.
"""
import http.server, os, re, urllib.request

APPLE = "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/"
os.chdir(os.path.dirname(os.path.abspath(__file__)))


def film():
    text = urllib.request.urlopen(APPLE + "bipbop_16x9_variant.m3u8", timeout=20).read().decode()
    text = re.sub(r'URI="(?!http)', 'URI="' + APPLE, text)
    return re.sub(r"(?m)^(?=[^#\s])(?!http)", APPLE, text).encode()


class Host(http.server.SimpleHTTPRequestHandler):
    def answer(self, code, body=b"", **head):
        print(self.path, code, self.headers.get("User-Agent"), flush=True)
        self.send_response(code)
        for k, v in head.items():
            self.send_header(k.replace("_", "-"), v)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/dead/"):
            return self.answer(403)
        if self.path != "/hls/film":
            return super().do_GET()
        if "Mozilla" not in self.headers.get("User-Agent", "") or self.headers.get("Referer") != "https://films.example/":
            return self.answer(403)
        if "pass=1" not in self.headers.get("Cookie", ""):
            return self.answer(302, Location="/hls/film", Set_Cookie="pass=1; Path=/")
        self.answer(200, film(), Content_Type="text/plain")


if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("0.0.0.0", 8099), Host).serve_forever()
