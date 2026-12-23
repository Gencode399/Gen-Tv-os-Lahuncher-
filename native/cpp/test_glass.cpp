// Host test for the CPU glass renderer: `c++ -std=c++17 test_glass.cpp glass.cpp frost.cpp && ./a.out`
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

    // Crystals that freeze from left to right: more frost means more ice, and the rim goes first.
    std::vector<uint8_t> c(64 * 64 * 4);
    gen::Image ice{c.data(), 64, 64, 256};
    for (int y = 0; y < 64; ++y)
        for (int x = 0; x < 64; ++x) {
            uint8_t* p = ice.at(x, y);
            p[0] = static_cast<uint8_t>(x * 4);
            p[1] = p[2] = 128;
            p[3] = 255;
        }
    std::vector<uint8_t> l(200 * 120 * 4);
    gen::Image layer{l.data(), 200, 120, 800};
    const auto sum = [&](int x0, int y0, int x1, int y1) {
        long n = 0;
        for (int y = y0; y < y1; ++y)
            for (int x = x0; x < x1; ++x) n += layer.at(x, y)[3];
        return n / ((x1 - x0) * (y1 - y0));
    };
    long last = -1;
    for (float amount : {0.f, 0.25f, 0.6f, 1.f}) {
        gen::frost(ice, layer, {7, -9, 1, 1, 24, amount});
        CHECK(layer.at(0, 0)[3] == 0);                          // corner is cut away
        const long all = sum(0, 0, 200, 120);
        CHECK(amount > 0 ? all > last : all == 0);
        if (amount == 0.25f) CHECK(sum(30, 0, 170, 10) > 2 * sum(30, 50, 170, 70));
        for (int i = 0; i < 200 * 120; ++i) CHECK(l[i * 4 + 2] <= l[i * 4 + 3]);  // premultiplied
        last = all;
    }

    std::puts("glass: ok");
}
