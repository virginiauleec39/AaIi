#pragma once

// EGLS 引擎设置（Engine settings）
//
// Values chosen on the launcher's settings page are passed to libmain.so as
// command-line flags by GameActivity (--renderer / --hud / --fps-limit /
// --log-overlay). main.cpp parses them once into this global structure; the
// window layer, the frame pacer and the overlay renderer read it at runtime.
//
// The structure is header-only with C++17 inline variables so every
// translation unit (launcher, SDK window, overlay) sees the same instance
// without an extra link dependency.

#include <SDL3/SDL_timer.h>

namespace study::platform::sdl {

enum class RendererBackend {
    kOpenGLES = 0,  // hardware OpenGL ES 3.0 through SDL_GL (default)
    kSoftware = 1,  // engine's CPU rasteriser (SGLSoftwareRenderWindowProducer)
};

struct EngineSettings {
    RendererBackend renderer = RendererBackend::kOpenGLES;
    bool hud = false;          // draw frame-rate / frame-time HUD over the picture
    int fpsLimit = 60;         // 0 = limiter disabled, otherwise frames per second
    bool logOverlay = false;   // draw the live engine log panel over the picture
};

inline EngineSettings gEngineSettings;

inline void SetEngineSettings(const EngineSettings& settings) { gEngineSettings = settings; }
inline const EngineSettings& GetEngineSettings() { return gEngineSettings; }

inline const char* RendererBackendName(RendererBackend backend) {
    return backend == RendererBackend::kSoftware ? "Software" : "OpenGL ES";
}

/**
 * Minimum time between two presented frames in nanoseconds.
 * 0 means "no limiter": the frame pacer accepts every frame.
 */
inline Uint64 FrameIntervalNs() {
    const int limit = gEngineSettings.fpsLimit;
    if (limit <= 0) return 0;
    return Uint64(1000000000ull / Uint64(limit));
}

}  // namespace study::platform::sdl