// EGLS engine overlay: HUD + live log panel + software-frame blit.
//
// Drawn with OpenGL ES 2/3 compatible shaders straight after the engine has
// rendered a frame and before SDL swaps the buffers. Text uses a compact 3x5
// bitmap font expanded into coloured triangles, so no font file, texture
// atlas or extra dependency is required.

#include "platform/sdl/engine_overlay.h"
#include "platform/sdl/engine_settings.h"

#include <SDL3/SDL_log.h>
#include <SDL3/SDL_timer.h>
#include <SDL3/SDL_video.h>

#if defined(__ANDROID__)
#include <GLES2/gl2.h>
#endif

#include "platform/sdl/gl_drawable.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <vector>

namespace study::platform::sdl {

// ---------------------------------------------------------------------------
// Log capture (all platforms)
// ---------------------------------------------------------------------------
namespace {

constexpr size_t kMaxLogLines = 96;
constexpr size_t kMaxLogLineLength = 150;

struct LogLine {
    std::string text;
    int priority;  // SDL_LogPriority
};

std::mutex gLogMutex;
std::deque<LogLine> gLogLines;
SDL_LogOutputFunction gPreviousLogFunction = nullptr;
void* gPreviousLogUser = nullptr;
bool gLogCaptureInstalled = false;
// Optional mirror of every captured line into a text file (--log-file).
std::FILE* gLogFile = nullptr;

std::string SanitizeLogText(const char* message) {
    std::string out;
    if (!message) return out;
    for (const unsigned char* p = reinterpret_cast<const unsigned char*>(message);
         *p && out.size() < kMaxLogLineLength; ++p) {
        unsigned char c = *p;
        if (c == '\r' || c == '\t') c = ' ';
        if (c < 0x20) continue;
        // The bitmap font covers printable ASCII only.
        if (c >= 0x7f) c = '?';
        out.push_back(static_cast<char>(c));
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

void PushLogText(int priority, const char* message) {
    if (!message) return;
    const std::string text(message);
    size_t start = 0;
    while (start <= text.size()) {
        size_t end = text.find('\n', start);
        if (end == std::string::npos) end = text.size();
        std::string line = SanitizeLogText(text.substr(start, end - start).c_str());
        if (!line.empty()) {
            const std::lock_guard<std::mutex> lock(gLogMutex);
            if (gLogFile) {
                // Priority is kept so warnings / errors stay recognisable.
                std::fprintf(gLogFile, "[%d] %s\n", priority, line.c_str());
                std::fflush(gLogFile);
            }
            gLogLines.push_back({std::move(line), priority});
            while (gLogLines.size() > kMaxLogLines) gLogLines.pop_front();
        }
        if (end >= text.size()) break;
        start = end + 1;
    }
}

void SDLCALL EngineLogBridge(void* /*userdata*/, int category, SDL_LogPriority priority, const char* message) {
    PushLogText(int(priority), message);
    if (gPreviousLogFunction) gPreviousLogFunction(gPreviousLogUser, category, priority, message);
}

}  // namespace

void SetEngineLogFilePath(const char* path) {
    const std::lock_guard<std::mutex> lock(gLogMutex);
    if (gLogFile) { std::fclose(gLogFile); gLogFile = nullptr; }
    if (!path || !*path) return;
    gLogFile = std::fopen(path, "w");
}

void InstallEngineLogCapture() {
    if (gLogCaptureInstalled) return;
    gLogCaptureInstalled = true;
    SDL_GetLogOutputFunction(&gPreviousLogFunction, &gPreviousLogUser);
    SDL_SetLogOutputFunction(EngineLogBridge, nullptr);
}

#if defined(__ANDROID__)

// ---------------------------------------------------------------------------
// GL overlay implementation (Android)
// ---------------------------------------------------------------------------
namespace {

// --- 3x5 bitmap font -------------------------------------------------------
// Every glyph is five rows of three bits: bit 2 = left, bit 1 = middle, bit 0 = right.
struct FontGlyph {
    char code;
    unsigned char rows[5];
};

const FontGlyph kFont[] = {
    {' ', {0, 0, 0, 0, 0}},
    {'0', {7, 5, 5, 5, 7}},
    {'1', {2, 6, 2, 2, 7}},
    {'2', {7, 1, 7, 4, 7}},
    {'3', {7, 1, 7, 1, 7}},
    {'4', {5, 5, 7, 1, 1}},
    {'5', {7, 4, 7, 1, 7}},
    {'6', {7, 4, 7, 5, 7}},
    {'7', {7, 1, 2, 2, 2}},
    {'8', {7, 5, 7, 5, 7}},
    {'9', {7, 5, 7, 1, 7}},
    {'A', {2, 5, 7, 5, 5}},
    {'B', {6, 5, 6, 5, 6}},
    {'C', {3, 4, 4, 4, 3}},
    {'D', {6, 5, 5, 5, 6}},
    {'E', {7, 4, 6, 4, 7}},
    {'F', {7, 4, 6, 4, 4}},
    {'G', {3, 4, 5, 5, 3}},
    {'H', {5, 5, 7, 5, 5}},
    {'I', {7, 2, 2, 2, 7}},
    {'J', {1, 1, 1, 5, 2}},
    {'K', {5, 5, 6, 5, 5}},
    {'L', {4, 4, 4, 4, 7}},
    {'M', {5, 7, 7, 5, 5}},
    {'N', {6, 5, 5, 5, 5}},
    {'O', {2, 5, 5, 5, 2}},
    {'P', {6, 5, 6, 4, 4}},
    {'Q', {2, 5, 5, 7, 3}},
    {'R', {6, 5, 6, 5, 5}},
    {'S', {3, 4, 2, 1, 6}},
    {'T', {7, 2, 2, 2, 2}},
    {'U', {5, 5, 5, 5, 7}},
    {'V', {5, 5, 5, 5, 2}},
    {'W', {5, 5, 7, 7, 5}},
    {'X', {5, 5, 2, 5, 5}},
    {'Y', {5, 5, 2, 2, 2}},
    {'Z', {7, 1, 2, 4, 7}},
    {'.', {0, 0, 0, 0, 2}},
    {':', {0, 2, 0, 2, 0}},
    {'/', {1, 1, 2, 4, 4}},
    {'-', {0, 0, 7, 0, 0}},
    {'%', {5, 1, 2, 4, 5}},
    {'(', {1, 2, 2, 2, 1}},
    {')', {4, 2, 2, 2, 4}},
    {'[', {3, 2, 2, 2, 3}},
    {']', {6, 2, 2, 2, 6}},
    {'_', {0, 0, 0, 0, 7}},
    {'=', {0, 7, 0, 7, 0}},
    {'+', {0, 2, 7, 2, 0}},
    {',', {0, 0, 0, 2, 4}},
    {'#', {5, 7, 5, 7, 5}},
    {'!', {2, 2, 2, 0, 2}},
    {'>', {4, 2, 1, 2, 4}},
    {'<', {1, 2, 4, 2, 1}},
    {'?', {6, 1, 2, 0, 2}},
    {'*', {5, 2, 5, 0, 0}},
    {'\'', {2, 2, 0, 0, 0}},
    {'"', {5, 5, 0, 0, 0}},
    {'&', {2, 5, 2, 5, 3}},
    {'@', {7, 5, 7, 4, 7}},
};

const unsigned char kBlankGlyph[5] = {0, 0, 0, 0, 0};

const unsigned char* FindGlyph(char ch) {
    const char upper = static_cast<char>(std::toupper(static_cast<unsigned char>(ch)));
    for (const auto& glyph : kFont) {
        if (glyph.code == upper) return glyph.rows;
    }
    return kBlankGlyph;
}

// --- Shaders ---------------------------------------------------------------
const char* kSolidVertexShader =
    "attribute vec2 aPos;\n"
    "void main() { gl_Position = vec4(aPos, 0.0, 1.0); }\n";
const char* kSolidFragmentShader =
    "precision mediump float;\n"
    "uniform vec4 uColor;\n"
    "void main() { gl_FragColor = uColor; }\n";
const char* kTextureVertexShader =
    "attribute vec2 aPos;\n"
    "attribute vec2 aUV;\n"
    "varying vec2 vUV;\n"
    "void main() { vUV = aUV; gl_Position = vec4(aPos, 0.0, 1.0); }\n";
// The engine's ARGB32 image stores bytes B,G,R,A, so swap red and blue.
const char* kTextureFragmentShader =
    "precision mediump float;\n"
    "uniform sampler2D uTex;\n"
    "varying vec2 vUV;\n"
    "void main() {\n"
    "  vec4 c = texture2D(uTex, vUV);\n"
    "  gl_FragColor = vec4(c.b, c.g, c.r, 1.0);\n"
    "}\n";

GLuint CompileShader(GLenum type, const char* source) {
    const GLuint shader = glCreateShader(type);
    if (!shader) return 0;
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint compiled = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (!compiled) {
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint LinkProgram(const char* vertexSource, const char* fragmentSource) {
    const GLuint vs = CompileShader(GL_VERTEX_SHADER, vertexSource);
    const GLuint fs = CompileShader(GL_FRAGMENT_SHADER, fragmentSource);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    const GLuint program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint linked = GL_FALSE;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (!linked) {
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

// --- GL objects (created once per process; the game has one GL context) ----
struct OverlayGl {
    bool attempted = false;
    bool ready = false;
    GLuint solidProgram = 0, textureProgram = 0;
    GLint solidPos = -1, solidColor = -1;
    GLint texturePos = -1, textureUV = -1, textureSampler = -1;
    GLuint solidVbo = 0, textureVbo = 0, texture = 0;
    int textureWidth = 0, textureHeight = 0;
    std::vector<uint8_t> staging;
};

OverlayGl gGl;

bool EnsureGlObjects() {
    if (gGl.attempted) return gGl.ready;
    gGl.attempted = true;
    gGl.solidProgram = LinkProgram(kSolidVertexShader, kSolidFragmentShader);
    gGl.textureProgram = LinkProgram(kTextureVertexShader, kTextureFragmentShader);
    if (gGl.solidProgram && gGl.textureProgram) {
        gGl.solidPos = glGetAttribLocation(gGl.solidProgram, "aPos");
        gGl.solidColor = glGetUniformLocation(gGl.solidProgram, "uColor");
        gGl.texturePos = glGetAttribLocation(gGl.textureProgram, "aPos");
        gGl.textureUV = glGetAttribLocation(gGl.textureProgram, "aUV");
        gGl.textureSampler = glGetUniformLocation(gGl.textureProgram, "uTex");
        glGenBuffers(1, &gGl.solidVbo);
        glGenBuffers(1, &gGl.textureVbo);
        glGenTextures(1, &gGl.texture);
        if (gGl.texture) {
            glBindTexture(GL_TEXTURE_2D, gGl.texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glBindTexture(GL_TEXTURE_2D, 0);
        }
    }
    gGl.ready = gGl.solidProgram && gGl.textureProgram && gGl.solidVbo && gGl.textureVbo && gGl.texture;
    return gGl.ready;
}

// Everything the game's renderer may rely on between two of its own frames.
struct GlStateSnapshot {
    GLint program = 0, framebuffer = 0, viewport[4] = {0, 0, 0, 0};
    GLint blendSrcRgb = 0, blendDstRgb = 0, blendSrcAlpha = 0, blendDstAlpha = 0;
    GLint activeTexture = 0, textureBindingActive = 0, textureBindingUnit0 = 0;
    GLint arrayBuffer = 0;
    GLboolean blend = GL_FALSE, depth = GL_FALSE, scissor = GL_FALSE, cull = GL_FALSE, stencil = GL_FALSE;

    void Capture() {
        glGetIntegerv(GL_CURRENT_PROGRAM, &program);
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &framebuffer);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_BLEND_SRC_RGB, &blendSrcRgb);
        glGetIntegerv(GL_BLEND_DST_RGB, &blendDstRgb);
        glGetIntegerv(GL_BLEND_SRC_ALPHA, &blendSrcAlpha);
        glGetIntegerv(GL_BLEND_DST_ALPHA, &blendDstAlpha);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTexture);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &textureBindingActive);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuffer);
        // Also remember unit 0 explicitly: we always upload on texture unit 0.
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &textureBindingUnit0);
        glActiveTexture(static_cast<GLenum>(activeTexture));
        blend = glIsEnabled(GL_BLEND);
        depth = glIsEnabled(GL_DEPTH_TEST);
        scissor = glIsEnabled(GL_SCISSOR_TEST);
        cull = glIsEnabled(GL_CULL_FACE);
        stencil = glIsEnabled(GL_STENCIL_TEST);
    }

    void Restore() const {
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(framebuffer));
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glUseProgram(static_cast<GLuint>(program));
        glBlendFuncSeparate(static_cast<GLenum>(blendSrcRgb), static_cast<GLenum>(blendDstRgb),
                            static_cast<GLenum>(blendSrcAlpha), static_cast<GLenum>(blendDstAlpha));
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(textureBindingUnit0));
        glActiveTexture(static_cast<GLenum>(activeTexture));
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(textureBindingActive));
        glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(arrayBuffer));
        if (blend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
        if (depth) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
        if (scissor) glEnable(GL_SCISSOR_TEST); else glDisable(GL_SCISSOR_TEST);
        if (cull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
        if (stencil) glEnable(GL_STENCIL_TEST); else glDisable(GL_STENCIL_TEST);
    }
};

// --- Frame statistics --------------------------------------------------------
Uint64 gStatsWindowStart = 0;
int gStatsFrames = 0;
float gFps = 0.0f;
float gFrameMs = 0.0f;

void RecordPresentedFrame() {
    const Uint64 now = SDL_GetTicksNS();
    if (gStatsWindowStart == 0) {
        gStatsWindowStart = now;
        gStatsFrames = 0;
        return;
    }
    ++gStatsFrames;
    const Uint64 elapsed = now - gStatsWindowStart;
    if (elapsed >= 500000000ull) {
        gFps = static_cast<float>(double(gStatsFrames) * 1e9 / double(elapsed));
        gFrameMs = static_cast<float>(double(elapsed) / 1e6 / double(gStatsFrames));
        gStatsWindowStart = now;
        gStatsFrames = 0;
    }
}

// --- Solid colour triangle batches -----------------------------------------
struct SolidBatch {
    std::vector<float> vertices;  // x,y pairs in NDC
    float fbWidth = 1.0f, fbHeight = 1.0f;

