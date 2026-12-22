// JNI bridge for cmvs-host (Shizuku-in/cmvs-rs). Every handle call is
// serialized by the Kotlin host; frames are written straight into an Android
// Bitmap, audio is produced by cmvs-host's own AAudio backend.
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <cstring>
#include <string>
#include <vector>
#include "cmvs_host.h"

namespace {
JavaVM* g_vm = nullptr;
jobject g_app_context = nullptr;

struct Handle {
    CmvsHost* host = nullptr;
};

// 最近一次 nativeOpen 失败的原因（对话框里直接给用户看）
std::string g_last_open_error;

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeInit(JNIEnv* env, jclass, jobject app_context) {
    if (!app_context) return JNI_FALSE;
    if (!g_app_context) {
        g_app_context = env->NewGlobalRef(app_context);
    }
    if (!g_vm || !g_app_context) return JNI_FALSE;
    return cmvs_host_initialize_android(g_vm, g_app_context) == 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeOpen(JNIEnv* env, jclass,
        jstring game, jstring user, jstring font, jstring legacy_user,
        jboolean game_savedata, jboolean native_audio) {
    CmvsHost* host = cmvs_host_create();
    if (!host) return 0;
    std::string g = jstr(env, game), u = jstr(env, user), f = jstr(env, font), l = jstr(env, legacy_user);
    int32_t rc;
    if (game_savedata) {
        rc = cmvs_host_open_game_savedata(host, g.c_str(), l.c_str(), f.c_str(), native_audio ? 1 : 0);
    } else {
        rc = cmvs_host_open(host, g.c_str(), u.c_str(), f.c_str(), native_audio ? 1 : 0);
    }
    if (rc != 0) {
        const char* err = cmvs_host_error(host);
        g_last_open_error = err ? err : "unknown";
        __android_log_print(ANDROID_LOG_ERROR, "AaIi-CMVS", "open failed: %s", g_last_open_error.c_str());
        cmvs_host_destroy(host);
        return 0;
    }
    g_last_open_error.clear();
    __android_log_print(ANDROID_LOG_INFO, "AaIi-CMVS", "opened %s", g.c_str());
    return reinterpret_cast<jlong>(new Handle{host});
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeLastOpenError(JNIEnv* env, jclass) {
    return env->NewStringUTF(g_last_open_error.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeTick(JNIEnv* env, jclass, jlong ptr,
        jobject bitmap, jint delta_ms) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    if (!h || !h->host || !bitmap) return -1;
    int32_t rc = cmvs_host_tick(h->host, static_cast<uint32_t>(delta_ms < 0 ? 0 : delta_ms));
    if (rc == 1) {
        uint32_t w = cmvs_host_width(h->host);
        uint32_t hgt = cmvs_host_height(h->host);
        const uint8_t* pixels = cmvs_host_pixels(h->host);
        if (pixels && w && hgt) {
            AndroidBitmapInfo info{};
            if (AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
                info.width == w && info.height == hgt && info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
                void* dst = nullptr;
                if (AndroidBitmap_lockPixels(env, bitmap, &dst) == ANDROID_BITMAP_RESULT_SUCCESS) {
                    for (uint32_t y = 0; y < hgt; ++y) {
                        std::memcpy(static_cast<uint8_t*>(dst) + y * info.stride,
                                    pixels + y * w * 4, static_cast<size_t>(w) * 4);
                    }
                    AndroidBitmap_unlockPixels(env, bitmap);
                }
            }
        }
    }
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeWidth(JNIEnv*, jclass, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? static_cast<jint>(cmvs_host_width(h->host)) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeHeight(JNIEnv*, jclass, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? static_cast<jint>(cmvs_host_height(h->host)) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativePointer(JNIEnv*, jclass, jlong ptr, jint x, jint y) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? cmvs_host_pointer(h->host, x, y) : -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeKey(JNIEnv*, jclass, jlong ptr, jint code, jboolean pressed) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? cmvs_host_key(h->host, static_cast<uint32_t>(code), pressed ? 1 : 0) : -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativePause(JNIEnv*, jclass, jlong ptr, jboolean paused) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? cmvs_host_pause(h->host, paused ? 1 : 0) : -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeSavePreferences(JNIEnv*, jclass, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    return h && h->host ? cmvs_host_save_preferences(h->host) : -1;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeError(JNIEnv* env, jclass, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    if (!h || !h->host) return env->NewStringUTF("");
    const char* err = cmvs_host_error(h->host);
    return env->NewStringUTF(err ? err : "");
}

extern "C" JNIEXPORT void JNICALL
Java_io_entisgls_launcher_sdl_CmvsHost_nativeDestroy(JNIEnv*, jclass, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr);
    if (!h) return;
    if (h->host) cmvs_host_destroy(h->host);
    delete h;
}
