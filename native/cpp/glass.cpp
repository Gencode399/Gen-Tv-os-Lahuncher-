#include "glass.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace gen {
namespace {

// Rows are padded with copies of their outermost pixels, so a filter may reach over the edge.
constexpr int PAD = 16;

// [1 4 6 4 1] / 16 over bytes that lie `step` apart: plain enough for the compiler to turn into NEON.
inline void binomial(const uint8_t* __restrict a, const uint8_t* __restrict b, const uint8_t* __restrict c, const uint8_t* __restrict d,
                     const uint8_t* __restrict e, uint8_t* __restrict out, int n) {
    for (int i = 0; i < n; ++i)
        out[i] = static_cast<uint8_t>((a[i] + e[i] + 4 * (b[i] + d[i]) + 6 * c[i] + 8) >> 4);
}

// Bilinear in whole numbers: x and y are 24.8 fixed point and inside the image.
inline uint32_t sample(const Image& s, int x, int y) {
    x = std::clamp(x, 0, (s.w - 1) * 256 - 1);
    y = std::clamp(y, 0, (s.h - 1) * 256 - 1);
    const uint32_t fx = x & 255, fy = y & 255;
    const uint32_t* a = reinterpret_cast<const uint32_t*>(s.at(x >> 8, y >> 8));
    const uint32_t* c = reinterpret_cast<const uint32_t*>(reinterpret_cast<const uint8_t*>(a) + s.stride);
    const auto mix = [](uint32_t p, uint32_t q, uint32_t f) {
        const uint32_t rb = ((p & 0xff00ff) * (256 - f) + (q & 0xff00ff) * f) >> 8 & 0xff00ff;
        const uint32_t ga = ((p >> 8 & 0xff00ff) * (256 - f) + (q >> 8 & 0xff00ff) * f) & 0xff00ff00;
        return rb | ga;
    };
    return mix(mix(a[0], a[1], fx), mix(c[0], c[1], fx), fy);
}

}  // namespace

void blur(Image img, int radius) {
    if (radius < 1 || img.w < 2 || img.h < 2) return;
    const int w = img.w, h = img.h, wide = (w + 2 * PAD) * 4;
    // Variance adds up: passes that reach 1, 2, 4 and 8 pixels far give any softness at the same price each.
    const float want = radius * (radius + 1.f);
    std::vector<uint8_t> work(static_cast<size_t>(wide) * h), row(wide);
    const auto line = [&](int y) { return work.data() + static_cast<size_t>(std::clamp(y, 0, h - 1)) * wide; };
    for (int y = 0; y < h; ++y) std::copy_n(img.at(0, y), w * 4, line(y) + PAD * 4);

    float have = 0;
    for (int step = 1; step <= PAD / 2 && have < want * 0.8f; step *= 2) {
        have += static_cast<float>(step * step);
        const int n = w * 4, s = step * 4;
        for (int y = 0; y < h; ++y) {
            uint32_t* p = reinterpret_cast<uint32_t*>(line(y));
            std::fill_n(p, PAD, p[PAD]);
            std::fill_n(p + PAD + w, PAD, p[PAD + w - 1]);
            const uint8_t* m = line(y) + PAD * 4;
            binomial(m - 2 * s, m - s, m, m + s, m + 2 * s, row.data(), n);
            std::copy_n(row.data(), n, line(y) + PAD * 4);
        }
        // Down the columns, a whole row at a time. Rows that are still needed wait in a ring.
        std::vector<uint8_t> past(static_cast<size_t>(n) * 2 * step);
        const auto before = [&](int y) -> const uint8_t* { return past.data() + static_cast<size_t>(((y % (2 * step)) + 2 * step) % (2 * step)) * n; };
        for (int y = -2 * step; y < 0; ++y) std::copy_n(line(0) + PAD * 4, n, const_cast<uint8_t*>(before(y)));
        for (int y = 0; y < h; ++y) {
            uint8_t* m = line(y) + PAD * 4;
            binomial(before(y - 2 * step), before(y - step), m, line(y + step) + PAD * 4, line(y + 2 * step) + PAD * 4, row.data(), n);
            std::copy_n(m, n, const_cast<uint8_t*>(before(y)));
            std::copy_n(row.data(), n, m);
        }
    }
    for (int y = 0; y < h; ++y) std::copy_n(line(y) + PAD * 4, w * 4, img.at(0, y));
}

void vivid(Image img, float saturation, float brightness) {
    const int s = static_cast<int>(saturation * 256.f), up = static_cast<int>(brightness * 255.f + 0.5f);
    for (int y = 0; y < img.h; ++y) {
        uint8_t* p = img.at(0, y);
        for (int x = 0; x < img.w; ++x, p += 4) {
            const int luma = (p[0] * 54 + p[1] * 183 + p[2] * 19) >> 8;
            for (int c = 0; c < 3; ++c) p[c] = static_cast<uint8_t>(std::clamp(luma + ((p[c] - luma) * s >> 8) + up, 0, 255));
        }
    }
}