    void Rect(float left, float top, float right, float bottom) {
        const float x0 = left / fbWidth * 2.0f - 1.0f;
        const float x1 = right / fbWidth * 2.0f - 1.0f;
        const float y0 = 1.0f - top / fbHeight * 2.0f;
        const float y1 = 1.0f - bottom / fbHeight * 2.0f;
        vertices.insert(vertices.end(), {x0, y0, x1, y0, x0, y1, x1, y0, x1, y1, x0, y1});
    }

    void Flush(float r, float g, float b, float a) {
        if (vertices.empty()) return;
        glUseProgram(gGl.solidProgram);
        glUniform4f(gGl.solidColor, r, g, b, a);
        glBindBuffer(GL_ARRAY_BUFFER, gGl.solidVbo);
        glBufferData(GL_ARRAY_BUFFER, GLsizeiptr(vertices.size() * sizeof(float)),
                     vertices.data(), GL_DYNAMIC_DRAW);
        if (gGl.solidPos >= 0) {
            glEnableVertexAttribArray(GLuint(gGl.solidPos));
            glVertexAttribPointer(GLuint(gGl.solidPos), 2, GL_FLOAT, GL_FALSE, 0, nullptr);
            glDrawArrays(GL_TRIANGLES, 0, GLsizei(vertices.size() / 2));
            glDisableVertexAttribArray(GLuint(gGl.solidPos));
        }
        vertices.clear();
    }
};

// Appends one text line to a batch; returns the number of characters drawn.
int AppendText(SolidBatch& batch, std::string text, float x, float y, float scale, int maxChars) {
    float penX = x;
    int drawn = 0;
    for (char raw : text) {
        if (maxChars > 0 && drawn >= maxChars) break;
        if (raw == '\n') break;
        const unsigned char* rows = FindGlyph(raw);
        for (int row = 0; row < 5; ++row) {
            const unsigned char bits = rows[row];
            for (int col = 0; col < 3; ++col) {
                if (bits & (4 >> col)) {
                    const float px = penX + float(col) * scale;
                    const float py = y + float(row) * scale;
                    batch.Rect(px, py, px + scale, py + scale);
                }
            }
        }
        penX += 4.0f * scale;
        ++drawn;
    }
    return drawn;
}

float OverlayScale(int fbHeight) {
    const int scale = fbHeight / 240;
    return static_cast<float>(std::clamp(scale, 2, 6));
}

int MaxCharsForWidth(int fbWidth, float scale, float padding) {
    const float usable = std::max(16.0f, float(fbWidth) - padding * 2.0f);
    return std::max(8, int(usable / (4.0f * scale)));
}

// --- Software frame upload + blit ------------------------------------------
void BlitSoftwareFrame(const uint8_t* pixels, int width, int height, int pitchBytes) {
    if (!pixels || width <= 0 || height <= 0 || pitchBytes < width * 4) return;
    const uint8_t* source = pixels;
    if (pitchBytes != width * 4) {
        // Repack padded rows into a tight buffer (GL_UNPACK_ROW_LENGTH is ES3-only).
        gGl.staging.resize(size_t(width) * size_t(height) * 4);
        for (int row = 0; row < height; ++row) {
            std::memcpy(gGl.staging.data() + size_t(row) * size_t(width) * 4,
                        pixels + size_t(row) * size_t(pitchBytes), size_t(width) * 4);
        }
        source = gGl.staging.data();
    }
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, gGl.texture);
    if (gGl.textureWidth != width || gGl.textureHeight != height) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, source);
        gGl.textureWidth = width;
        gGl.textureHeight = height;
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, source);
    }
    // Full-screen quad; texture row 0 is the top of the picture.
    const float quad[] = {
        -1.0f,  1.0f, 0.0f, 0.0f,
         1.0f,  1.0f, 1.0f, 0.0f,
        -1.0f, -1.0f, 0.0f, 1.0f,
         1.0f,  1.0f, 1.0f, 0.0f,
         1.0f, -1.0f, 1.0f, 1.0f,
        -1.0f, -1.0f, 0.0f, 1.0f,
    };
    glUseProgram(gGl.textureProgram);
    glUniform1i(gGl.textureSampler, 0);
    glBindBuffer(GL_ARRAY_BUFFER, gGl.textureVbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_DYNAMIC_DRAW);
    if (gGl.texturePos >= 0) {
        glEnableVertexAttribArray(GLuint(gGl.texturePos));
        glVertexAttribPointer(GLuint(gGl.texturePos), 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), nullptr);
    }
    if (gGl.textureUV >= 0) {
        glEnableVertexAttribArray(GLuint(gGl.textureUV));
        glVertexAttribPointer(GLuint(gGl.textureUV), 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float),
                              reinterpret_cast<const void*>(2 * sizeof(float)));
    }
    glDrawArrays(GL_TRIANGLES, 0, 6);
    if (gGl.texturePos >= 0) glDisableVertexAttribArray(GLuint(gGl.texturePos));
    if (gGl.textureUV >= 0) glDisableVertexAttribArray(GLuint(gGl.textureUV));
}

