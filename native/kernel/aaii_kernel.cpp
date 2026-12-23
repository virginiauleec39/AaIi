#include "kernel/aaii_kernel.h"

#include <algorithm>
#include <cctype>

namespace aaii::kernel {
namespace {

std::string Lower(std::string text) {
    for (char &c : text) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return text;
}

bool EndsWith(const std::string &text, const std::string &suffix) {
    return text.size() >= suffix.size() &&
           text.compare(text.size() - suffix.size(), suffix.size(), suffix) == 0;
}

std::string Stem(const std::string &filename) {
    const auto dot = filename.rfind('.');
    return dot == std::string::npos ? filename : filename.substr(0, dot);
}

// 汉化标记（小写）。短标记 sc/tc/cn/tw 要求前面有分隔符，避免
// scene.exe / music.exe 这类原版名被误判；强标记允许直接粘在游戏名后。
const char *kStrongMarkers[] = {"chs", "cht", "gbk", "gb2312", "big5",
                                "zhs", "zht", "zh-cn", "zh-tw", "chinese"};
const char *kShortMarkers[] = {"sc", "tc", "cn", "tw", "zh"};

bool IsSeparator(char c) {
    return c == '_' || c == '-' || c == '.' || c == ' ' || c == '[' || c == '(';
}

// 标记之后允许跟版本号/后缀：.0110、_v2、-1.10、_fix、0110 等，
// 但不能再跟字母（chsabc 不是汉化标记）。
bool TailAllowed(const std::string &stem, std::size_t pos) {
    if (pos >= stem.size()) return true;
    const char c = stem[pos];
    if (std::isdigit(static_cast<unsigned char>(c))) return true;
    if (c == ']' || c == ')') return true;
    if (IsSeparator(c)) {
        // 分隔符后可以是版本号、v+版本号或 fix/final 等后缀词。
        return true;
    }
    return false;
}

// 返回标记在主名中的起始位置，找不到返回 npos。
std::size_t MarkerPosition(const std::string &stemLower) {
    std::size_t best = std::string::npos;
    auto consider = [&](const char *marker, bool needSeparator) {
        const std::string m(marker);
        std::size_t at = 0;
        while ((at = stemLower.find(m, at)) != std::string::npos) {
            const bool beforeOk = at == 0 || IsSeparator(stemLower[at - 1]) ||
                                  (!needSeparator && std::isalnum(static_cast<unsigned char>(stemLower[at - 1])));
            if (beforeOk && TailAllowed(stemLower, at + m.size())) {
                if (best == std::string::npos || at < best) best = at;
                return;
            }
            at += 1;
        }
    };
    for (const char *m : kStrongMarkers) consider(m, false);
    for (const char *m : kShortMarkers) consider(m, true);
    return best;
}

} // namespace

bool IsChinesePatchExe(const std::string &filename) {
    if (filename.find('/') != std::string::npos ||
        filename.find('\\') != std::string::npos)
        return false;
    const std::string lower = Lower(filename);
    if (!EndsWith(lower, ".exe")) return false;
    return MarkerPosition(Stem(lower)) != std::string::npos;
}

std::vector<std::string> PatchCompanions(const std::vector<std::string> &names,
                                         const std::string &patchExe) {
    const std::string stem = Lower(Stem(patchExe));
    std::vector<std::string> out;
    for (const std::string &name : names) {
        if (name.find('/') != std::string::npos) continue;
        const std::string lower = Lower(name);
        if (Lower(Stem(name)) != stem) continue;
        if (EndsWith(lower, ".pack") || EndsWith(lower, ".dll") ||
            EndsWith(lower, ".noa") || EndsWith(lower, ".ain"))
            out.push_back(name);
    }
    std::sort(out.begin(), out.end());
    return out;
}

std::string OriginalExe(const std::vector<std::string> &names,
                        const std::string &patchExe) {
    const std::string stemLower = Lower(Stem(patchExe));
    const std::size_t at = MarkerPosition(stemLower);
    if (at == std::string::npos) return {};
    std::string base = stemLower.substr(0, at);
    while (!base.empty() && IsSeparator(base.back())) base.pop_back();
    if (base.empty()) return {};
    for (const std::string &name : names) {
        if (name.find('/') != std::string::npos) continue;
        const std::string lower = Lower(name);
        if (EndsWith(lower, ".exe") && Stem(lower) == base) return name;
    }
    return {};
}

} // namespace aaii::kernel
