#include <algorithm>
#include <cmath>

#include "glass.h"

namespace gen {
namespace {

// One channel of the crystal texture, repeated in both directions and smoothed between pixels.
inline float crystal(const Image& s, float x, float y, int c) {
    const float fx0 = std::floor(x), fy0 = std::floor(y);
    const float fx = x - fx0, fy = y - fy0;
    const auto wrap = [](int v, int n) { return ((v % n) + n) % n; };
    const int x0 = wrap(static_cast<int>(fx0), s.w), y0 = wrap(static_cast<int>(fy0), s.h);
    const int x1 = x0 + 1 == s.w ? 0 : x0 + 1, y1 = y0 + 1 == s.h ? 0 : y0 + 1;
    const float top = s.at(x0, y0)[c] + (s.at(x1, y0)[c] - s.at(x0, y0)[c]) * fx;
    const float low = s.at(x0, y1)[c] + (s.at(x1, y1)[c] - s.at(x0, y1)[c]) * fx;
    return (top + (low - top) * fy) / 255.f;
}

}  // namespace

// The same ice as in the GPU shader (ShaderLens.FROST), as a layer to lay over the glass. The CPU
// path cannot bend the picture through every crystal, so only the milky ice and its light remain.
void frost(Image ice, Image dst, const Ice& g) {
    const float hw = dst.w * 0.5f, hh = dst.h * 0.5f;
    const float radius = std::min(g.radius, std::min(hw, hh));
    const float reach = std::max(1.f, (14.f + 110.f * g.amount) * g.unit);
    const float some = std::min(1.f, g.amount * 3.f);
    for (int y = 0; y < dst.h; ++y) {
        for (int x = 0; x < dst.w; ++x) {
            uint8_t* o = dst.at(x, y);
            const float qx = std::fabs(x + 0.5f - hw) - hw + radius, qy = std::fabs(y + 0.5f - hh) - hh + radius;
            const float d = std::min(std::max(qx, qy), 0.f) + std::hypot(std::max(qx, 0.f), std::max(qy, 0.f)) - radius;
            const float cover = std::clamp(0.5f - d, 0.f, 1.f);
            o[0] = o[1] = o[2] = o[3] = 0;
            if (cover <= 0.f || g.amount <= 0.f) continue;

            const float ax = (x + g.x) * g.scale, ay = (y + g.y) * g.scale;
            const float px = ax * 0.927f + ay * 0.375f, py = ay * 0.927f - ax * 0.375f;
            const float clouds = crystal(ice, px * 0.37f, py * 0.37f, 2);
            const float want = std::clamp(
                std::exp(std::min(d, 0.f) / reach) * (0.45f + 0.75f * clouds) * some +
                    g.amount * g.amount * (0.55f + 0.6f * clouds) - 0.03f, 0.f, 1.f);
            const float when = crystal(ice, px, py, 0), thick = crystal(ice, px, py, 1);
            float grown = std::clamp((want - when) / 0.1f + 0.5f, 0.f, 1.f);
            grown = grown * grown * (3.f - 2.f * grown) * std::min(1.f, want * 20.f);
            float light = 0.f;
            if (grown > 0.01f) {
                const float gx = (crystal(ice, px + 1.3f, py, 1) - thick) * 3.7f - (crystal(ice, px + 1.3f, py, 0) - when) * 2.2f;
                const float gy = (crystal(ice, px, py + 1.3f, 1) - thick) * 3.7f - (crystal(ice, px, py + 1.3f, 0) - when) * 2.2f;
                const float nx = 0.927f * gx - 0.375f * gy, ny = 0.375f * gx + 0.927f * gy;
                light = (nx * -0.62f + ny * -0.78f) * grown;
            }
            // White ice covers a little of what is behind it; its shaded side covers it with dark.
            const float milk = grown * (0.12f + 0.18f * thick + 0.12f * clouds) + want * (1.f - grown) * 0.1f;
            const float shine = std::clamp(light, 0.f, 1.f) * 0.6f, dark = std::clamp(-light, 0.f, 1.f) * 0.22f;
            const float white = std::clamp(milk + shine, 0.f, 0.9f);
            const float alpha = std::clamp(white + dark, 0.f, 0.95f) * cover;
            o[0] = static_cast<uint8_t>(white * cover * 0.86f * 255.f);
            o[1] = static_cast<uint8_t>(white * cover * 0.94f * 255.f);
            o[2] = static_cast<uint8_t>(white * cover * 255.f);
            o[3] = static_cast<uint8_t>(alpha * 255.f);
        }
    }
}

}  // namespace gen
