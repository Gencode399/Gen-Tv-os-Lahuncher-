// Gen Glass on the processor: every pixel on Android 9, only the blurred picture on newer TVs
// that bend it with a mesh or a shader (glass/Glass.kt picks).
// Works on premultiplied RGBA_8888 buffers and has no Android dependency, so it can be
// tested on any host (see native/cpp/test_glass.cpp).
#pragma once
#include <cstdint>

namespace gen {

struct Image {
    uint8_t* px;
    int w, h, stride;  // stride in bytes
    uint8_t* at(int x, int y) const { return px + y * stride + x * 4; }
};

struct Lens {
    float x, y;          // panel origin inside the source, in source pixels
    float scale;         // panel pixels per source pixel
    float radius;        // corner radius
    float depth;         // width of the curved rim
    float refraction;    // how far the rim bends the backdrop, in panel pixels
    float dispersion;    // 0..1, red/blue split at the rim
};

// Visually equal to a Gaussian of sigma ~= radius.
void blur(Image img, int radius);

// Livelier and a touch brighter, as light is after it went through glass.
void vivid(Image img, float saturation, float brightness);

// Renders `dst` as a slab of glass lying on `src`.
void refract(Image src, Image dst, const Lens& lens);

// The same bending for the graphics chip: a net of points it stretches the picture over.
struct Net {
    float w, h;          // panel size
    float radius, depth, refraction, dispersion;
    float edge;          // light on the rim
};
constexpr int kArc = 7;                    // points per corner
constexpr int kLoop = 4 * kArc;            // points per ring
constexpr int kRings = 9;
constexpr int kPoints = kRings * kLoop;

// Fills x,y pairs: where each point lies, where it looks for green, red and blue, and its light as ARGB.
// Rings run from just outside the glass to where it is flat (glass/MeshLens.kt joins them to triangles).
void net(const Net& n, float* at, float* plain, float* red, float* blue, uint32_t* light);

// Soft four-colour gradient with dithering, for Top Shelf backdrops.
void mesh(Image dst, const uint32_t* argb, int count, uint32_t seed);

}  // namespace gen
