#pragma once

// EGLS engine overlay: HUD (FPS / frame time / renderer), live engine log
// panel and the full-screen blit used by the software renderer. Everything is
// drawn with OpenGL ES right after the engine produced a frame and before
// PresentWindow(), with all touched GL state saved and restored.

#include <SDL3/SDL_video.h>
#include <cstdint>

namespace study::platform::sdl {

/**
 * Chains SDL's log output function so every SDL_Log* / SSystem::Trace /
 * LogPrint line lands in a small ring buffer (shown by the log overlay) while
 * still being forwarded to the previous sink (logcat on Android).
 */
void InstallEngineLogCapture();

/**
 * Mirrors every captured log line into @p path (opened with "w" so each run
 * starts fresh). The launcher points this at
 * files/logs/last-run.log so a failed start can be inspected afterwards.
 */
void SetEngineLogFilePath(const char* path);

/**
 * Draws the overlays on the current GL context.
 *
 * @param window      SDL window that owns the context (for pixel size).
 * @param pixels      Non-null in software renderer mode: the CPU-rendered
 *                    frame (ARGB32, little-endian B,G,R,A bytes). It is
 *                    uploaded and stretched over the whole framebuffer before
 *                    the HUD / log panels are drawn.
 * @param width       Frame width in pixels.
 * @param height      Frame height in pixels.
 * @param pitchBytes  Distance between two rows in bytes.
 * @return true if GL objects were ready and anything was drawn.
 */
bool DrawEngineOverlays(SDL_Window* window, const uint8_t* pixels, int width, int height, int pitchBytes);

}  // namespace study::platform::sdl