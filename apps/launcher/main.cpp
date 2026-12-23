#include <SDL3/SDL.h>
#include <SDL3/SDL_main.h>
#include <sakuragl/sakuragl.h>
#include "launcher/runtime_session.h"
#include "launcher/game_config.h"
#include "compatibility/games/known_game.h"
#include "extensions/emote/psb/psb_key_resolver.h"
#include "extensions/emote/psb/psb_key_runtime.h"
#include "launcher/psb_key_settings.h"
#include "launcher/psb_key_dialog.h"
#include "io/save_directory.h"
#include "io/game_files.h"
#include "runtime/cotopha_port/legacy_window_draw.h"
#include "platform/sdl/system.h"
#include "platform/sdl/game_file_metrics.h"
#include "platform/sdl/window.h"
#include "platform/sdl/sdl_sound_player.h"
#include "platform/sdl/sdk_image_codec.h"
#include "platform/sdl/image_codec.h"
#include "platform/sdl/engine_settings.h"
#include "platform/sdl/engine_overlay.h"
#include "winedvlo/winedvlo.h"
#include "platform/android/android_game_files.h"
#include "platform/gl.h"
#include <algorithm>
#include <atomic>
#include <filesystem>
#include <fstream>
#include <string>
#include <thread>
#include <cstdio>
#include <cctype>
#include <vector>
#include <stdexcept>


SakuraGL::SGLError sglStaticInitialize() { return SakuraGL::sglErrSuccess; }
SakuraGL::SGLError sglStaticFinalize() { return SakuraGL::sglErrSuccess; }

