// Host test for the CPU glass renderer: `c++ -std=c++17 test_glass.cpp glass.cpp net.cpp && ./a.out`
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "glass.h"

#define CHECK(x) \
    if (!(x)) { std::fprintf(stderr, "FAILED %s:%d %s\n", __FILE__, __LINE__, #x); std::exit(1); }

int main() {
    const int w = 200, h = 120;
    std::vector<uint8_t> s(w * h * 4), d(100 * 60 * 4);
    gen::Image src{s.data(), w, h, w * 4}, dst{d.data(), 100, 60, 400};
    for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x) {
            uint8_t* p = src.at(x, y);
            p[0] = static_cast<uint8_t>(x);
            p[1] = static_cast<uint8_t>(y);
            p[2] = 40;
            p[3] = 255;
        }

    gen::refract(src, dst, {50, 30, 1, 20, 12, 10, 0});
    CHECK(dst.at(0, 0)[3] == 0);                                // corner is cut away
    CHECK(dst.at(50, 30)[3] == 255);                            // body is opaque
    CHECK(std::abs(dst.at(50, 30)[0] - 100) <= 1);              // centre is undistorted
    CHECK(dst.at(1, 30)[0] > 51 + 3);                           // left rim samples further inside
    CHECK(dst.at(98, 30)[0] < 148 - 3);                         // right rim too

    CHECK(std::abs(dst.at(60, 40)[1] - 70) <= 1);

    std::vector<uint8_t> flat(w * h * 4, 200);
    gen::Image f{flat.data(), w, h, w * 4};
    gen::blur(f, 9);
    for (uint8_t v : flat) CHECK(std::abs(v - 200) <= 3);       // blur keeps brightness

    std::vector<uint8_t> edge(w * h * 4, 0);
    for (int y = 0; y < h; ++y)
        for (int x = w / 2; x < w; ++x)
            for (int c = 0; c < 4; ++c) edge[(y * w + x) * 4 + c] = 255;
    gen::Image e{edge.data(), w, h, w * 4};
    gen::blur(e, 5);
    CHECK(e.at(w / 2, 60)[0] > 90 && e.at(w / 2, 60)[0] < 165);
    CHECK(e.at(5, 60)[0] == 0 && e.at(w - 5, 60)[0] >= 252);

    std::vector<uint8_t> grey(4 * 4 * 4, 100), colour(grey);
    for (int i = 0; i < 16; ++i) colour[i * 4] = 180;
    gen::vivid({grey.data(), 4, 4, 16}, 1.45f, 0.02f);
    gen::vivid({colour.data(), 4, 4, 16}, 1.45f, 0.f);
    CHECK(std::abs(grey[0] - 105) <= 1 && grey[3] == 100);      // grey stays grey
    CHECK(colour[0] > 190 && colour[1] < 100);                  // red gets redder

    // The net bends like the picture above: nothing in the middle, inwards at the rim, red most.
    std::vector<float> at(gen::kPoints * 2), plain(at), red(at), blue(at);
    std::vector<uint32_t> light(gen::kPoints);
    gen::net({400, 100, 50, 30, 40, 1, 1}, at.data(), plain.data(), red.data(), blue.data(), light.data());
    for (int i = 0; i < gen::kPoints; ++i) {
        const float in = std::hypot(at[2 * i] - 200, (at[2 * i + 1] - 50) * 4);
        const float p = std::hypot(plain[2 * i] - 200, (plain[2 * i + 1] - 50) * 4);
        CHECK(std::isfinite(at[2 * i]) && std::isfinite(plain[2 * i + 1]));
        CHECK(p <= in + 0.01f);
        CHECK(at[2 * i] >= -2 && at[2 * i] <= 402 && at[2 * i + 1] >= -2 && at[2 * i + 1] <= 102);
    }
    const int flat_ring = (gen::kRings - 1) * gen::kLoop;
    CHECK(plain[2 * flat_ring] == at[2 * flat_ring]);           // the innermost ring lies flat
    const int right = gen::kArc / 2;                            // a point of the top right corner
    CHECK(red[2 * right] < plain[2 * right] && plain[2 * right] < blue[2 * right]);
    int bright = 0;
    for (int i = 0; i < gen::kLoop; ++i) bright += (light[i] >> 24) > 40;
    CHECK(bright > 4 && bright < gen::kLoop);                   // lit on two sides, dark on the others

    std::puts("glass: ok");
}
