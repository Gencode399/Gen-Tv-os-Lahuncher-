// The renderer of the advertisement: thick glass that splits light, TV screens, a polished floor, words.
//
// Everything that gives light here is smooth (soft boxes and pictures), so no ray is ever thrown at random into
// the dark: pictures come out without noise after a few samples, which is what makes 3600 of them in 4K possible.
//
//   render < frames.txt > raw rgb48le          (the commands are written by film/film.py)
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <functional>
#include <iostream>
#include <map>
#include <memory>
#include <sstream>
#include <string>
#include <thread>
#include <vector>
#define STB_IMAGE_IMPLEMENTATION
#define STBI_ONLY_JPEG
#define STBI_ONLY_PNG
#include "stb_image.h"

struct V {
    float x = 0, y = 0, z = 0;
    V operator+(V o) const { return {x + o.x, y + o.y, z + o.z}; }
    V operator-(V o) const { return {x - o.x, y - o.y, z - o.z}; }
    V operator*(V o) const { return {x * o.x, y * o.y, z * o.z}; }
    V operator*(float k) const { return {x * k, y * k, z * k}; }
    V operator-() const { return {-x, -y, -z}; }
    V &operator+=(V o) { x += o.x, y += o.y, z += o.z; return *this; }
};
static float dot(V a, V b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static V cross(V a, V b) { return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; }
static float len(V a) { return std::sqrt(dot(a, a)); }
static V unit(V a) { return a * (1 / std::max(len(a), 1e-20f)); }
static float clamp(float x, float a, float b) { return x < a ? a : x > b ? b : x; }
static float smooth(float a, float b, float x) { x = clamp((x - a) / (b - a), 0, 1); return x * x * (3 - 2 * x); }
static V mix(V a, V b, float t) { return a * (1 - t) + b * t; }

struct M { V r[3]; V mul(V v) const { return {dot(r[0], v), dot(r[1], v), dot(r[2], v)}; } V back(V v) const { return r[0] * v.x + r[1] * v.y + r[2] * v.z; } };
static M turn(float yaw, float pitch, float roll) { // degrees
    const float k = 3.14159265f / 180; yaw *= k, pitch *= k, roll *= k;
    float cy = cos(yaw), sy = sin(yaw), cp = cos(pitch), sp = sin(pitch), cr = cos(roll), sr = sin(roll);
    M a{{{cy, 0, sy}, {0, 1, 0}, {-sy, 0, cy}}}, b{{{1, 0, 0}, {0, cp, -sp}, {0, sp, cp}}}, c{{{cr, -sr, 0}, {sr, cr, 0}, {0, 0, 1}}};
    auto times = [](const M &p, const M &q) { M o; for (int i = 0; i < 3; i++) o.r[i] = q.back(p.r[i]); return o; };
    return times(a, times(b, c));
}

// Meshes ------------------------------------------------------------------------------------------

struct Tri { V a, e1, e2, n0, n1, n2; };
struct Box { V lo{1e30f, 1e30f, 1e30f}, hi{-1e30f, -1e30f, -1e30f}; void add(V p) { lo = {std::min(lo.x, p.x), std::min(lo.y, p.y), std::min(lo.z, p.z)}; hi = {std::max(hi.x, p.x), std::max(hi.y, p.y), std::max(hi.z, p.z)}; } float area() const { V d = hi - lo; return d.x * d.y + d.y * d.z + d.z * d.x; } };
struct Node { Box b; int first, count; }; // count 0: children at first, first + 1

struct Mesh {
    std::vector<Tri> t;
    std::vector<Node> n;

    void build() {
        n.reserve(t.size() * 2);
        n.push_back({{}, 0, (int)t.size()});
        split(0);
    }
    void split(int at) {
        int from = n[at].first, count = n[at].count;
        Box b, c;
        for (int i = from; i < from + count; i++) { V p = t[i].a; b.add(p); b.add(p + t[i].e1); b.add(p + t[i].e2); c.add(p + (t[i].e1 + t[i].e2) * (1 / 3.f)); }
        n[at].b = b;
        if (count <= 4) return;
        float best = b.area() * count; int axis = -1; float place = 0;
        for (int k = 0; k < 3; k++) {
            float lo = (&c.lo.x)[k], hi = (&c.hi.x)[k];
            if (hi - lo < 1e-6f) continue;
            constexpr int B = 16; Box bb[B]; int bc[B] = {};
            for (int i = from; i < from + count; i++) { V m = t[i].a + (t[i].e1 + t[i].e2) * (1 / 3.f); int s = std::min(B - 1, int(((&m.x)[k] - lo) / (hi - lo) * B)); bc[s]++; bb[s].add(t[i].a); bb[s].add(t[i].a + t[i].e1); bb[s].add(t[i].a + t[i].e2); }
            for (int s = 1; s < B; s++) { Box l, r; int cl = 0, cr = 0; for (int q = 0; q < B; q++) if (bc[q]) { Box &z = q < s ? l : r; z.add(bb[q].lo); z.add(bb[q].hi); (q < s ? cl : cr) += bc[q]; } if (!cl || !cr) continue; float cost = l.area() * cl + r.area() * cr; if (cost < best) best = cost, axis = k, place = lo + (hi - lo) * s / B; }
        }
        if (axis < 0) return;
        auto mid = std::partition(t.begin() + from, t.begin() + from + count, [&](const Tri &q) { V m = q.a + (q.e1 + q.e2) * (1 / 3.f); return (&m.x)[axis] < place; });
        int left = int(mid - t.begin()) - from;
        if (left == 0 || left == count) return;
        int kid = n.size();
        n.push_back({{}, from, left}); n.push_back({{}, from + left, count - left});
        n[at].first = kid, n[at].count = 0;
        split(kid); split(kid + 1);
    }
    bool hit(V o, V d, float &best, V &normal, V &flat) const {
        V inv{1 / d.x, 1 / d.y, 1 / d.z}; int stack[64], top = 0; stack[top++] = 0; bool any = false;
        auto enter = [&](const Box &b) { float a0 = (b.lo.x - o.x) * inv.x, a1 = (b.hi.x - o.x) * inv.x, b0 = (b.lo.y - o.y) * inv.y, b1 = (b.hi.y - o.y) * inv.y, c0 = (b.lo.z - o.z) * inv.z, c1 = (b.hi.z - o.z) * inv.z;
            float lo = std::max({std::min(a0, a1), std::min(b0, b1), std::min(c0, c1), 0.f}), hi = std::min({std::max(a0, a1), std::max(b0, b1), std::max(c0, c1), best}); return lo <= hi ? lo : 1e30f; };
        if (enter(n[0].b) == 1e30f) return false;
        while (top) {
            const Node &q = n[stack[--top]];
            if (q.count) {
                for (int i = q.first; i < q.first + q.count; i++) {
                    // In double: the faces of the letters are fans of very thin triangles, and light must not slip between them.
                    const Tri &w = t[i]; const double dx = d.x, dy = d.y, dz = d.z, ax = w.e1.x, ay = w.e1.y, az = w.e1.z, bx = w.e2.x, by = w.e2.y, bz = w.e2.z;
                    double px = dy * bz - dz * by, py = dz * bx - dx * bz, pz = dx * by - dy * bx, det = ax * px + ay * py + az * pz; if (std::fabs(det) < 1e-16) continue; double k = 1 / det;
                    double sx = (double)o.x - w.a.x, sy = (double)o.y - w.a.y, sz = (double)o.z - w.a.z; float u = (sx * px + sy * py + sz * pz) * k; if (u < -2e-5f || u > 1.00002f) continue;
                    double rx = sy * az - sz * ay, ry = sz * ax - sx * az, rz = sx * ay - sy * ax; float v = (dx * rx + dy * ry + dz * rz) * k; if (v < -2e-5f || u + v > 1.00002f) continue; float h = (bx * rx + by * ry + bz * rz) * k;
                    if (h > 1e-4f && h < best) best = h, normal = w.n0 * (1 - u - v) + w.n1 * u + w.n2 * v, flat = cross(w.e1, w.e2), any = true;
                }
            } else {
                float l = enter(n[q.first].b), r = enter(n[q.first + 1].b); int a = q.first, b = a + 1; if (l > r) std::swap(l, r), std::swap(a, b);
                if (r < 1e30f) stack[top++] = b;
                if (l < 1e30f) stack[top++] = a;
            }
        }
        return any;
    }
};

// Pictures ----------------------------------------------------------------------------------------

static float LIN[256];
struct Picture {
    int w = 0, h = 0, ch = 3;
    std::vector<uint8_t> full;
    struct Level { int w, h; std::vector<float> p; };
    std::vector<Level> small; // [0] is half the size, padded: see PAD
    static constexpr float PAD = 0.25f; // black border around the picture, as a part of its size

    static std::shared_ptr<Picture> load(const std::string &f, bool pyramid) {
        auto o = std::make_shared<Picture>(); int c;
        stbi_uc *d = stbi_load(f.c_str(), &o->w, &o->h, &c, 0);
        if (!d) { fprintf(stderr, "MISSING: %s\n", f.c_str()); exit(2); }
        o->ch = c; o->full.assign(d, d + (size_t)o->w * o->h * c); stbi_image_free(d);
        if (pyramid) o->build();
        return o;
    }
    void build() {
        int px = w * PAD, py = h * PAD; Level a{(w + 2 * px) / 2, (h + 2 * py) / 2, {}}; a.p.assign((size_t)a.w * a.h * 3, 0);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) for (int k = 0; k < 3; k++) { int X = (x + px) / 2, Y = (y + py) / 2; if (X < a.w && Y < a.h) a.p[((size_t)Y * a.w + X) * 3 + k] += LIN[full[((size_t)y * w + x) * ch + k]] * 0.25f; }
        small.push_back(std::move(a));
        while (small.back().w > 12) { const Level &s = small.back(); Level b{s.w / 2, s.h / 2, {}}; b.p.resize((size_t)b.w * b.h * 3); for (int y = 0; y < b.h; y++) for (int x = 0; x < b.w; x++) for (int k = 0; k < 3; k++) { auto g = [&](int X, int Y) { return s.p[((size_t)std::min(Y, s.h - 1) * s.w + std::min(X, s.w - 1)) * 3 + k]; }; b.p[((size_t)y * b.w + x) * 3 + k] = (g(2 * x, 2 * y) + g(2 * x + 1, 2 * y) + g(2 * x, 2 * y + 1) + g(2 * x + 1, 2 * y + 1)) * 0.25f; } small.push_back(std::move(b)); }
    }
    V px(int x, int y) const { const uint8_t *q = &full[((size_t)clamp(y, 0, h - 1) * w + (int)clamp(x, 0, w - 1)) * ch]; return {LIN[q[0]], LIN[q[1]], LIN[q[2]]}; }
    /** Sharp, by its nearest four points. u, v from 0 to 1. */
    V sharp(float u, float v) const { float x = u * w - .5f, y = v * h - .5f; int i = std::floor(x), j = std::floor(y); float a = x - i, b = y - j; return mix(mix(px(i, j), px(i + 1, j), a), mix(px(i, j + 1), px(i + 1, j + 1), a), b); }
    V soft(const Level &l, float u, float v) const { // smooth curve through 16 points, never blocky
        float x = (u + PAD) / (1 + 2 * PAD) * l.w - .5f, y = (v + PAD) / (1 + 2 * PAD) * l.h - .5f; int i = std::floor(x), j = std::floor(y); float a = x - i, b = y - j;
        auto W = [](float t, float *o) { o[0] = (1 - t) * (1 - t) * (1 - t) / 6; o[1] = (3 * t * t * t - 6 * t * t + 4) / 6; o[2] = (-3 * t * t * t + 3 * t * t + 3 * t + 1) / 6; o[3] = t * t * t / 6; };
        float wx[4], wy[4]; W(a, wx); W(b, wy); V s;
        for (int q = 0; q < 4; q++) for (int p = 0; p < 4; p++) { int X = i - 1 + p, Y = j - 1 + q; if (X < 0 || Y < 0 || X >= l.w || Y >= l.h) continue; const float *c = &l.p[((size_t)Y * l.w + X) * 3]; float k = wx[p] * wy[q]; s += V{c[0], c[1], c[2]} * k; }
        return s;
    }
    /** Seen [blur] points wide. */
    V at(float u, float v, float blur) const {
        bool in = u >= 0 && v >= 0 && u <= 1 && v <= 1;
        if (blur <= 1.4f || small.empty()) return in ? sharp(u, v) : V{};
        float l = std::log2(blur) - 1; // level 0 is already half the size
        if (l <= 0) return mix(in ? sharp(u, v) : V{}, soft(small[0], u, v), clamp((blur - 1.4f) / .6f, 0, 1));
        l = std::min(l, small.size() - 1.001f); int i = l; return mix(soft(small[i], u, v), soft(small[i + 1], u, v), l - i);
    }
    float alpha(float u, float v) const { if (u < 0 || v < 0 || u > 1 || v > 1) return 0; auto g = [&](int x, int y) { return full[((size_t)clamp(y, 0, h - 1) * w + (int)clamp(x, 0, w - 1)) * ch] / 255.f; }; float x = u * w - .5f, y = v * h - .5f; int i = std::floor(x), j = std::floor(y); float a = x - i, b = y - j; return (g(i, j) * (1 - a) + g(i + 1, j) * a) * (1 - b) + (g(i, j + 1) * (1 - a) + g(i + 1, j + 1) * a) * b; }
};

