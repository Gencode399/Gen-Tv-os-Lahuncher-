// Gen Glass on the processor: every pixel on Android 9, only the blurred picture and the ice on newer TVs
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

struct Ice {
    float x, y;          // where the panel lies on the screen, so ice runs on from one panel to the next
    float scale;         // crystal pixels per panel pixel
    float unit;          // panel pixels per design unit
    float radius;        // corner radius
    float amount;        // 0 = clear, 1 = frozen over
};

// Fills `dst` with a layer of frost that grows in from the edges. `ice` comes from tools/frost.py.
void frost(Image ice, Image dst, const Ice& g);

// Soft four-colour gradient with dithering, for Top Shelf backdrops.
void mesh(Image dst, const uint32_t* argb, int count, uint32_t seed);

}  // namespace gen