namespace {
bool cliMode = false;
namespace fs = std::filesystem;
std::string ReadAsset(const std::string& root, const char* relative) {
    const auto path = root.empty() ? std::string(relative) : (fs::path(root) / relative).string();
    size_t size = 0;
    void* data = SDL_LoadFile(path.c_str(), &size);
    if (!data) throw std::runtime_error("Cannot read compatibility asset: " + path);
    std::string text(static_cast<const char*>(data), size);
    SDL_free(data);
    return text;
}

struct FrameCapture {
    std::string path;
    Uint64 notBefore = 0;
    bool attempted = false, saved = false;
};
struct ScheduledInput {
    double seconds = 0;
    float x = 0, y = 0;
    SDL_Keycode key = 0;
    SDL_Scancode scancode = SDL_SCANCODE_UNKNOWN;
    Uint64 releaseAt = 0;
    SDL_WindowID window = 0;
    bool pressed = false, released = false;
};
void InjectScheduledInput(std::vector<ScheduledInput>& inputs, Uint64 started) {
    const auto now = SDL_GetTicks();
    for (auto& input : inputs) {
        SDL_Event event{};
        if (!input.pressed && now - started >= input.seconds * 1000) {
            auto* window = SDL_GL_GetCurrentWindow();
            if (!window) continue;
            input.window = SDL_GetWindowID(window);
            if (input.key) {
                event.type = SDL_EVENT_KEY_DOWN;
                event.key.windowID = input.window; event.key.key = input.key;
                event.key.scancode = input.scancode; event.key.down = true;
            } else {
                int width = 0, height = 0;
                SDL_GetWindowSize(window, &width, &height);
                // Keep SDL's queried cursor state consistent with the queued
                // diagnostic events, including native hover/enter processing.
                SDL_WarpMouseInWindow(window, input.x * width, input.y * height);
                SDL_Log("Scheduled mouse target: window=%u size=%dx%d point=%.1f,%.1f at=%llu ms",
                    unsigned(input.window), width, height, double(input.x * width),
                    double(input.y * height), static_cast<unsigned long long>(now - started));
                event.type = SDL_EVENT_MOUSE_MOTION; event.motion.windowID = input.window;
                event.motion.x = input.x * width; event.motion.y = input.y * height;
                SDL_PushEvent(&event);
                event = {};
                event.type = SDL_EVENT_MOUSE_BUTTON_DOWN; event.button.windowID = input.window;
                event.button.button = SDL_BUTTON_LEFT; event.button.down = true; event.button.clicks = 1;
                event.button.x = input.x * width; event.button.y = input.y * height;
            }
            if (!SDL_PushEvent(&event)) {
                SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "Scheduled input failed: %s", SDL_GetError());
                input.pressed = input.released = true; AbortLegacyGame(); return;
            }
            input.pressed = true; input.releaseAt = now + 80;
            SDL_Log("Injected scheduled SDL %s event", input.key ? "key" : "mouse");
        } else if (input.pressed && !input.released && now >= input.releaseAt) {
            if (input.key) {
                event.type = SDL_EVENT_KEY_UP;
                event.key.windowID = input.window; event.key.key = input.key;
                event.key.scancode = input.scancode;
            } else {
                int width = 0, height = 0;
                if (auto* window = SDL_GetWindowFromID(input.window)) SDL_GetWindowSize(window, &width, &height);
                event.type = SDL_EVENT_MOUSE_BUTTON_UP; event.button.windowID = input.window;
                event.button.button = SDL_BUTTON_LEFT; event.button.clicks = 1;
                event.button.x = input.x * width; event.button.y = input.y * height;
            }
            if (!SDL_PushEvent(&event)) {
                SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "Scheduled input failed: %s", SDL_GetError());
                input.released = true; AbortLegacyGame(); return;
            }
            input.released = true;
        }
    }
}
void CaptureFrame(SDL_Window* window, void* userdata) {
    auto& capture = *static_cast<FrameCapture*>(userdata);
    if (capture.path.empty() || capture.attempted || SDL_GetTicks() < capture.notBefore) return;
    capture.attempted = true;
    studysteady::platform::RgbaImage image;
    if (!SDL_GetWindowSizeInPixels(window, &image.width, &image.height)) return;
    image.pixels.resize(size_t(image.width) * image.height * 4);
    GLint framebuffer = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &framebuffer);
    const auto drawable = SDL_GetNumberProperty(SDL_GetWindowProperties(window),
        SDL_PROP_WINDOW_UIKIT_OPENGL_FRAMEBUFFER_NUMBER, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, GLuint(drawable));
    glReadPixels(0, 0, image.width, image.height, GL_RGBA, GL_UNSIGNED_BYTE, image.pixels.data());
    glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
    const auto stride = size_t(image.width) * 4;
    for (int y = 0; y < image.height / 2; ++y)
        std::swap_ranges(image.pixels.begin() + y * stride,
            image.pixels.begin() + (y + 1) * stride,
            image.pixels.begin() + (image.height - 1 - y) * stride);
    auto* file = SDL_IOFromFile(capture.path.c_str(), "wb");
    if (file) {
        capture.saved = studysteady::platform::EncodeImage(file, image,
            studysteady::platform::ImageEncoding::png);
        if (!SDL_CloseIO(file)) capture.saved = false;
    }
    SDL_Log("Frame capture %s: %s", capture.saved ? "saved" : "failed", capture.path.c_str());
}
}