// The scene ---------------------------------------------------------------------------------------

struct Thing { const Mesh *mesh; V at; M rot; float size; int kind; float ior, spread; V tint; }; // kind 0 dark metal, 1 glass
struct Screen { std::shared_ptr<Picture> pic, next; float cross; V at; M rot; float w, h, gain, corner; };
struct Light { V at, u, v, color; float soft; };
struct Word { std::shared_ptr<Picture> pic; float x, y, size, alpha, blur; V a, b; float sweep; };

struct Scene {
    int w = 1920, h = 1080, spp = 16;
    V eye{0, 0, 10}, look; float fov = 30, roll = 0, aperture = 0, focus = 10;
    std::vector<Thing> things; std::vector<Screen> screens; std::vector<Light> lights; std::vector<Word> words;
    bool floor = false; float floorY = 0, rough = .02f, shine = 1; float haze = 0; V hazeColor; float bloom = .05f, fade = 1, white = 0;

    static float edge(float a, float s) { a = std::fabs(a); return 1 - smooth(1 - s, 1 + s, a); }
    V light(V o, V d) const {
        V s;
        for (auto &l : lights) { V n = cross(l.u, l.v); float k = dot(n, d); if (std::fabs(k) < 1e-9f) continue; float t = dot(n, l.at - o) / k; if (t <= 0) continue; V p = o + d * t - l.at; float a = dot(p, l.u) / dot(l.u, l.u), b = dot(p, l.v) / dot(l.v, l.v); if (std::fabs(a) > 1 + l.soft || std::fabs(b) > 1 + l.soft) continue; s += l.color * (edge(a, l.soft) * edge(b, l.soft)); }
        return s;
    }
    struct Hit { float t = 1e30f; int what = 0, i = -1; V n, flat; float u, v; }; // what: 1 thing, 2 screen, 3 floor
    Hit nearest(V o, V d, bool glass = true) const {
        Hit h;
        for (size_t i = 0; i < things.size(); i++) { const Thing &q = things[i]; if (!glass && q.kind == 1) continue; V a = q.rot.back(o - q.at) * (1 / q.size), b = q.rot.back(d) * (1 / q.size); float t = h.t; V n, f; if (q.mesh->hit(a, b, t, n, f)) h.t = t, h.what = 1, h.i = i, h.n = unit(q.rot.mul(n)), h.flat = unit(q.rot.mul(f)); }
        for (size_t i = 0; i < screens.size(); i++) { const Screen &q = screens[i]; V a = q.rot.back(o - q.at), b = q.rot.back(d); if (b.z >= -1e-6f || a.z <= 0) continue; float t = -a.z / b.z; if (t >= h.t || t < 1e-4f) continue; float u = (a.x + b.x * t) / q.w + .5f, v = .5f - (a.y + b.y * t) / q.h; if (u < 0 || v < 0 || u > 1 || v > 1) continue; h.t = t, h.what = 2, h.i = i, h.u = u, h.v = v; }
        if (floor && d.y < -1e-6f) { float t = (floorY - o.y) / d.y; if (t > 1e-4f && t < h.t) h.t = t, h.what = 3; }
        return h;
    }
    V show(const Screen &q, float u, float v, float blur) const { V c = q.pic->at(u, v, blur); if (q.next) c = mix(c, q.next->at(u, v, blur), q.cross); return c * q.gain; }
    /** What a dark, slightly dull surface mirrors: screens out of focus and the lights. */
    V mirrored(V o, V d, float dull) const {
        V s = light(o, d);
        for (auto &q : screens) { V a = q.rot.back(o - q.at), b = q.rot.back(d); if (b.z >= -1e-4f || a.z <= 0) continue; float t = -a.z / b.z; float u = (a.x + b.x * t) / q.w + .5f, v = .5f - (a.y + b.y * t) / q.h; if (u < -.25f || v < -.25f || u > 1.25f || v > 1.25f) continue; s += show(q, u, v, std::max(1.f, dull * t / q.w * q.pic->w / std::max(.15f, -b.z))); }
        return s;
    }
    V ground(V p, V d) const {
        V r = d; r.y = -r.y; float c = clamp(-d.y, 0, 1), f = .045f + .955f * std::pow(1 - c, 5.f); V s = mirrored(p, r, rough) * std::min(1.f, f * shine);
        for (auto &q : screens) { V a = q.rot.back(p - q.at); if (a.z <= 0) continue; float dist = std::max(a.z, 0.f) + q.h * .25f; V glow = show(q, clamp(a.x / q.w + .5f, 0, 1), .8f, q.pic->w * .35f); float side = std::max(0.f, std::fabs(a.x) / q.w - .4f); s += glow * (.028f * shine * std::exp(-side * side * 5) * a.z / dist / (1 + dist * dist / (q.h * q.h))); }
        return s;
    }
    V trace(V o, V d, float wave, bool &glass) const {
        V sum, w{1, 1, 1}; glass = false; bool inside = false;
        for (int n = 0; n < 18; n++) {
            Hit h = nearest(o, d);
            if (!h.what) { sum += w * (glass ? light(o, d) : V{}); break; }
            V p = o + d * h.t;
            if (h.what == 2) { sum += w * show(screens[h.i], h.u, h.v, 1); break; }
            if (h.what == 3) { sum += w * ground(p, d); break; }
            const Thing &q = things[h.i];
            if (q.kind == 0) { V m = dot(h.n, d) > 0 ? -h.n : h.n; float c = clamp(-dot(m, d), 0, 1), f = .06f + .94f * std::pow(1 - c, 5.f); V r = d - m * (2 * dot(d, m)); sum += w * (q.tint * .02f + mirrored(p, r, .12f) * (q.tint * f)); break; }
            glass = true;
            bool in = dot(h.flat, d) < 0; V m = in ? h.n : -h.n; if (dot(m, d) > -1e-4f) m = in ? h.flat : -h.flat;
            float c = clamp(-dot(m, d), 0, 1), ior = q.ior + q.spread * ((550 / wave) * (550 / wave) - 1), eta = in ? 1 / ior : ior, k = 1 - eta * eta * (1 - c * c);
            V r = d - m * (2 * dot(d, m));
            if (inside) { V a{1 - q.tint.x, 1 - q.tint.y, 1 - q.tint.z}; float l = h.t / q.size * .02f; w = w * V{std::exp(-a.x * l), std::exp(-a.y * l), std::exp(-a.z * l)}; }
            if (k <= 0) { o = p, d = unit(r); inside = true; continue; }
            float g = std::sqrt(k), rs = (eta * c - g) / (eta * c + g), rp = (c * 1.f - eta * g) / (c + eta * g), f = std::min(1.f, (rs * rs + rp * rp) / 2);
            if (in) sum += w * mirrored(p, unit(r), .004f) * f;
            w = w * (1 - f); d = unit(d * eta + m * (eta * c - g)); o = p; inside = in;
            if (std::max({w.x, w.y, w.z}) < .004f) break;
        }
        return sum;
    }
};

