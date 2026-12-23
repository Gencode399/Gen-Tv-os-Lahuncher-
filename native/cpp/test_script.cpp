// Host test for the plugin room. Needs the QuickJS sources, see CMakeLists.txt; run from native/cpp:
// cc -c -D_GNU_SOURCE $QJS/{quickjs,dtoa,libregexp,libunicode}.c && c++ -std=c++17 -I$QJS test_script.cpp script.cpp *.o
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <deque>
#include <fstream>
#include <sstream>

#include "script.h"

#define CHECK(x) \
    if (!(x)) { std::fprintf(stderr, "FAILED %s:%d %s\n", __FILE__, __LINE__, #x); std::exit(1); }

namespace {

std::string file(const std::string& name) {
    std::ifstream f("../../app/src/main/assets/js/" + name);
    std::stringstream s;
    s << f.rdbuf();
    return s.str();
}

std::string field(const std::string& json, const std::string& key) {
    const size_t at = json.find("\"" + key + "\":");
    if (at == std::string::npos) return "";
    size_t from = at + key.size() + 3, to = json.find_first_of(",}", from);
    return json.substr(from, to - from);
}

// Answers every request with a small page; timers follow once the network is quiet.
struct Host : gen::ScriptHost {
    std::deque<std::string> answers, timers;
    std::string log;
    std::chrono::steady_clock::time_point end = std::chrono::steady_clock::now() + std::chrono::seconds(1);
    void send(const std::string& m) override {
        const std::string kind = field(m, "kind"), id = field(m, "id");
        if (kind == "\"log\"") log += field(m, "text") + "\n";
        if (kind == "\"timer\"") timers.push_back("{\"id\":" + id + "}");
        if (kind == "\"fetch\"") {
            log += m + "\n";
            if (m.find("/broken") != std::string::npos) answers.push_back("{\"id\":" + id + ",\"error\":\"no route\"}");
            else if (m.find("/api") != std::string::npos)
                answers.push_back("{\"id\":" + id + ",\"status\":200,\"url\":\"https://a.test/api\",\"headers\":[[\"Content-Type\",\"application/json\"],[\"Set-Cookie\",\"a=1\"]],\"text\":\"{\\\"title\\\":\\\"Çağ 🎬\\\",\\\"n\\\":3}\"}");
            else
                answers.push_back("{\"id\":" + id + ",\"status\":200,\"url\":\"https://a.test/\",\"headers\":[],\"text\":\"<ul class=list><li data-q=1080p><a href='/v/1.mp4'>Bir</a><li data-q=720p><a href='/v/2.mp4'>İki &amp; Üç</a></ul>\"}");
        }
    }
    bool next(std::string& a) override {
        if (answers.empty()) answers.swap(timers);
        if (answers.empty()) return false;
        a = answers.front();
        answers.pop_front();
        return true;
    }
    std::string load(const std::string& m) override { return file(m + ".js"); }
    bool stopped() override { return std::chrono::steady_clock::now() > end; }
};

gen::ScriptResult go(const std::string& code, Host& h, size_t memory = 48u << 20) {
    static const std::string prelude = file("gen.js");
    return gen::run(prelude, code, R"({"scraper":"test","tmdbId":"550","type":"tv","season":1,"episode":2,"settings":{"q":"4K"}})", h, memory);
}

void expect(const char* what, const std::string& code, const std::string& want) {
    Host h;
    const auto r = go("module.exports.getStreams = async function (id, type, season, episode) {\n" + code + "\n};", h);
    if (r.value != want || !r.error.empty()) {
        std::fprintf(stderr, "FAILED %s\n  got  %s\n  want %s\n  error %s\n  log %s\n", what, r.value.c_str(), want.c_str(), r.error.c_str(), h.log.c_str());
        std::exit(1);
    }
}

}  // namespace

int main() {
    expect("arguments", "return [id, type, season, episode, SCRAPER_SETTINGS.q, SCRAPER_ID];", R"(["550","tv",1,2,"4K","test"])");
    expect("cheerio", R"(
        const cheerio = require('cheerio-without-node-native');
        const html = await (await fetch('https://a.test/')).text();
        const $ = cheerio.load(html), out = [];
        $('ul.list li').each((i, el) => { const a = $(el).find('a'); out.push({ name: a.text().trim(), url: new URL(a.attr('href'), 'https://a.test/x/y').href, quality: $(el).attr('data-q') }); });
        out.push($('li:contains("Bir")').length, $('li').map((i, e) => $(e).attr('data-q')).get().join());
        return out;)",
        R"([{"name":"Bir","url":"https://a.test/v/1.mp4","quality":"1080p"},{"name":"İki & Üç","url":"https://a.test/v/2.mp4","quality":"720p"},1,"1080p,720p"])");
    expect("json and headers", R"(
        const r = await fetch('https://a.test/api?x=1', { method: 'POST', headers: { 'X-A': 1 }, body: new URLSearchParams({ a: 'b c', d: 'ü' }) });
        const j = await r.json();
        return [r.ok, r.headers.get('content-type'), j.title, j.n, (await (await fetch('https://a.test/api')).arrayBuffer()).byteLength, r.headers.getSetCookie()[0]];)",
        R"([true,"application/json","Çağ 🎬",3,28,"a=1"])");
    expect("axios", "const a = require('axios'); const r = await a.get('https://a.test/api', { params: { q: 'x y' }, timeout: 500 }); return [r.status, r.data.n];", "[200,3]");
    expect("crypto", R"(
        const C = require('crypto-js');
        const key = C.enc.Utf8.parse('0123456789abcdef'), iv = C.enc.Hex.parse('000102030405060708090a0b0c0d0e0f');
        const e = C.AES.encrypt('Merhaba dünya', key, { iv, mode: C.mode.CBC, padding: C.pad.Pkcs7 }).toString();
        return [C.MD5('gen').toString(), C.AES.decrypt(e, key, { iv }).toString(C.enc.Utf8), C.HmacSHA256('a', 'b').toString().slice(0, 8), CryptoJS === C, C.AES.decrypt(C.AES.encrypt('x', 'pw').toString(), 'pw').toString(C.enc.Utf8), require('crypto-js/md5') === C.MD5];)",
        R"(["daffed346e29c5654f54133d1fc65ccb","Merhaba dünya","cb448b44",true,"x",true])");
    expect("text", "return [atob('w7w='), btoa('\\u00fc'), new TextDecoder().decode(new TextEncoder().encode('ağ😀')), escape('ü'), encodeURIComponent('ş')];", "[\"\u00c3\u00bc\",\"/A==\",\"ağ😀\",\"%FC\",\"%C5%9F\"]");
    expect("urls", R"(
        const u = new URL('../b/./c?x=1&y=a%20b#h', 'https://User.Example:443/a/d/e');
        u.searchParams.set('x', '2 3');
        return [u.href, u.origin, u.host, u.searchParams.get('y'), new URL('//cdn.test:8080/p', 'http://x.y').host, URL.canParse('nope'), [...new URLSearchParams('a=1&a=2&b')].length];)",
        R"(["https://user.example/a/b/c?x=2+3&y=a+b#h","https://user.example","user.example","a b","cdn.test:8080",false,3])");
    expect("time", R"(
        const order = [];
        await new Promise(r => { const t = setInterval(() => { order.push('i'); if (order.length > 2) { clearInterval(t); r(); } }, 5); });
        clearTimeout(setTimeout(() => order.push('never'), 1));
        await Promise.race([new Promise(r => setTimeout(r, 1)), new Promise(() => {})]);
        return order;)", R"(["i","i","i"])");
    expect("lost network", "try { await fetch('https://a.test/broken'); } catch (e) { return [e.name, e.message]; }", R"(["TypeError","Network request failed: no route"])");
    expect("streams object", "return { streams: [{ url: 'x' }] };", R"([{"url":"x"}])");

    Host a;
    auto r = go("exports.getStreams = () => { throw new Error('kaput'); }", a);
    CHECK(r.value == "[]" && r.error.find("kaput") != std::string::npos);
    Host b;
    CHECK(!go("this is not javascript", b).error.empty());
    Host c;
    CHECK(go("var getStreams = function () { return [1]; }; globalThis.getStreams = getStreams;", c).value == "[1]");
    Host d;
    r = go("exports.getStreams = () => { while (true) {} }", d);
    CHECK(r.value.empty() || r.value == "[]");                   // endless loops are cut off
    CHECK(!r.error.empty());
    Host e;
    r = go("exports.getStreams = () => { const a = []; while (true) a.push('x'.repeat(1e5) + a.length); }", e, 16u << 20);
    CHECK(!r.error.empty());                                     // so is greed
    Host f;
    CHECK(go("exports.getStreams = () => new Promise(() => {})", f).error == "the script never answered");
    Host g;
    CHECK(go("function f() { return f() + 1; } exports.getStreams = () => f();", g).error.find("RangeError") != std::string::npos);

    const auto t = std::chrono::steady_clock::now();
    for (int i = 0; i < 10; ++i) {
        Host h;
        go("require('cheerio').load('<p>a').html(); exports.getStreams = () => [];", h);
    }
    std::printf("script: ok, a room with cheerio takes %.1f ms\n", std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t).count() / 10);
}
