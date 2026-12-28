#include <algorithm>
#include <cmath>

#include "glass.h"

namespace gen {
namespace {

// 0 = where the glass is flat, 1 = its edge. Close together where it curves most.
constexpr float kRing[kRings] = {1.f, 0.985f, 0.95f, 0.9f, 0.82f, 0.7f, 0.5f, 0.25f, 0.f};

struct Corners {
    float x[kLoop], y[kLoop];
    Corners() {
        for (int q = 0; q < 4; ++q)
            for (int k = 0; k < kArc; ++k) {
                const float a = (q * 90 - 90 + 90.f * k / (kArc - 1)) * 3.14159265f / 180.f;
                x[q * kArc + k] = std::cos(a);
                y[q * kArc + k] = std::sin(a);
            }
    }
};

}  // namespace

void net(const Net& n, float* at, float* plain, float* red, float* blue, uint32_t* light) {
    static const Corners turn;
    const float hw = n.w / 2, hh = n.h / 2, half = std::min(hw, hh);
    const float r = std::min(n.radius, half);
    const float depth = std::clamp(n.depth, 1.f, std::max(1.f, half));
    const float split = n.dispersion * 0.35f;
    int i = 0;
    for (int ring = 0; ring < kRings; ++ring) {
        const float t = kRing[ring];
        // The outermost ring lies just outside the glass, so its straight pieces never cut into the round edge.
        const float inset = ring == 0 ? -1.5f : depth * (1 - t);
        const float corner = std::max(r - inset, 0.f);
        const float cx = hw - inset - corner, cy = hh - inset - corner;
        const float bend = (1 - std::sqrt(std::max(0.f, 1 - t * t))) * n.refraction;
        const float t2 = t * t, t7 = t2 * t2 * t2 * t;
        const float dark = t > 0.64f && t < 0.97f ? 0.10f * std::min(n.edge, 1.f) : 0.f;
        for (int k = 0; k < kLoop; ++k, ++i) {
            const int q = k / kArc;
            const float nx = turn.x[k], ny = turn.y[k];
            const float px = hw + (q < 2 ? cx : -cx) + nx * corner;
            const float py = hh + (q == 1 || q == 2 ? cy : -cy) + ny * corner;
            const float bx = nx * bend, by = ny * bend;
            at[2 * i] = px;
            at[2 * i + 1] = py;
            plain[2 * i] = px - bx;
            plain[2 * i + 1] = py - by;
            red[2 * i] = px - bx * (1 + split);
            red[2 * i + 1] = py - by * (1 + split);
            blue[2 * i] = px - bx * (1 - split);
            blue[2 * i + 1] = py - by * (1 - split);
            // Light enters from the top left and leaves at the bottom right; just inside the edge glass turns darker.
            const float facing = nx * -0.6228f + ny * -0.7824f;
            const float l = t7 * (std::max(facing, 0.f) * 0.34f + std::max(-facing, 0.f) * 0.19f) * n.edge - dark;
            const uint32_t a = static_cast<uint32_t>(std::lround(std::min(std::fabs(l), 1.f) * 255));
            light[i] = a << 24 | (l > 0 ? 0xffffffu : 0u);
        }
    }
}

}  // namespace gen