static float hash(uint32_t x) { x ^= x >> 16; x *= 0x7feb352d; x ^= x >> 15; x *= 0x846ca68b; x ^= x >> 16; return (x >> 8) / 16777216.f; }

static void parallel(int n, const std::function<void(int)> &f) {
    std::atomic<int> at{0}; std::vector<std::thread> t;
    for (unsigned i = 0; i < std::max(1u, std::thread::hardware_concurrency()); i++) t.emplace_back([&] { for (int k; (k = at++) < n;) f(k); });
    for (auto &q : t) q.join();
}

static void render(const Scene &s, std::vector<V> &out) {
    out.assign((size_t)s.w * s.h, {});
    std::vector<V> doubt((size_t)s.w * s.h); // how far two halves of the samples disagree, squared
    V f = unit(s.look - s.eye), r = unit(cross(f, V{0, 1, 0})), u = cross(r, f); float cr = cos(s.roll * .0174533f), sr = sin(s.roll * .0174533f); V R = r * cr + u * sr, U = u * cr - r * sr;
    V air = s.hazeColor; // below zero: the colour of the screen, thrown on the room behind it
    if (air.x < 0 && !s.screens.empty()) { air = {}; const auto &l = s.screens[0].pic->small.back(); float n = l.w * l.h * .444f; for (int i = 0; i < l.w * l.h; i++) air += V{l.p[i * 3], l.p[i * 3 + 1], l.p[i * 3 + 2]} * (s.screens[0].gain / n); }
    float half = std::tan(s.fov * .0087266f); // of the height
    bool any = !s.things.empty() || !s.screens.empty();
    if (any) parallel(s.h, [&](int y) {
        for (int x = 0; x < s.w; x++) {
            uint32_t seed = (uint32_t)(y * s.w + x) * 2654435761u; float j = hash(seed), jx = hash(seed + 7), jy = hash(seed + 13);
            V sum, weight, sums[2], weights[2]; int n = s.spp; const int first = std::min(4, n); bool split = false; V plain;
            for (int i = 0; i < n; i++) {
                // Even points over the pixel, the lens and the colours of the rainbow.
                float a = std::fmod(jx + i * .7548777f, 1.f), b = std::fmod(jy + i * .5698403f, 1.f), l = (std::fmod(i * .6180340f + j, 1.f));
                float X = ((x + a) / s.w * 2 - 1) * half * s.w / s.h, Y = (1 - (y + b) / s.h * 2) * half; V d = unit(f + R * X + U * Y), o = s.eye;
                if (s.aperture > 0) { V p = o + d * (s.focus / dot(d, f)); float q = std::sqrt((i + .5f) / n) * s.aperture, w = i * 2.3999632f + j * 6.2831853f; o = o + R * (q * cos(w)) + U * (q * sin(w)); d = unit(p - o); }
                float wave = 410 + 280 * l; bool glass; V c = s.trace(o, d, wave, glass);
                auto g = [&](float m, float k) { float q = (wave - m) / k; return std::exp(-q * q); };
                V e = {g(615, 48) + .12f * g(425, 25), g(545, 44), g(460, 38)};
                sum += c * e; weight += e; sums[i & 1] += c * e; weights[i & 1] += e; plain += c; split |= glass;
                if (i == first - 1 && !split && s.aperture == 0) { bool flat = s.things.empty() && s.screens.size() == 1; if (n <= 8 || flat) { if (n <= first) {} else continue; } }
            }
            V c = split ? V{sum.x / weight.x, sum.y / weight.y, sum.z / weight.z} : plain * (1.f / n);
            if (n > 7) { V a{sums[0].x / weights[0].x - sums[1].x / weights[1].x, sums[0].y / weights[0].y - sums[1].y / weights[1].y, sums[0].z / weights[0].z - sums[1].z / weights[1].z}; if (split) doubt[(size_t)y * s.w + x] = a * a * .25f; }
            if (s.haze > 0) { float X = (x + .5f) / s.w - .5f, Y = (y + .5f) / s.h - .5f; c += air * (s.haze * std::exp(-(X * X * 5 + Y * Y * 9))); }
            out[(size_t)y * s.w + x] = c;
        }
    });
    // Grain: a point may borrow from its neighbours as far as they differ no more than the samples themselves do.
    if (any && s.spp > 7) {
        std::vector<V> far(out.size()), from = out;
        // With an open lens both halves can be wrong in the same way: there, what stands out from its four neighbours counts as grain too.
        if (s.aperture > 0) parallel(s.h - 2, [&](int k) { int y = k + 1; for (int x = 1; x < s.w - 1; x++) { size_t p = (size_t)y * s.w + x; V &d = doubt[p]; if (d.x + d.y + d.z == 0) continue; V r = from[p] - (from[p - 1] + from[p + 1] + from[p - s.w] + from[p + s.w]) * .25f; d = d + r * r * .8f; } });
        parallel(s.h, [&](int y) { for (int x = 0; x < s.w; x++) { V q; for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) q += doubt[(size_t)clamp(y + j, 0, s.h - 1) * s.w + (int)clamp(x + i, 0, s.w - 1)]; far[(size_t)y * s.w + x] = q * (1 / 25.f); } });
        parallel(s.h, [&](int y) { for (int x = 0; x < s.w; x++) {
            const V &d = far[(size_t)y * s.w + x], &c = from[(size_t)y * s.w + x]; if (std::max({d.x, d.y, d.z}) < 3e-6f) continue;
            V q; float t = 0;
            for (int j = -4; j <= 4; j++) for (int i = -4; i <= 4; i++) { int X = x + i, Y = y + j; if (X < 0 || Y < 0 || X >= s.w || Y >= s.h) continue; const V &e = far[(size_t)Y * s.w + X], &f = from[(size_t)Y * s.w + X]; V g = c - f;
                float k = g.x * g.x / (d.x + e.x + 1e-6f) + g.y * g.y / (d.y + e.y + 1e-6f) + g.z * g.z / (d.z + e.z + 1e-6f), w = std::exp(-k * .09f - (i * i + j * j) * .06f); q += f * w; t += w; }
            out[(size_t)y * s.w + x] = q * (1 / t); } });
    }
    // Glow of the lens: the bright parts, spread wide.
    if (any && s.bloom > 0) {
        int W = s.w / 8, H = s.h / 8; std::vector<V> a((size_t)W * H), b;
        parallel(H, [&](int y) { for (int x = 0; x < W; x++) { V q; for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) { V c = out[(size_t)(y * 8 + j) * s.w + x * 8 + i]; q += {std::min(c.x, 6.f), std::min(c.y, 6.f), std::min(c.z, 6.f)}; } a[(size_t)y * W + x] = q * (1 / 64.f); } });
        std::vector<V> all(a.size());
        for (float sigma : {s.w / 480.f, s.w / 160.f, s.w / 60.f}) {
            float k = sigma / 8 * 8; int rad = std::max(1, int(k * 2.5f / 2)); std::vector<float> g(rad + 1); float t = 0; for (int i = 0; i <= rad; i++) g[i] = std::exp(-2.f * i * i / (k * k)), t += i ? 2 * g[i] : g[i]; for (auto &q : g) q /= t;
            b = a; std::vector<V> c(a.size());
            parallel(H, [&](int y) { for (int x = 0; x < W; x++) { V q; for (int i = -rad; i <= rad; i++) q += b[(size_t)y * W + (int)clamp(x + i, 0, W - 1)] * g[std::abs(i)]; c[(size_t)y * W + x] = q; } });
            parallel(H, [&](int y) { for (int x = 0; x < W; x++) { V q; for (int i = -rad; i <= rad; i++) q += c[(size_t)clamp(y + i, 0, H - 1) * W + x] * g[std::abs(i)]; all[(size_t)y * W + x] += q * (1 / 3.f); } });
        }
        parallel(s.h, [&](int y) { for (int x = 0; x < s.w; x++) { float X = (x + .5f) / 8 - .5f, Y = (y + .5f) / 8 - .5f; int i = std::floor(X), j = std::floor(Y); float p = X - i, q = Y - j; auto g = [&](int c, int d) { return all[(size_t)clamp(d, 0, H - 1) * W + (int)clamp(c, 0, W - 1)]; }; V m = mix(mix(g(i, j), g(i + 1, j), p), mix(g(i, j + 1), g(i + 1, j + 1), p), q); V &o = out[(size_t)y * s.w + x]; o = o * (1 - s.bloom * .5f) + m * s.bloom; } });
    }
    for (auto &w : s.words) {
        float W = w.pic->w * w.size, H = w.pic->h * w.size; int y0 = std::max(0.f, w.y - H / 2 - 2), y1 = std::min<float>(s.h, w.y + H / 2 + 2), x0 = std::max(0.f, w.x - W / 2 - 2), x1 = std::min<float>(s.w, w.x + W / 2 + 2);
        if (y1 <= y0) continue;
        parallel(y1 - y0, [&](int k) { int y = y0 + k; for (int x = x0; x < x1; x++) { float a = 0; const int n = w.blur > .5f ? 32 : 9;
            for (int i = 0; i < n; i++) { float dx, dy; if (n == 9) dx = (i % 3 - 1) / 3.f, dy = (i / 3 - 1) / 3.f; else { float q = std::sqrt((i + .5f) / n) * w.blur, t = i * 2.3999632f + hash(y * 7919 + x) * 6.28f; dx = q * cos(t), dy = q * sin(t); } a += w.pic->alpha((x + .5f + dx - w.x) / W + .5f, (y + .5f + dy - w.y) / H + .5f); }
            a = a / n * w.alpha; if (a <= 0) continue; float g = (x + .5f - w.x) / W + .5f; V c = mix(w.a, w.b, smooth(w.sweep - .35f, w.sweep, g)); V &o = out[(size_t)y * s.w + x]; o = mix(o, c, a); } });
    }
}