void refract(Image src, Image dst, const Lens& g) {
    const float hw = dst.w * 0.5f, hh = dst.h * 0.5f;
    const float radius = std::min(g.radius, std::min(hw, hh));
    const float depth = std::max(1.f, std::min(g.depth, std::min(hw, hh)));
    const float k = 256.f / g.scale;
    // How far each step of the bevel bends: a quarter circle, flat in the middle and vertical at the edge.
    constexpr int STEPS = 256;
    float slope[STEPS + 1];
    for (int i = 0; i <= STEPS; ++i) {
        const float t = static_cast<float>(i) / STEPS;
        slope[i] = (1.f - std::sqrt(1.f - t * t)) * g.refraction;
    }
    const int inside = static_cast<int>(std::ceil(std::max(depth, radius)));
    for (int y = 0; y < dst.h; ++y) {
        uint32_t* o = reinterpret_cast<uint32_t*>(dst.at(0, y));
        const float py = y + 0.5f - hh, qy = std::fabs(py) - hh + radius;
        const int sy = static_cast<int>((g.y + y / g.scale) * 256.f);
        const bool middle = y >= inside && y < dst.h - inside;
        for (int x = 0; x < dst.w; ++x) {
            const int plain = static_cast<int>((g.x + x / g.scale) * 256.f);
            if (middle && x >= inside && x < dst.w - inside) {
                o[x] = sample(src, plain, sy) | 0xff000000u;
                continue;
            }
            const float px = x + 0.5f - hw, qx = std::fabs(px) - hw + radius;
            // Signed distance to the rounded rectangle, negative inside, plus its gradient.
            float d, nx = 0, ny = 0;
            if (qx > 0 && qy > 0) {
                const float len = std::sqrt(qx * qx + qy * qy);
                d = len - radius;
                nx = qx / len;
                ny = qy / len;
            } else if (qx > qy) {
                d = qx - radius;
                nx = 1;
            } else {
                d = qy - radius;
                ny = 1;
            }
            if (d >= 0.5f) {
                o[x] = 0;
                continue;
            }
            const float t = std::clamp(1.f + d / depth, 0.f, 1.f);
            uint32_t c;
            if (t <= 0.f) c = sample(src, plain, sy);
            else {
                const float bend = slope[static_cast<int>(t * STEPS)] * k;
                const float mx = -std::copysign(nx, px) * bend, my = -std::copysign(ny, py) * bend;
                c = sample(src, plain + static_cast<int>(mx), sy + static_cast<int>(my));
                if (g.dispersion > 0.f && t > 0.2f) {
                    const float far = 1.f + g.dispersion * 0.35f, near = 1.f - g.dispersion * 0.35f;
                    const uint32_t red = sample(src, plain + static_cast<int>(mx * far), sy + static_cast<int>(my * far));
                    const uint32_t blue = sample(src, plain + static_cast<int>(mx * near), sy + static_cast<int>(my * near));
                    c = (c & 0xff00ff00u) | (red & 0xffu) | (blue & 0xff0000u);
                }
            }
            c |= 0xff000000u;
            if (d > -0.5f) {
                const uint32_t cover = static_cast<uint32_t>((0.5f - d) * 256.f);
                c = ((c & 0xff00ff) * cover >> 8 & 0xff00ff) | ((c >> 8 & 0xff00ff) * cover & 0xff00ff00);
            }
            o[x] = c;
        }
    }
}

void mesh(Image dst, const uint32_t* argb, int count, uint32_t seed) {
    if (count <= 0) return;
    const float cx[5] = {0.12f, 0.88f, 0.75f, 0.18f, 0.5f};
    const float cy[5] = {0.10f, 0.22f, 0.95f, 0.92f, 0.45f};
    uint32_t rng = seed * 2654435761u + 1u;
    for (int y = 0; y < dst.h; ++y) {
        for (int x = 0; x < dst.w; ++x) {
            const float u = static_cast<float>(x) / dst.w, v = static_cast<float>(y) / dst.h;
            float sum[3] = {0, 0, 0}, total = 0;
            for (int i = 0; i < 5; ++i) {
                const uint32_t c = argb[i % count];
                const float dx = u - cx[i], dy = (v - cy[i]) * 0.7f;
                const float w = 1.f / (0.02f + (dx * dx + dy * dy) * (dx * dx + dy * dy) * 6.f + 0.25f * (dx * dx + dy * dy));
                sum[0] += w * ((c >> 16) & 255);
                sum[1] += w * ((c >> 8) & 255);
                sum[2] += w * (c & 255);
                total += w;
            }
            rng ^= rng << 13;
            rng ^= rng >> 17;
            rng ^= rng << 5;
            const float dither = static_cast<float>(rng & 1023) / 1023.f - 0.5f;
            uint8_t* o = dst.at(x, y);
            for (int i = 0; i < 3; ++i)
                o[i] = static_cast<uint8_t>(std::clamp(sum[i] / total + dither * 1.5f, 0.f, 255.f));
            o[3] = 255;
        }
    }
}

}  // namespace gen