// --- HUD -------------------------------------------------------------------
void DrawHud(int fbWidth, int fbHeight) {
    const auto& settings = GetEngineSettings();
    const float scale = OverlayScale(fbHeight);
    const float pad = 2.5f * scale;
    const float lineHeight = 7.0f * scale;

    char line1[80];
    char line2[96];
    std::snprintf(line1, sizeof(line1), "FPS %.1f  FRAME %.1f MS", gFps, gFrameMs);
    char limit[16];
    if (settings.fpsLimit > 0) std::snprintf(limit, sizeof(limit), "%d", settings.fpsLimit);
    else std::snprintf(limit, sizeof(limit), "OFF");
    std::snprintf(line2, sizeof(line2), "%s  %dX%d  CAP %s",
                  RendererBackendName(settings.renderer), fbWidth, fbHeight, limit);

    const float x = pad + pad;
    const float y = pad + pad;
    const int chars = std::max(int(std::strlen(line1)), int(std::strlen(line2)));
    const float textWidth = float(chars) * 4.0f * scale - scale;

    SolidBatch batch;
    batch.fbWidth = float(fbWidth);
    batch.fbHeight = float(fbHeight);
    batch.Rect(x - pad, y - pad, x + textWidth + pad, y + 2.0f * lineHeight + pad);
    batch.Flush(0.0f, 0.0f, 0.0f, 0.55f);

    AppendText(batch, line1, x, y, scale, 0);
    AppendText(batch, line2, x, y + lineHeight, scale, 0);
    batch.Flush(0.92f, 0.97f, 1.0f, 0.96f);
}