int main() {
    for (int i = 0; i < 256; i++) { float c = i / 255.f; LIN[i] = c <= .04045f ? c / 12.92f : std::pow((c + .055f) / 1.055f, 2.4f); }
    std::map<std::string, Mesh> meshes; std::map<std::string, std::shared_ptr<Picture>> pics; std::vector<std::string> order; Scene s; std::string text; std::vector<V> out; std::vector<uint16_t> raw; int number = 0;
    auto picture = [&](const std::string &f, bool pyramid) { auto &p = pics[f]; if (!p) { p = Picture::load(f, pyramid); order.push_back(f); size_t keep = 7; while (order.size() > keep) { pics.erase(order.front()); order.erase(order.begin()); } return pics[f]; } return p; };
    while (std::getline(std::cin, text)) {
        std::istringstream i(text); std::string k; i >> k;
        auto v = [&] { V a; i >> a.x >> a.y >> a.z; return a; };
        if (k == "mesh") { std::string name, f; i >> name >> f; FILE *q = fopen(f.c_str(), "rb"); if (!q) { fprintf(stderr, "MISSING: %s\n", f.c_str()); return 2; } Mesh &m = meshes[name]; float b[18]; while (fread(b, 4, 18, q) == 18) { V a{b[0], b[1], b[2]}, c{b[3], b[4], b[5]}, d{b[6], b[7], b[8]}; m.t.push_back({a, c - a, d - a, {b[9], b[10], b[11]}, {b[12], b[13], b[14]}, {b[15], b[16], b[17]}}); } fclose(q); m.build(); }
        else if (k == "frame") { Scene n; i >> n.w >> n.h >> n.spp; s = n; }
        else if (k == "cam") { s.eye = v(); s.look = v(); i >> s.fov >> s.roll >> s.aperture >> s.focus; }
        else if (k == "thing") { Thing t{}; std::string n; float a, b, c; i >> n >> t.kind; t.at = v(); i >> a >> b >> c >> t.size >> t.ior >> t.spread; t.tint = v(); t.rot = turn(a, b, c); t.mesh = &meshes.at(n); s.things.push_back(t); }
        else if (k == "screen") { Screen q{}; std::string f, g; float a, b, c; i >> f >> g >> q.cross; q.at = v(); i >> a >> b >> c >> q.w >> q.h >> q.gain; q.rot = turn(a, b, c); q.pic = picture(f, true); if (g != "-" && q.cross > 0) q.next = picture(g, true); s.screens.push_back(q); }
        else if (k == "light") { Light l; l.at = v(); l.u = v(); l.v = v(); l.color = v(); i >> l.soft; s.lights.push_back(l); }
        else if (k == "floor") { s.floor = true; i >> s.floorY >> s.rough >> s.shine; }
        else if (k == "haze") { i >> s.haze; s.hazeColor = v(); }
        else if (k == "look") i >> s.bloom >> s.fade;
        else if (k == "word") { Word w; std::string f; i >> f >> w.x >> w.y >> w.size >> w.alpha >> w.blur; w.a = v(); w.b = v(); i >> w.sweep; w.pic = picture(f, false); s.words.push_back(w); }
        else if (k == "end") {
            render(s, out); raw.resize(out.size() * 3); number++;
            parallel(s.h, [&](int y) { for (int x = 0; x < s.w; x++) { V c = out[(size_t)y * s.w + x] * s.fade; for (int q = 0; q < 3; q++) { float a = (&c.x)[q]; a = a < .88f ? std::max(a, 0.f) : .88f + .12f * (1 - std::exp(-(a - .88f) / .12f)); a = a <= .0031308f ? a * 12.92f : 1.055f * std::pow(a, 1 / 2.4f) - .055f;
                uint32_t z = (uint32_t)(y * s.w + x) * 3 + q + number * 7919u * 31; float d = (hash(z * 2654435761u) + hash(z * 2246822519u + 1) - 1) / 1023; raw[((size_t)y * s.w + x) * 3 + q] = clamp(a + d, 0, 1) * 65535 + .5f; } } });
            fwrite(raw.data(), 2, raw.size(), stdout); fflush(stdout);
        }
    }
}
