// JNI surface of the native core. Kotlin side: tv.gen.os.core.Native
#include <android/bitmap.h>
#include <jni.h>

#include <string>
#include <vector>

#include "glass.h"
#include "script.h"

extern "C" {
int32_t gen_qr(const uint8_t* data, size_t len, uint8_t* out, size_t cap);
int32_t gen_palette(const uint32_t* px, size_t len, uint32_t* out, size_t count);
void gen_motion(float* springs, size_t n, float* bodies, size_t m, float dt, bool calm);
int32_t gen_pace(float seconds, float period, float* out);
int32_t gen_plan(const uint64_t* needs, size_t n, int32_t* out);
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

std::string text(JNIEnv* env, jbyteArray array) {
    const auto b = bytes(env, array);
    return {b.begin(), b.end()};
}

jbyteArray array(JNIEnv* env, const std::string& s) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(s.size()));
    if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
    return out;
}

// A plugin's host, answered by tv.gen.os.cinema.Room. A Java exception counts as "no".
class RoomHost final : public gen::ScriptHost {
public:
    RoomHost(JNIEnv* env, jobject room) : env_(env), room_(room) {
        jclass c = env->GetObjectClass(room);
        send_ = env->GetMethodID(c, "send", "([B)V");
        next_ = env->GetMethodID(c, "next", "()[B");
        load_ = env->GetMethodID(c, "load", "([B)[B");
        stopped_ = env->GetMethodID(c, "stopped", "()Z");
        env->DeleteLocalRef(c);
    }
    bool ready() const { return send_ && next_ && load_ && stopped_; }
    void send(const std::string& message) override {
        jbyteArray m = array(env_, message);
        if (m) env_->CallVoidMethod(room_, send_, m);
        failed();
        env_->DeleteLocalRef(m);
    }
    bool next(std::string& answer) override { return take(static_cast<jbyteArray>(env_->CallObjectMethod(room_, next_)), answer); }
    std::string load(const std::string& module) override {
        jbyteArray m = array(env_, module);
        std::string out;
        take(static_cast<jbyteArray>(env_->CallObjectMethod(room_, load_, m)), out);
        env_->DeleteLocalRef(m);
        return out;
    }
    bool stopped() override {
        const bool yes = env_->CallBooleanMethod(room_, stopped_);
        return failed() || yes;
    }

private:
    bool failed() {
        if (!env_->ExceptionCheck()) return false;
        env_->ExceptionClear();
        return true;
    }
    bool take(jbyteArray a, std::string& out) {
        if (failed() || !a) return false;
        out = text(env_, a);
        env_->DeleteLocalRef(a);
        return true;
    }
    JNIEnv* env_;
    jobject room_;
    jmethodID send_, next_, load_, stopped_;
};

}  // namespace

extern "C" {

JNIEXPORT jobjectArray JNICALL Java_tv_gen_os_cinema_Room_enter(JNIEnv* env, jobject room, jbyteArray prelude, jbyteArray code, jbyteArray args, jint memory) {
    RoomHost host(env, room);
    if (!host.ready()) return nullptr;
    const gen::ScriptResult r = gen::run(text(env, prelude), text(env, code), text(env, args), host, static_cast<size_t>(memory));
    jclass type = env->FindClass("[B");
    jobjectArray out = env->NewObjectArray(2, type, nullptr);
    if (!out) return nullptr;
    env->SetObjectArrayElement(out, 0, array(env, r.value));
    env->SetObjectArrayElement(out, 1, array(env, r.error));
    return out;
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_blur(JNIEnv* env, jclass, jobject bitmap, jint radius) {
    Pixels p(env, bitmap);
    if (p) gen::blur(p.image, radius);
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_vivid(JNIEnv* env, jclass, jobject bitmap, jfloat saturation, jfloat brightness) {
    Pixels p(env, bitmap);
    if (p) gen::vivid(p.image, saturation, brightness);
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_refract(JNIEnv* env, jclass, jobject src, jobject dst, jfloat x, jfloat y, jfloat scale,
                                                         jfloat radius, jfloat depth, jfloat refraction, jfloat dispersion) {
    Pixels s(env, src), d(env, dst);
    if (s && d) gen::refract(s.image, d.image, {x, y, scale, radius, depth, refraction, dispersion});
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_mesh(JNIEnv* env, jclass, jobject dst, jintArray colors, jint seed) {
    Pixels d(env, dst);
    const jsize n = env->GetArrayLength(colors);
    if (!d || n == 0) return;
    std::vector<jint> c(n);
    env->GetIntArrayRegion(colors, 0, n, c.data());
    gen::mesh(d.image, reinterpret_cast<const uint32_t*>(c.data()), n, static_cast<uint32_t>(seed));
}

// The animation frame. Both buffers are Kotlin's byte buffers; their sizes are checked before anything is touched.
JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_frame(JNIEnv* env, jclass, jobject springs, jint n, jobject bodies, jint m, jfloat dt, jboolean calm) {
    auto* s = static_cast<float*>(env->GetDirectBufferAddress(springs));
    auto* b = static_cast<float*>(env->GetDirectBufferAddress(bodies));
    if (!s || !b || n < 0 || m < 0) return;
    if (env->GetDirectBufferCapacity(springs) < jlong{n} * 6 * 4 || env->GetDirectBufferCapacity(bodies) < jlong{m} * 20 * 4) return;
    gen_motion(s, static_cast<size_t>(n), b, static_cast<size_t>(m), dt, calm);
}

JNIEXPORT jboolean JNICALL Java_tv_gen_os_core_Native_pace(JNIEnv* env, jclass, jfloat seconds, jfloat period, jfloatArray out) {
    float r[3];
    if (env->GetArrayLength(out) < 3 || gen_pace(seconds, period, r) == 0) return JNI_FALSE;
    env->SetFloatArrayRegion(out, 0, 3, r);
    return JNI_TRUE;
}

JNIEXPORT jintArray JNICALL Java_tv_gen_os_core_Native_plan(JNIEnv* env, jclass, jlongArray needs) {
    const jsize n = env->GetArrayLength(needs);
    std::vector<jlong> mask(n);
    env->GetLongArrayRegion(needs, 0, n, mask.data());
    std::vector<int32_t> order(n);
    if (gen_plan(reinterpret_cast<const uint64_t*>(mask.data()), mask.size(), order.data()) != n) return nullptr;
    jintArray result = env->NewIntArray(n);
    if (result) env->SetIntArrayRegion(result, 0, n, reinterpret_cast<const jint*>(order.data()));
    return result;
}

JNIEXPORT void JNICALL Java_tv_gen_os_core_Native_net(JNIEnv* env, jclass, jfloat w, jfloat h, jfloat radius, jfloat depth, jfloat refraction,
                                                     jfloat dispersion, jfloat edge, jfloatArray at, jfloatArray plain, jfloatArray red,
                                                     jfloatArray blue, jintArray light) {
    float p[4][gen::kPoints * 2];
    uint32_t l[gen::kPoints];
    gen::net({w, h, radius, depth, refraction, dispersion, edge}, p[0], p[1], p[2], p[3], l);
    jfloatArray to[] = {at, plain, red, blue};
    // An array that is too short raises an exception in Java instead of being written past its end.
    for (int i = 0; i < 4 && !env->ExceptionCheck(); ++i) env->SetFloatArrayRegion(to[i], 0, gen::kPoints * 2, p[i]);
    if (!env->ExceptionCheck()) env->SetIntArrayRegion(light, 0, gen::kPoints, reinterpret_cast<const jint*>(l));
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
