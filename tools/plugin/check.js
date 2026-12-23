// Used by tools/tour.sh: takes the ways a real plugin takes (web, HTML, hashes, timers) and offers a public test film.
const cheerio = require("cheerio-without-node-native");
const CryptoJS = require("crypto-js");

async function getStreams(tmdbId, mediaType, season, episode) {
  const page = await fetch("https://example.com/", { headers: { "User-Agent": "Mozilla/5.0" } });
  const title = cheerio.load(await page.text())("title").text();
  await new Promise((done) => setTimeout(done, 200));
  let home = "open";
  try { await fetch("http://10.0.2.2:8099/manifest.json"); } catch (e) { home = "closed"; }
  return [{
    name: "Gen Check · " + title,
    title: mediaType + " " + tmdbId + (season ? " " + season + "x" + episode : ""),
    quality: "1080p",
    size: "home " + home + " · " + CryptoJS.MD5("gen").toString().slice(0, 6),
    url: "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8",
  }];
}
module.exports = { getStreams };