// --- Log panel -------------------------------------------------------------
void DrawLogOverlay(int fbWidth, int fbHeight) {
    std::deque<LogLine> snapshot;
    {
        const std::lock_guard<std::mutex> lock(gLogMutex);
        snapshot = gLogLines;
    }
    if (snapshot.empty()) return;

    const float scale = OverlayScale(fbHeight);
    const float pad = 2.5f * scale;
    const float lineHeight = 7.0f * scale;
    const int maxChars = MaxCharsForWidth(fbWidth, scale, pad * 2.0f);
    const int maxRows = std::max(4, int(float(fbHeight) * 0.34f / lineHeight));

    struct Row {
        std::string text;
        int priority;
    };
    std::vector<Row> rows;
    for (const auto& line : snapshot) {
        std::string text = line.text;
        if (text.empty()) continue;
        for (size_t start = 0; start < text.size(); start += size_t(maxChars)) {
            rows.push_back({text.substr(start, size_t(maxChars)), line.priority});
        }
    }
    if (rows.empty()) return;
    if (int(rows.size()) > maxRows) rows.erase(rows.begin(), rows.end() - maxRows);

    int widest = 0;
    for (const auto& row : rows) widest = std::max(widest, int(row.text.size()));
    const float textWidth = float(widest) * 4.0f * scale - scale;
    const float x = pad + pad;
    const float top = float(fbHeight) - pad - pad - float(rows.size()) * lineHeight;
    const float left = pad;
    const float right = std::min(float(fbWidth) - pad, x + textWidth + pad);
    const float bottom = float(fbHeight) - pad;

    SolidBatch batch;
    batch.fbWidth = float(fbWidth);
    batch.fbHeight = float(fbHeight);
    batch.Rect(left, top, right, bottom);
    batch.Flush(0.0f, 0.0f, 0.0f, 0.5f);

    // Draw each row with a colour derived from its SDL log priority.
    for (size_t i = 0; i < rows.size(); ++i) {
        const auto& row = rows[i];
        const float y = top + pad * 0.6f + float(i) * lineHeight;
        AppendText(batch, row.text, x, y, scale, 0);
        float r = 0.88f, g = 0.94f, b = 1.0f, a = 0.92f;
        if (row.priority <= SDL_LOG_PRIORITY_WARN) { r = 1.0f; g = 0.82f; b = 0.42f; }
        if (row.priority == SDL_LOG_PRIORITY_ERROR || row.priority == SDL_LOG_PRIORITY_CRITICAL) {
            r = 1.0f; g = 0.48f; b = 0.48f;
        }
        batch.Flush(r, g, b, a);
    }
}

}  // namespace

