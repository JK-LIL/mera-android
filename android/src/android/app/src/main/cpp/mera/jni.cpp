// SPDX-License-Identifier: GPL-3.0-or-later
#include "renderer.hpp"
#include "model_generated.hpp"
#include "simulation.hpp"

#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>
#include <chrono>
#include <cmath>
#include <iterator>
#include <memory>

namespace {
// A session has a single owner on the EGL thread. No callback retains a Java
// object or a borrowed pixel buffer beyond the JNI call that supplied it.
struct Session {
    mera::Simulation simulation;
    mera::Camera camera;
    mera::Renderer renderer;
};
Session* get(jlong handle) { return reinterpret_cast<Session*>(handle); }
constexpr int textureCount = std::size(mera::model::textures);
void reportFailure(const char* operation) {
    __android_log_print(ANDROID_LOG_ERROR, "MeraEngine", "Failed to %s", operation);
}
} // namespace

#define PET_METHOD(name) Java_io_github_nanomuse_ui_pet_MeraNative_##name
extern "C" JNIEXPORT jlong JNICALL PET_METHOD(create)(JNIEnv*, jobject) {
    try {
        auto session = std::make_unique<Session>();
        if (session->renderer.init(session->simulation)) return reinterpret_cast<jlong>(session.release());
    } catch (...) { /* Don't unwind across JNI. The host can still display the local fallback. */ }
    reportFailure("initialize renderer");
    return 0;
}

extern "C" JNIEXPORT jobjectArray JNICALL PET_METHOD(textureNames)(JNIEnv* env, jobject, jlong handle) {
    if (!handle) return nullptr;
    const auto stringClass = env->FindClass("java/lang/String");
    if (!stringClass) return nullptr;
    const auto result = env->NewObjectArray(textureCount, stringClass, nullptr);
    if (!result) return nullptr;
    for (int i = 0; i < textureCount; ++i) {
        const auto path = env->NewStringUTF(mera::model::textures[i].path);
        if (!path) return nullptr;
        env->SetObjectArrayElement(result, i, path);
        env->DeleteLocalRef(path);
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
}

extern "C" JNIEXPORT jboolean JNICALL PET_METHOD(upload)(JNIEnv* env, jobject, jlong handle,
                                                        jint index, jobject bitmap) {
    if (!handle || !bitmap || index < 0 || index >= textureCount) return JNI_FALSE;
    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    const bool ok = get(handle)->renderer.upload(index, info.width, info.height, info.stride, pixels);
    const int unlocked = AndroidBitmap_unlockPixels(env, bitmap);
    return ok && unlocked == ANDROID_BITMAP_RESULT_SUCCESS;
}

extern "C" JNIEXPORT void JNICALL PET_METHOD(resize)(JNIEnv*, jobject, jlong handle,
                                                    jint width, jint height, jfloat density) {
    if (!handle || width <= 0 || height <= 0 || !std::isfinite(density) || density <= 0) return;
    auto& s = *get(handle);
    s.camera.fit(width, height);
    s.simulation.setWorldPerCss(1280.f * density / width);
    const auto& c = s.camera;
    s.simulation.setViewport(-c.tx / c.scale, -c.ty / c.scale, (width - c.tx) / c.scale,
                             (height - c.ty) / c.scale, density / c.scale);
}

extern "C" JNIEXPORT void JNICALL PET_METHOD(touch)(JNIEnv*, jobject, jlong handle, jint action,
                                                   jfloat x, jfloat y, jlong timeNs) {
    if (!handle || !std::isfinite(x) || !std::isfinite(y) || action < 0 || action > 3) return;
    auto& s = *get(handle);
    if (s.camera.width <= 0) return;
    try {
        auto [wx, wy] = s.camera.world(x, y, s.simulation.pose());
        s.simulation.touch(action, wx, wy, timeNs);
    } catch (...) { reportFailure("process touch"); }
}

extern "C" JNIEXPORT jboolean JNICALL PET_METHOD(draw)(JNIEnv* env, jobject, jlong handle,
                                                      jlong timeNs, jlongArray metrics) {
    if (!handle || !metrics || env->GetArrayLength(metrics) < 4) return JNI_FALSE;
    using namespace std::chrono;
    auto& s = *get(handle);
    try {
        const auto start = steady_clock::now();
        const int steps = s.simulation.advance(timeNs);
        const auto simulated = steady_clock::now();
        const int calls = s.renderer.draw(s.simulation, s.camera);
        const auto submitted = steady_clock::now();
        // CPU wall time only. No glFinish, readback or synchronization with presentation.
        const jlong counters[] = {duration_cast<nanoseconds>(simulated - start).count(),
                                  duration_cast<nanoseconds>(submitted - simulated).count(), steps, calls};
        env->SetLongArrayRegion(metrics, 0, 4, counters);
        return calls > 0 && !env->ExceptionCheck();
    } catch (...) {
        reportFailure("draw frame");
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL PET_METHOD(destroy)(JNIEnv*, jobject, jlong handle) {
    delete get(handle);
}
