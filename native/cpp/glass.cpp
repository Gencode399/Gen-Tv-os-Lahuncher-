#include "glass.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace gen {
namespace {

// One box pass from `in` to `out`, transposing so that two calls blur both axes.
void boxTranspose(const uint32_t* in, uint32_t* out, int w, int h, int r) {
    const int div = 2 * r + 1;
    const uint32_t mul = (1u << 16) / div + 1;
    for (int y = 0; y < h; ++y) {
        const uint8_t* row = reinterpret_cast<const uint8_t*>(in + y * w);
        uint32_t sum[4] = {0, 0, 0, 0};
        for (int i = -r; i <= r; ++i) {
            const uint8_t* p = row + 4 * std::clamp(i, 0, w - 1);
            for (int c = 0; c < 4; ++c) sum[c] += p[c];
        }
        for (int x = 0; x < w; ++x) {
            uint8_t* o = reinterpret_cast<uint8_t*>(out + x * h + y);
            const uint8_t* add = row + 4 * std::min(x + r + 1, w - 1);
            const uint8_t* sub = row + 4 * std::max(x - r, 0);
            for (int c = 0; c < 4; ++c) {
                o[c] = static_cast<uint8_t>(std::min(255u, (sum[c] * mul) >> 16));
                sum[c] += add[c] - sub[c];
            }
        }
    }
}

inline void sample(const Image& s, float x, float y, float out[4]) {
    x = std::clamp(x, 0.f, s.w - 1.001f);
    y = std::clamp(y, 0.f, s.h - 1.001f);
    const int xi = static_cast<int>(x), yi = static_cast<int>(y);
    const float fx = x - xi, fy = y - yi;
    const uint8_t* a = s.at(xi, yi);
    const uint8_t* b = s.at(std::min(xi + 1, s.w - 1), yi);
    const uint8_t* c = s.at(xi, std::min(yi + 1, s.h - 1));
    const uint8_t* d = s.at(std::min(xi + 1, s.w - 1), std::min(yi + 1, s.h - 1));
    for (int i = 0; i < 4; ++i) {
        const float top = a[i] + (b[i] - a[i]) * fx;
        const float bottom = c[i] + (d[i] - c[i]) * fx;
        out[i] = top + (bottom - top) * fy;
    }
}

}  // namespace

void blur(Image img, int radius) {
    if (radius < 1 || img.w < 2 || img.h < 2) return;
    const int w = img.w, h = img.h;
    std::vector<uint32_t> a(static_cast<size_t>(w) * h), b(a.size());
    for (int y = 0; y < h; ++y)
        std::copy_n(reinterpret_cast<uint32_t*>(img.at(0, y)), w, a.data() + static_cast<size_t>(y) * w);
    const int r = std::max(1, radius);
    for (int pass = 0; pass < 3; ++pass) {
        boxTranspose(a.data(), b.data(), w, h, r);
        boxTranspose(b.data(), a.data(), h, w, r);
    }
    for (int y = 0; y < h; ++y)
        std::copy_n(a.data() + static_cast<size_t>(y) * w, w, reinterpret_cast<uint32_t*>(img.at(0, y)));
}

void refract(Image src, Image dst, const Lens& g) {
    const float hw = dst.w * 0.5f, hh = dst.h * 0.5f;
    const float radius = std::min(g.radius, std::min(hw, hh));
    const float depth = std::max(1.f, std::min(g.depth, std::min(hw, hh)));
    for (int y = 0; y < dst.h; ++y) {
        for (int x = 0; x < dst.w; ++x) {
            uint8_t* o = dst.at(x, y);
            const float px = x + 0.5f - hw, py = y + 0.5f - hh;
            // Signed distance to the rounded rectangle, negative inside, plus its gradient.
            const float qx = std::fabs(px) - hw + radius, qy = std::fabs(py) - hh + radius;
            float d, nx, ny;
            if (qx > 0 && qy > 0) {
                const float len = std::sqrt(qx * qx + qy * qy);
                d = len - radius;
                nx = qx / len;
                ny = qy / len;
            } else if (qx > qy) {
                d = qx - radius;
                nx = 1;
                ny = 0;
            } else {
                d = qy - radius;
                nx = 0;
                ny = 1;
            }
            if (d >= 0.5f) {
                o[0] = o[1] = o[2] = o[3] = 0;
                continue;
            }
            nx = std::copysign(nx, px);
            ny = std::copysign(ny, py);
            // Height profile of a circular bevel: flat in the middle, vertical at the edge.
            const float t = std::clamp(1.f + d / depth, 0.f, 1.f);
            const float bend = 1.f - std::sqrt(std::max(0.f, 1.f - t * t));
            const float shift = -bend * g.refraction;
            const float sx = g.x + (x + nx * shift) / g.scale, sy = g.y + (y + ny * shift) / g.scale;
            float c[4];
            sample(src, sx, sy, c);
            if (g.dispersion > 0.f && bend > 0.02f) {
                const float k = shift * g.dispersion * 0.35f / g.scale;
                float rc[4], bc[4];
                sample(src, sx + nx * k, sy + ny * k, rc);
                sample(src, sx - nx * k, sy - ny * k, bc);
                c[0] = rc[0];
                c[2] = bc[2];
            }
            const float luma = c[0] * 0.2126f + c[1] * 0.7152f + c[2] * 0.0722f;
            const float cover = std::clamp(0.5f - d, 0.f, 1.f);
            for (int i = 0; i < 3; ++i) {
                const float v = luma + (c[i] - luma) * g.saturation + g.brightness * 255.f;
                o[i] = static_cast<uint8_t>(std::clamp(v, 0.f, 255.f) * cover);
            }
            o[3] = static_cast<uint8_t>(255.f * cover);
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
