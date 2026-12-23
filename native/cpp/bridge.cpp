// JNI surface of the native core. Kotlin side: tv.gen.os.core.Native
#include <android/bitmap.h>
#include <jni.h>

#include <string>
#include <vector>

#include "glass.h"

extern "C" {
int32_t gen_qr(const uint8_t* data, size_t len, uint8_t* out, size_t cap);
int32_t gen_palette(const uint32_t* px, size_t len, uint32_t* out, size_t count);
int32_t gen_score(const uint8_t* q, size_t qlen, const uint8_t* c, size_t clen);
}

namespace {

// Holds a bitmap's pixels for the lifetime of the object.
class Pixels {
public:
    Pixels(JNIEnv* env, jobject bitmap) : env_(env), bitmap_(bitmap) {
        AndroidBitmapInfo info{};
        void* data = nullptr;
        if (!bitmap || AndroidBitmap_getInfo(env, bitmap, &info) != 0) return;
        if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return;
        if (AndroidBitmap_lockPixels(env, bitmap, &data) != 0) return;
        image = {static_cast<uint8_t*>(data), static_cast<int>(info.width), static_cast<int>(info.height),
                 static_cast<int>(info.stride)};
    }
    ~Pixels() {
        if (image.px) AndroidBitmap_unlockPixels(env_, bitmap_);
    }
    Pixels(const Pixels&) = delete;
    Pixels& operator=(const Pixels&) = delete;
    explicit operator bool() const { return image.px != nullptr; }
    gen::Image image{nullptr, 0, 0, 0};

private:
    JNIEnv* env_;
    jobject bitmap_;
};

std::vector<uint8_t> bytes(JNIEnv* env, jbyteArray array) {
    std::vector<uint8_t> out(array ? env->GetArrayLength(array) : 0);
    if (!out.empty()) env->GetByteArrayRegion(array, 0, static_cast<jsize>(out.size()), reinterpret_cast<jbyte*>(out.data()));
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_blur(JNIEnv* env, jclass, jobject bitmap, jint radius) {
    Pixels p(env, bitmap);
    if (p) gen::blur(p.image, radius);
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_refract(JNIEnv* env, jclass, jobject src, jobject dst, jfloat x, jfloat y, jfloat scale,
                                                         jfloat radius, jfloat depth, jfloat refraction, jfloat dispersion,
                                                         jfloat saturation, jfloat brightness) {
    Pixels s(env, src), d(env, dst);
    if (s && d) gen::refract(s.image, d.image, {x, y, scale, radius, depth, refraction, dispersion, saturation, brightness});
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_frost(JNIEnv* env, jclass, jobject ice, jobject dst, jfloat x, jfloat y, jfloat scale,
                                                       jfloat unit, jfloat radius, jfloat amount) {
    Pixels s(env, ice), d(env, dst);
    if (s && d) gen::frost(s.image, d.image, {x, y, scale, unit, radius, amount});
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_mesh(JNIEnv* env, jclass, jobject dst, jintArray colors, jint seed) {
    Pixels d(env, dst);
    const jsize n = env->GetArrayLength(colors);
    if (!d || n == 0) return;
    std::vector<jint> c(n);
    env->GetIntArrayRegion(colors, 0, n, c.data());
    gen::mesh(d.image, reinterpret_cast<const uint32_t*>(c.data()), n, static_cast<uint32_t>(seed));
}

JNIEXPORT jbyteArray JNICALL Java_tv_gen_os_core_Native_qr(JNIEnv* env, jclass, jbyteArray text) {
    const auto data = bytes(env, text);
    std::vector<uint8_t> out(77 * 77);
    const int size = data.empty() ? 0 : gen_qr(data.data(), data.size(), out.data(), out.size());
    if (size <= 0) return nullptr;
    jbyteArray result = env->NewByteArray(size * size);
    if (result) env->SetByteArrayRegion(result, 0, size * size, reinterpret_cast<const jbyte*>(out.data()));
    return result;
}

JNIEXPORT jintArray JNICALL Java_tv_gen_os_core_Native_palette(JNIEnv* env, jclass, jintArray pixels, jint count) {
    std::vector<jint> px(env->GetArrayLength(pixels));
    env->GetIntArrayRegion(pixels, 0, static_cast<jsize>(px.size()), px.data());
    std::vector<uint32_t> out(count > 0 ? count : 0);
    const int n = gen_palette(reinterpret_cast<const uint32_t*>(px.data()), px.size(), out.data(), out.size());
    jintArray result = env->NewIntArray(n);
    if (result && n > 0) env->SetIntArrayRegion(result, 0, n, reinterpret_cast<const jint*>(out.data()));
    return result;
}

JNIEXPORT jint JNICALL Java_tv_gen_os_core_Native_score(JNIEnv* env, jclass, jbyteArray query, jbyteArray candidate) {
    const auto q = bytes(env, query), c = bytes(env, candidate);
    return gen_score(q.data(), q.size(), c.data(), c.size());
}

}  // extern "C"