bool DrawEngineOverlays(SDL_Window* window, const uint8_t* pixels, int width, int height, int pitchBytes) {
    if (!window) return false;
    // Every call corresponds to one presented frame, so FPS can be measured here.
    RecordPresentedFrame();
    const auto& settings = GetEngineSettings();
    const bool wantsOverlay = settings.hud || settings.logOverlay;
    if (!pixels && !wantsOverlay) return true;
    if (!SDL_GL_GetCurrentContext()) return false;
    int fbWidth = 0, fbHeight = 0;
    if (!SDL_GetWindowSizeInPixels(window, &fbWidth, &fbHeight) || fbWidth <= 0 || fbHeight <= 0) return false;
    if (!EnsureGlObjects()) return false;

    GlStateSnapshot state;
    state.Capture();
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_STENCIL_TEST);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glBindFramebuffer(GL_FRAMEBUFFER, ResolveWindowFramebuffer(0));
    glViewport(0, 0, fbWidth, fbHeight);

    if (pixels) BlitSoftwareFrame(pixels, width, height, pitchBytes);
    if (settings.hud) DrawHud(fbWidth, fbHeight);
    if (settings.logOverlay) DrawLogOverlay(fbWidth, fbHeight);

    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glUseProgram(0);
    state.Restore();
    return true;
}

#else  // !__ANDROID__

bool DrawEngineOverlays(SDL_Window*, const uint8_t*, int, int, int) { return false; }

#endif

}  // namespace study::platform::sdl