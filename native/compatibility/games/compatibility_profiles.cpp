#include "compatibility/games/compatibility_profiles.h"
#include "platform/log.h"
#include "platform/sdl/game_font_aliases.h"
#include "platform/sdl/opentype_font.h"
#include <mutex>

namespace study::launcher {
namespace {
constexpr char studySteadyProfile[] = "study-steady-r18";
constexpr wchar_t traditionalChineseFamily[] = L"Noto Serif CJK TC";
std::mutex profileMutex;
std::string activeProfile;

bool KnownProfile(const std::string& id) {
    return id.empty() || id == studySteadyProfile;
}
} // namespace

bool ConfigureCompatibility(const std::string& profileId) {
    if (!KnownProfile(profileId)) return false;
    std::lock_guard<std::mutex> lock(profileMutex);
    activeProfile = profileId;
    return true;
}

std::string ActiveCompatibilityProfile() {
    std::lock_guard<std::mutex> lock(profileMutex);
    return activeProfile;
}

bool ApplyCompatibilityFonts(const std::string& profileId) {
    using namespace study::platform;
    using namespace study::platform::sdl;
    if (profileId.empty()) return true;
    if (!KnownProfile(profileId)) return false;
    // The original bitmap fonts remain registered by this game's own SDK XML.
    // These aliases only fill absent names; explicit configuration always wins.
    if (!RegisterFontAlias(L"Default", L"MsgFont") ||
        !RegisterFontAlias(L"@Default", L"@MsgFont")) {
        LogWrite(LogPriority::Error, "EntisGLS",
                 "study-steady-r18 profile: configured MsgFont/@MsgFont bitmap fonts are unavailable");
        return false;
    }
    if (HasStockFont(traditionalChineseFamily)) return true;
    // This optional, separately licensed compatibility asset also supports
    // existing Android imports containing only NOA archives. A generic game
    // never reads it and building the launcher does not require it.
    for (const auto* path : {L"assets://fonts/NotoSerifCJKtc-Bold.otf",
                            L"storage://game/SETUP_ZHTW/NotoSerifCJKtc-Bold.otf"}) {
        if (RegisterOpenTypeFont(path, traditionalChineseFamily).loaded) return true;
    }
    LogWrite(LogPriority::Warn, "EntisGLS",
             "study-steady-r18 profile: Traditional Chinese requires Noto Serif CJK TC; "
             "provide the game's SETUP_ZHTW font or the optional compatibility font asset");
    // The Japanese game does not need this font. Do not reject every language
    // because an optional localization font is absent from a generic build.
    return true;
}

bool ApplyJapaneseFontFallback() {
    using namespace study::platform;
    using namespace study::platform::sdl;
    if (!HasStockFont(traditionalChineseFamily)) {
        for (const auto* path : {L"assets://fonts/NotoSerifCJKtc-Bold.otf",
                                L"storage://game/SETUP_ZHTW/NotoSerifCJKtc-Bold.otf"}) {
            if (RegisterOpenTypeFont(path, traditionalChineseFamily).loaded) break;
        }
    }
    if (!HasStockFont(traditionalChineseFamily)) {
        LogWrite(LogPriority::Warn, "EntisGLS",
                 "Japanese font fallback unavailable: no bundled CJK face was registered");
        return false;
    }
    // The original games select Win32 bitmap-era faces by name; only the face
    // name reaches the rasterizer, so every likely spelling is aliased.
    static const wchar_t* const faces[] = {
        L"ＭＳ ゴシック", L"ＭＳ 明朝", L"ＭＳ Ｐゴシック", L"ＭＳ Ｐ明朝",
        L"ＭＳ ゴシック体", L"メイリオ", L"游ゴシック", L"游明朝", L"ＭＥＩＲＹＯ",
        L"MS Gothic", L"MS Mincho", L"MS PGothic", L"MS PMincho",
        L"Meiryo", L"Yu Gothic", L"Yu Mincho", L"Gothic", L"Mincho",
        L"Default", L"MsgFont",
    };
    for (const auto* face : faces) {
        if (!RegisterFontAlias(face, traditionalChineseFamily)) return false;
        std::wstring vertical = L"@";
        vertical += face;
        if (!RegisterFontAlias(vertical.c_str(), traditionalChineseFamily)) return false;
    }
    return true;
}

bool CheckCompatibilityFonts(const std::string& profileId) {
    using namespace study::platform::sdl;
    if (profileId.empty()) return true;
    if (!KnownProfile(profileId)) return false;
    const std::vector<uint32_t> japanese{L'A', L'あ', L'日'};
    return CheckFontAlias(L"Default", L"MsgFont", japanese) &&
           CheckFontAlias(L"@Default", L"@MsgFont", japanese) &&
           CheckOpenTypeFont(traditionalChineseFamily,
                             {L'名', L'姓', L'樹', L'和', L'說', L'腳', L'夠', L'，', L'。', L'「', L'」'},
                             {L' ', L'　'});
}
} // namespace study::launcher