static int RunApplication(int argc, char** argv) {
    using namespace study::platform::sdl;
    // SDL_INIT_GAMEPAD：实体手柄（蓝牙/USB）事件；EGLS 不再使用虚拟鼠标。
    if (!SDL_Init(SDL_INIT_VIDEO | SDL_INIT_AUDIO | SDL_INIT_EVENTS)) {
        std::fprintf(stderr, "SDL initialization failed: %s\n", SDL_GetError());
        return 1;
    }
    // 实体手柄是可选的附加输入：单独初始化子系统，失败只记一条日志，
    // 绝不让它把整个 SDL_Init 拖垮（否则游戏会直接启动失败）。
    if (!SDL_InitSubSystem(SDL_INIT_GAMEPAD)) {
        SDL_Log("EGLS gamepad subsystem unavailable (game still runs with touch/keyboard/mouse): %s", SDL_GetError());
    }
    InstallStdoutLogging();
    // 引擎日志环：日志显示（HUD 下方日志面板）读取，同时继续转发到 logcat。
    InstallEngineLogCapture();
    SystemPaths paths;
    const char* preference = SDL_GetPrefPath("EntisGLS", "Launcher");
    if (!preference) { SDL_Quit(); return 1; }
    paths.localRoot = preference;
    SDL_free(const_cast<char*>(preference));
    paths.storageRoot = paths.localRoot;
    paths.storageRoot = SDL_GetAndroidExternalStoragePath();
    paths.localRoot = SDL_GetAndroidInternalStoragePath();
    paths.gameRoot = paths.storageRoot + "/game";
    std::wstring runtimeArguments;
    double exitAfter = 0;
    FrameCapture capture;
    std::vector<ScheduledInput> scheduledInputs;
    double captureAfter = 10;
    bool explicitGameDirectory = false, explicitLocalDirectory = false;
    bool inspectOnly = false;
    std::string explicitConfig;
    std::vector<std::string> patchArchives;
    std::optional<uint32_t> commandLineKey;
    std::optional<std::string> saveKey;
    std::string registryFile;          // --registry-file: per-game Windows registry store
    std::string logFile;               // --log-file: mirror every engine log line (启动日志)
    // 自定义字体（EGLS 1.3）：可重复传入，每个是启动器复制到应用私有目录的
    // TTF/OTF/TTC/OTC 文件绝对路径。按顺序应用，后一个覆盖前一个的同名字形。
    std::vector<std::string> userFonts;
    // EGLS 引擎设置（Engine settings）：由 GameActivity 从 "egls_engine" 偏好传入。
    study::platform::sdl::EngineSettings engineSettings;  // --renderer / --hud / --fps-limit / --log-overlay
    for (int i = 1; i < argc; ++i) {
        const std::string argument = argv[i];
        if (argument == "--legacy-local-data") { /* Accepted for older launch scripts; save location is always game/savedata. */ }
        else if (argument == "--inspect-game") { inspectOnly = true; cliMode = true; }
        else if (argument == "--trace-file-io") SetGameFileMetricsEnabled(true);
        else if (i + 1 < argc && argument == "--psb-key") {
            commandLineKey = entis::launcher::ParsePsbKey(argv[++i]);
            if (!commandLineKey) throw std::runtime_error("--psb-key requires an unsigned integer");
        } else if (i + 1 < argc && argument == "--save-psb-key") { saveKey = argv[++i]; cliMode = true; }
        else if (i + 1 < argc && argument == "--registry-file") { registryFile = argv[++i]; }
        // 启动日志：GameActivity 传入 files/logs/last-run.log，InstallEngineLogCapture
        // 之后所有引擎 / SDL 日志都会镜像到该文件，设置 →「启动日志」直接读它。
        // （之前漏掉了这个分支，--log-file 被当成未知参数让进程直接以退出码 2
        //  结束，表现就是每次启动都「启动失败」/闪退。）
        else if (i + 1 < argc && argument == "--log-file") { logFile = argv[++i]; }
        else if (i + 1 < argc && argument == "--user-font") {
            // 支持相对路径：启动器传的是应用私有目录里的绝对路径，这里统一绝对化。
            userFonts.push_back(std::filesystem::absolute(argv[++i]).lexically_normal().string());
        }
        else if (i + 1 < argc && argument == "--renderer") {
            // 渲染器：opengl（默认，OpenGL ES 3.0 硬件）/ software（CPU 软件光栅器）
            // 启动器不再暴露这个开关，保留参数仅用于诊断。
            const std::string backend = argv[++i];
            if (backend == "software") engineSettings.renderer = study::platform::sdl::RendererBackend::kSoftware;
            else engineSettings.renderer = study::platform::sdl::RendererBackend::kOpenGLES;
        } else if (i + 1 < argc && argument == "--hud") { engineSettings.hud = std::atoi(argv[++i]) != 0; }
        else if (i + 1 < argc && argument == "--fps-limit") {
            // 帧数限制：0 = 关闭（不限帧），其余为每秒帧数上限
            engineSettings.fpsLimit = std::atoi(argv[++i]);
            if (engineSettings.fpsLimit < 0) engineSettings.fpsLimit = 0;
            if (engineSettings.fpsLimit > 240) engineSettings.fpsLimit = 240;
        } else if (i + 1 < argc && argument == "--log-overlay") { engineSettings.logOverlay = std::atoi(argv[++i]) != 0; }
        else if (i + 1 < argc && argument == "--config") explicitConfig = argv[++i];
        // 汉化配套补丁包（euphoria_sc.pack 等），可重复传入；注入为最高
        // 优先级 archive，汉化资源覆盖原版。
        else if (i + 1 < argc && argument == "--patch-archive") patchArchives.emplace_back(argv[++i]);
        else if (argument == "--self-test" || argument == "--window-probe" ||
            argument == "--emote-probe" || argument == "--image-export-probe" ||
            argument == "--opening-probe") {
            runtimeArguments.assign(argument.begin(), argument.end()); cliMode = true;
        } else if (i + 1 < argc && argument == "--exit-after") {
            exitAfter = std::stod(argv[++i]); cliMode = true;
        } else if (i + 1 < argc && argument == "--capture-frame") {
            capture.path = std::filesystem::absolute(argv[++i]).string();
        } else if (i + 1 < argc && argument == "--capture-after") {
            captureAfter = std::stod(argv[++i]);
        } else if (i + 1 < argc && argument == "--click-at") {
            ScheduledInput input;
            if (std::sscanf(argv[++i], "%lf,%f,%f", &input.seconds, &input.x, &input.y) != 3 ||
                input.seconds < 0 || input.x < 0 || input.x > 1 || input.y < 0 || input.y > 1)
                throw std::runtime_error("--click-at expects seconds,x,y with normalized coordinates");
            scheduledInputs.push_back(input);
        } else if (i + 1 < argc && argument == "--key-at") {
            ScheduledInput input; char key[32]{};
            if (std::sscanf(argv[++i], "%lf,%31s", &input.seconds, key) != 2 || input.seconds < 0)
                throw std::runtime_error("--key-at expects seconds,enter|escape|space");
            const std::string name = key;
            if (name == "enter") { input.key = SDLK_RETURN; input.scancode = SDL_SCANCODE_RETURN; }
            else if (name == "escape") { input.key = SDLK_ESCAPE; input.scancode = SDL_SCANCODE_ESCAPE; }
            else if (name == "space") { input.key = SDLK_SPACE; input.scancode = SDL_SCANCODE_SPACE; }
            else throw std::runtime_error("Unknown scheduled key");
            scheduledInputs.push_back(input);
        } else if (i + 1 < argc && (argument == "--game-dir" || argument == "--assets-dir" ||
                   argument == "--storage-dir" || argument == "--local-dir")) {
            const auto path = std::filesystem::absolute(argv[++i]).lexically_normal().string();
            if (argument == "--game-dir") { paths.gameRoot = path; explicitGameDirectory = true; }
            else if (argument == "--assets-dir") paths.assetsRoot = path;
            else if (argument == "--storage-dir") paths.storageRoot = path;
            else { paths.localRoot = path; explicitLocalDirectory = true; }
        } else {
            // 未知参数不再终止进程：只记一条警告并忽略，避免 Java 启动器与原生
            // 运行时版本不一致时（多了个新参数）整个游戏都起不来。
            SDL_LogWarn(SDL_LOG_CATEGORY_APPLICATION, "Ignoring unknown argument: %s", argv[i]);
        }
    }
    const fs::path applicationData = paths.localRoot;
    fs::create_directories(applicationData);
    if (!logFile.empty()) {
        fs::create_directories(fs::path(logFile).parent_path());
        study::platform::sdl::SetEngineLogFilePath(logFile.c_str());
        SDL_Log("EGLS startup log: %s", logFile.c_str());
    }
    // WineDvlo（Win64x + Codes32）原生运行时的启动入口：注册虚拟 Win64x DLL
    // 导出表（Win64x），并打开本游戏专属的 Codes32 注册表（每款游戏一份文本
    // 存储，位于应用私有目录；启动器通过 --registry-file 传入，缺省则仅存内存）。
    study::winedvlo::Initialize(registryFile.c_str());
    // 引擎设置：渲染器 / HUD / 帧数限制 / 日志显示 一次性写入全局运行时设置。
    study::platform::sdl::SetEngineSettings(engineSettings);
    SDL_Log("EGLS engine settings: renderer=%s hud=%d fps_limit=%d log_overlay=%d",
        study::platform::sdl::RendererBackendName(engineSettings.renderer), int(engineSettings.hud),
        engineSettings.fpsLimit, int(engineSettings.logOverlay));
    ConfigureAndroidGameFiles(paths.gameRoot);
    struct GameFilesSession { ~GameFilesSession() { entis::io::SetBackend({}, {}); } } gameFilesSession;
    const bool knownStudySteady = study::launcher::IsKnownStudySteady(paths.gameRoot);
    entis::launcher::GameLaunchConfig game;
    try { game = entis::launcher::DiscoverGame(paths.gameRoot, explicitConfig, patchArchives); }
    catch (const entis::launcher::ConfigError&) {
        // NOA-only imports made by old APKs have no Windows executable/config.
        // Never replace a user's invalid XML or explicit selection with a template.
        bool hasConfiguration = !explicitConfig.empty() || entis::io::Stat(fs::path(paths.gameRoot) / "entis-launcher.xml").kind != entis::io::FileInfo::Kind::Missing ||
            entis::io::Stat(fs::path(paths.gameRoot) / "cotopha.xml").kind != entis::io::FileInfo::Kind::Missing;
        if (entis::io::Stat(paths.gameRoot).kind == entis::io::FileInfo::Kind::Directory) for (const auto& entry : entis::io::List(paths.gameRoot)) {
            auto extension = fs::u8path(entry.name).extension().string();
            std::transform(extension.begin(), extension.end(), extension.begin(), [](unsigned char c) { return char(std::tolower(c)); });
            if (extension == ".exe") hasConfiguration = true;
        }
        if (!knownStudySteady || hasConfiguration) throw;
        game = entis::launcher::NormalizeGameConfig(paths.gameRoot,
            ReadAsset(paths.assetsRoot, "compatibility/study-steady-r18.xml"), "verified study-steady-r18 compatibility template");
    }
    if (knownStudySteady && game.compatibilityProfile.empty()) game.compatibilityProfile = "study-steady-r18";
    if (knownStudySteady && game.compatibilityProfile == "study-steady-r18" && !game.explicitGameId) game.gameId = "study-steady-r18";
    paths.localRoot = (applicationData / "games" / game.gameId).string();
    SDL_Log("Game: %s; id=%s; entry=%s; profile=%s; source=%s; saves=%s/savedata",
        game.title.c_str(), game.gameId.c_str(), game.entryScript.c_str(), game.compatibilityProfile.c_str(),
        game.configSource.c_str(), paths.gameRoot.c_str());
    for (const auto& warning : game.warnings) SDL_LogWarn(SDL_LOG_CATEGORY_APPLICATION, "%s", warning.c_str());
    {
        // A declared Windows module has no Android equivalent yet. Name it up
        // front so the missing adapter is identifiable without a log capture.
        std::string skipped;
        for (const auto& warning : game.warnings)
            if (warning.find("Windows module") != std::string::npos) skipped += warning + "\n";
        if (!skipped.empty())
            SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_INFORMATION, "AaIi", skipped.c_str(), nullptr);
    }
    if (inspectOnly) { std::puts(game.normalizedXml.c_str()); SDL_Quit(); return 0; }
    if (saveKey) {
        entis::launcher::WritePsbKeyOverride(paths.localRoot,
            entis::launcher::ParsePsbKey(*saveKey == "auto" ? "" : *saveKey));
        SDL_Log("Per-game PSB override %s", *saveKey == "auto" ? "cleared" : "saved");
        SDL_Quit(); return 0;
    }
    auto selectedKey = commandLineKey ? commandLineKey : entis::launcher::ReadPsbKeyOverride(paths.localRoot);
    if (!selectedKey) selectedKey = game.psbKey;
    entis::launcher::SetGamePsbKeyResolver(std::make_shared<entis::launcher::PsbKeyResolver>(paths.gameRoot, paths.localRoot, selectedKey));
    SDL_Log("PSB parameter mode: %s", selectedKey ? "explicit override" : "automatic driver discovery");
    fs::create_directories(paths.localRoot);
    entis::launcher::PrepareSaveDirectory(paths.gameRoot);
    // 自定义字体：用户在 EGLS「设置 → 自定义字体」里导入的文件路径。
    // 只记进启动配置，真正的注册发生在引擎字体库初始化之后（runtime_session）。
    game.userFonts = userFonts;
    // Codes32 自动注册：启动游戏时把本游戏的路径类键值写进注册表，并把游戏
    // 目录里的 *.reg 文件自动合并进来（手动注册表在 EGLS 界面的「注册表」里）。
    study::winedvlo::AutoRegisterRegistry(paths.gameRoot.c_str(), paths.localRoot.c_str());

    if (!ConfigureSystemPaths(paths)) { SDL_Quit(); return 2; }
    SakuraGL::Initialize();
    SakuraGL::RegisterSDLSoundPlayer();
    SakuraGL::RegisterSDLImageDecoder();
    SetWindowDrawHandler(&StudySteadyDrawWindow);
    std::atomic<bool> finished{false};
    int result = 1;
    std::string runtimeError;
    std::thread runtime([&] {
        try { result = RunLegacyGame(runtimeArguments.c_str(), &game); runtimeError = LegacyGameLastError(); }
        catch (const std::exception& error) {
            runtimeError = error.what();
            SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "Runtime exception: %s", error.what());
        }
        SSystem::SThread::ReleaseLocalStorage();
        finished.store(true, std::memory_order_release);
    });
    const Uint64 started = SDL_GetTicks();
    capture.notBefore = started + Uint64(std::max(0.0, captureAfter) * 1000);
    SetFrameObserver(CaptureFrame, &capture);
    bool aborting = false;
    bool psbFailure = false;
    while (!finished.load(std::memory_order_acquire)) {
        InjectScheduledInput(scheduledInputs, started);
        SDL_Event event;
        while (SDL_PollEvent(&event)) {
            if (event.type == SDL_EVENT_QUIT) {
                AbortLegacyGame(); aborting = true;
            }
            ProcessWindowEvent(event);
        }
        // Keep servicing GL destruction/queued calls even after closing a window.
        DrawWindows();
        if (!psbFailure && entis::launcher::HasGamePsbKeyError()) {
            psbFailure = true;
            AbortLegacyGame();
        }
        if (!aborting && exitAfter > 0 && SDL_GetTicks() - started >= exitAfter * 1000) {
            AbortLegacyGame(); aborting = true;
        }
        SDL_Delay(1);
    }
    runtime.join();
    if (entis::launcher::HasGamePsbKeyError()) {
        psbFailure = true;
        runtimeError = entis::launcher::GamePsbKeyError();
        result = 40;
        SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "%s", runtimeError.c_str());
    }
    entis::launcher::SetGamePsbKeyResolver(nullptr);
    SetFrameObserver(nullptr, nullptr);
    SetWindowDrawHandler(nullptr);
    SakuraGL::Finalize();
    CollectRetiredWindows();
    if (result && (!aborting || psbFailure) && !cliMode) {
        if (runtimeError.empty()) runtimeError = "Runtime returned error " + std::to_string(result);
        const std::string message = game.title + "\n" + runtimeError + (psbFailure
            ? "\nAdd the original E-mote driver to this game's folder, or set its PSB key in this game's settings."
            : "\nAaIi supports the traditional Cotopha CSX runtime. A game may require additional native adapters or plugins.");
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "AaIi", message.c_str(), nullptr);
    }
    SDL_Quit();
    return result;
}

int main(int argc, char** argv) {
    try { return RunApplication(argc, argv); }
    catch (const std::exception& error) {
        SDL_LogError(SDL_LOG_CATEGORY_APPLICATION, "AaIi: %s", error.what());
        if (SDL_WasInit(SDL_INIT_VIDEO) && !cliMode)
            SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "AaIi", error.what(), nullptr);
        SDL_Quit();
        return 1;
    }
}
