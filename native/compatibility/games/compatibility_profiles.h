#pragma once
#include <string>

namespace study::launcher {

// Select only non-cryptographic compatibility behavior before the game worker.
bool ConfigureCompatibility(const std::string& profileId);
std::string ActiveCompatibilityProfile();

// Profile IDs come from the launcher config's explicit or verified selection.
// An empty profile has no game-specific fonts, aliases, or resource requirements.
bool ApplyCompatibilityFonts(const std::string& profileId);
bool CheckCompatibilityFonts(const std::string& profileId);

// Windows-era Japanese face names ("ＭＳ ゴシック" and friends) are never
// installed on Android. Register the bundled CJK face and alias those names to
// it so script text can be rasterized instead of failing at the first message.
bool ApplyJapaneseFontFallback();

} // namespace study::launcher
