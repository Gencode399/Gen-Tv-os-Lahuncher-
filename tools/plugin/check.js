// Used by tools/tour.sh: takes the ways a real plugin takes (web, HTML, hashes, timers) and offers a public test film.
const cheerio = require("cheerio-without-node-native");
const CryptoJS = require("crypto-js");

async function getStreams(tmdbId, mediaType, season, episode) {
  const page = await fetch("https://example.com/", { headers: { "User-Agent": "Mozilla/5.0" } });
  const title = cheerio.load(await page.text())("title").text();
  await new Promise((done) => setTimeout(done, 200));
  let home = "open";
  try { await fetch("http://10.0.2.2:8099/manifest.json"); } catch (e) { home = "closed"; }
  const about = {
    title: mediaType + " " + tmdbId + (season ? " " + season + "x" + episode : ""),
    quality: "1080p",
    size: "home " + home + " · " + CryptoJS.MD5("gen").toString().slice(0, 6),
    type: "hls",
  };
  // As in life: the first host is dead, the second hides its film (see serve.py).
  return [
    { ...about, name: "Gen Check · " + title, url: "http://10.0.2.2:8099/dead/film.m3u8" },
    { ...about, name: "Gen Check · 2", type: "mp4", url: "http://10.0.2.2:8099/hls/film", headers: { Referer: "https://films.example/", "User-Agent": "Mozilla/5.0 (Gen Check)" } },
  ];
}
module.exports = { getStreams };
