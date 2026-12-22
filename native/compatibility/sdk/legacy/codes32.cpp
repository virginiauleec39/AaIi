#include "codes32.h"

#include <algorithm>
#include <cctype>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <map>
#include <mutex>
#include <sstream>
#include <string>
#include <utility>
#include <vector>

namespace study::win32rt {
namespace {

// --- UTF helpers -----------------------------------------------------------

void AppendUtf8(std::string &out, uint32_t cp) {
    if (cp <= 0x7f) out += char(cp);
    else if (cp <= 0x7ff) {
        out += char(0xc0 | (cp >> 6));
        out += char(0x80 | (cp & 0x3f));
    } else if (cp <= 0xffff) {
        out += char(0xe0 | (cp >> 12));
        out += char(0x80 | ((cp >> 6) & 0x3f));
        out += char(0x80 | (cp & 0x3f));
    } else {
        out += char(0xf0 | (cp >> 18));
        out += char(0x80 | ((cp >> 12) & 0x3f));
        out += char(0x80 | ((cp >> 6) & 0x3f));
        out += char(0x80 | (cp & 0x3f));
    }
}

// Decodes one UTF-8 code point; advances `i`. Invalid bytes become U+FFFD.
uint32_t NextUtf8(const std::string &text, size_t &i) {
    const unsigned char lead = static_cast<unsigned char>(text[i]);
    auto cont = [&](size_t k) {
        return k < text.size() && (static_cast<unsigned char>(text[k]) & 0xc0) == 0x80;
    };
    if (lead < 0x80) { ++i; return lead; }
    if ((lead & 0xe0) == 0xc0 && cont(i + 1)) {
        uint32_t cp = ((lead & 0x1f) << 6) | (static_cast<unsigned char>(text[i + 1]) & 0x3f);
        i += 2; return cp;
    }
    if ((lead & 0xf0) == 0xe0 && cont(i + 1) && cont(i + 2)) {
        uint32_t cp = ((lead & 0x0f) << 12) | ((static_cast<unsigned char>(text[i + 1]) & 0x3f) << 6) |
                      (static_cast<unsigned char>(text[i + 2]) & 0x3f);
        i += 3; return cp;
    }
    if ((lead & 0xf8) == 0xf0 && cont(i + 1) && cont(i + 2) && cont(i + 3)) {
        uint32_t cp = ((lead & 0x07) << 18) | ((static_cast<unsigned char>(text[i + 1]) & 0x3f) << 12) |
                      ((static_cast<unsigned char>(text[i + 2]) & 0x3f) << 6) |
                      (static_cast<unsigned char>(text[i + 3]) & 0x3f);
        i += 4; return cp;
    }
    ++i; return 0xfffd;
}

std::string LowerAscii(const std::string &text) {
    std::string out = text;
    for (char &c : out) if (c >= 'A' && c <= 'Z') c = char(c - 'A' + 'a');
    return out;
}

std::vector<std::string> SplitPath(const std::string &path) {
    std::vector<std::string> parts;
    std::string current;
    for (char c : path) {
        if (c == '\\' || c == '/') {
            if (!current.empty()) parts.push_back(current);
            current.clear();
        } else current += c;
    }
    if (!current.empty()) parts.push_back(current);
    return parts;
}

std::string Trim(const std::string &text) {
    size_t begin = 0, end = text.size();
    while (begin < end && (text[begin] == ' ' || text[begin] == '\t' || text[begin] == '\r')) ++begin;
    while (end > begin && (text[end - 1] == ' ' || text[end - 1] == '\t' || text[end - 1] == '\r')) --end;
    return text.substr(begin, end - begin);
}

std::string Escape(const std::string &text) {
    std::string out;
    for (unsigned char c : text) {
        switch (c) {
        case '\\': out += "\\\\"; break;
        case '"': out += "\\\""; break;
        case '\n': out += "\\n"; break;
        case '\r': out += "\\r"; break;
        case '\t': out += "\\t"; break;
        default:
            if (c < 0x20) {
                char buf[8];
                std::snprintf(buf, sizeof(buf), "\\x%02x", c);
                out += buf;
            } else out += char(c);
        }
    }
    return out;
}

std::string Unescape(const std::string &text) {
    std::string out;
    for (size_t i = 0; i < text.size(); ++i) {
        if (text[i] != '\\' || i + 1 >= text.size()) { out += text[i]; continue; }
        const char next = text[++i];
        switch (next) {
        case 'n': out += '\n'; break;
        case 'r': out += '\r'; break;
        case 't': out += '\t'; break;
        case '\\': out += '\\'; break;
        case '"': out += '"'; break;
        case 'x':
            if (i + 2 < text.size() && std::isxdigit(static_cast<unsigned char>(text[i + 1])) &&
                std::isxdigit(static_cast<unsigned char>(text[i + 2]))) {
                const std::string hex = text.substr(i + 1, 2);
                out += char(std::strtoul(hex.c_str(), nullptr, 16));
                i += 2;
            } else out += 'x';
            break;
        default: out += next; break;
        }
    }
    return out;
}

std::string HexEncode(const std::vector<uint8_t> &bytes) {
    static const char digits[] = "0123456789abcdef";
    std::string out;
    out.reserve(bytes.size() * 2);
    for (uint8_t b : bytes) { out += digits[b >> 4]; out += digits[b & 15]; }
    return out;
}

bool HexDecode(const std::string &hex, std::vector<uint8_t> *bytes) {
    bytes->clear();
    if (hex.size() % 2) return false;
    for (size_t i = 0; i < hex.size(); i += 2) {
        const auto hi = static_cast<unsigned char>(hex[i]), lo = static_cast<unsigned char>(hex[i + 1]);
        auto nibble = [](unsigned char c) -> int {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return c - 'a' + 10;
            if (c >= 'A' && c <= 'F') return c - 'A' + 10;
            return -1;
        };
        const int h = nibble(hi), l = nibble(lo);
        if (h < 0 || l < 0) return false;
        bytes->push_back(static_cast<uint8_t>((h << 4) | l));
    }
    return true;
}

// --- Store -----------------------------------------------------------------

struct RegistryValue {
    std::string name;          // original spelling; "" is the default value
    uint32_t type = kRegBinary;
    std::vector<uint8_t> data; // raw Win32 byte layout (strings are UTF-16LE)
};

struct RegistryKey {
    std::string displayPath; // e.g. "HKEY_CURRENT_USER\Software\EGLS"
    std::vector<std::string> subKeys;
    std::vector<RegistryValue> values; // keeps insertion order, lookups ignore case
};

struct State {
    std::recursive_mutex mutex;
    std::map<std::string, RegistryKey> keys; // lowercase path -> key
    std::map<uint32_t, std::string> handles; // opened handle -> lowercase path
    uint32_t nextHandle = 0x45470001u;       // 'EG'; avoids clashing with HKEY_* roots
    std::string path;
    bool loadedFromDisk = false;
};

State &Store() {
    static State instance;
    return instance;
}

const char *RootName(uint32_t handle) {
    switch (handle) {
    case kHkeyClassesRoot: return "HKEY_CLASSES_ROOT";
    case kHkeyCurrentUser: return "HKEY_CURRENT_USER";
    case kHkeyLocalMachine: return "HKEY_LOCAL_MACHINE";
    case kHkeyUsers: return "HKEY_USERS";
    case kHkeyCurrentConfig: return "HKEY_CURRENT_CONFIG";
    default: return nullptr;
    }
}

RegistryKey &EnsureKeyLocked(State &s, const std::string &lowerPath, const std::string &displayPath) {
    auto found = s.keys.find(lowerPath);
    if (found != s.keys.end()) return found->second;
    RegistryKey key;
    key.displayPath = displayPath;
    return s.keys.emplace(lowerPath, std::move(key)).first->second;
}

void EnsureRootsLocked(State &s) {
    for (uint32_t root : {kHkeyClassesRoot, kHkeyCurrentUser, kHkeyLocalMachine, kHkeyUsers, kHkeyCurrentConfig}) {
        const std::string name = RootName(root);
        EnsureKeyLocked(s, LowerAscii(name), name);
    }
}

bool ResolveHandleLocked(State &s, uint32_t handle, std::string *lowerPath) {
    if (const char *root = RootName(handle)) { *lowerPath = LowerAscii(root); return true; }
    const auto found = s.handles.find(handle);
    if (found == s.handles.end()) return false;
    *lowerPath = found->second;
    return true;
}

std::string DisplayPathFor(const State &s, const std::string &lowerPath) {
    const auto found = s.keys.find(lowerPath);
    return found == s.keys.end() ? lowerPath : found->second.displayPath;
}

// Walks `subKey` from `parentLower`, optionally creating missing keys.
bool WalkLocked(State &s, const std::string &parentLower, const std::string &subKey,
                bool create, std::string *resultLower, bool *createdAny) {
    std::string lower = parentLower;
    std::string display = DisplayPathFor(s, parentLower);
    std::vector<std::string> parts = SplitPath(subKey);
    if (createdAny) *createdAny = false;
    for (const auto &part : parts) {
        if (part == ".") continue;
        if (part == "..") {
            // Not a Win32 registry concept, but harmless and keeps paths tidy.
            const auto slash = lower.rfind('\\');
            const auto rootSlash = std::string(RootName(kHkeyClassesRoot)).size();
            if (slash != std::string::npos && slash > rootSlash) { lower.resize(slash); display.resize(display.rfind('\\')); }
            continue;
        }
        RegistryKey &parent = s.keys[lower];
        const std::string partLower = LowerAscii(part);
        std::string match;
        for (const auto &child : parent.subKeys) {
            if (LowerAscii(child) == partLower) { match = child; break; }
        }
        if (match.empty()) {
            if (!create) return false;
            parent.subKeys.push_back(part);
            match = part;
            if (createdAny) *createdAny = true;
        }
        lower += "\\" + partLower;
        display += "\\" + match;
        EnsureKeyLocked(s, lower, display);
    }
    *resultLower = lower;
    return true;
}

RegistryValue *FindValueLocked(RegistryKey &key, const std::string &name) {
    const std::string wanted = LowerAscii(name);
    for (auto &value : key.values)
        if (LowerAscii(value.name) == wanted) return &value;
    return nullptr;
}

bool LoadFileLocked(State &s, const std::string &path) {
    std::ifstream input(path, std::ios::binary);
    if (!input.is_open()) return false;
    std::ostringstream buffer;
    buffer << input.rdbuf();
    std::string text = buffer.str();
    if (text.size() >= 3 && static_cast<unsigned char>(text[0]) == 0xef &&
        static_cast<unsigned char>(text[1]) == 0xbb && static_cast<unsigned char>(text[2]) == 0xbf)
        text.erase(0, 3);
    s.keys.clear();
    EnsureRootsLocked(s);
    std::string current;
    std::istringstream lines(text);
    std::string line;
    while (std::getline(lines, line)) {
        line = Trim(line);
        if (line.empty() || line[0] == ';' || line[0] == '#') continue;
        if (line.front() == '[' && line.back() == ']') {
            const std::vector<std::string> parts = SplitPath(line.substr(1, line.size() - 2));
            if (parts.empty()) { current.clear(); continue; }
            // Match the root name case-insensitively against the canonical roots.
            std::string rootLower = LowerAscii(parts[0]);
            bool knownRoot = false;
            for (const char *root : {"hkey_classes_root", "hkey_current_user", "hkey_local_machine",
                                     "hkey_users", "hkey_current_config"}) {
                if (rootLower == root) { knownRoot = true; break; }
            }
            if (!knownRoot) { current.clear(); continue; }
            std::string lower = rootLower;
            std::string display = DisplayPathFor(s, lower);
            EnsureKeyLocked(s, lower, display);
            for (size_t i = 1; i < parts.size(); ++i) {
                RegistryKey &parent = s.keys[lower];
                std::string childLower = LowerAscii(parts[i]);
                bool exists = false;
                for (const auto &child : parent.subKeys) if (LowerAscii(child) == childLower) exists = true;
                if (!exists) parent.subKeys.push_back(parts[i]);
                lower += "\\" + childLower;
                display += "\\" + parts[i];
                EnsureKeyLocked(s, lower, display);
            }
            current = lower;
            continue;
        }
        if (current.empty()) continue;
        // "name"=<type>:<payload>
        if (line.front() != '"') continue;
        size_t nameEnd = 1;
        std::string nameRaw;
        while (nameEnd < line.size()) {
            if (line[nameEnd] == '\\' && nameEnd + 1 < line.size()) {
                nameRaw += line[nameEnd]; nameRaw += line[nameEnd + 1]; nameEnd += 2; continue;
            }
            if (line[nameEnd] == '"') break;
            nameRaw += line[nameEnd]; ++nameEnd;
        }
        if (nameEnd >= line.size()) continue;
        const size_t equals = line.find('=', nameEnd + 1);
        if (equals == std::string::npos) continue;
        const std::string name = Unescape(nameRaw);
        const std::string payload = Trim(line.substr(equals + 1));
        const size_t colon = payload.find(':');
        if (colon == std::string::npos) continue;
        uint32_t type = 0;
        try { type = static_cast<uint32_t>(std::stoul(payload.substr(0, colon))); } catch (...) { continue; }
        const std::string body = payload.substr(colon + 1);
        RegistryValue value;
        value.name = name;
        value.type = type;
        switch (type) {
        case kRegSz:
        case kRegExpandSz:
            if (body.size() < 2 || body.front() != '"' || body.back() != '"') continue;
            value.data = RegistryEncodeSz(Unescape(body.substr(1, body.size() - 2)));
            break;
        case kRegDword: {
            uint32_t number = 0;
            try { number = static_cast<uint32_t>(std::stoull(body, nullptr, 0)); } catch (...) { continue; }
            value.data = RegistryEncodeDword(number);
            break;
        }
        case kRegQword: {
            uint64_t number = 0;
            try { number = std::stoull(body, nullptr, 0); } catch (...) { continue; }
            value.data.resize(8);
            for (int i = 0; i < 8; ++i) value.data[size_t(i)] = uint8_t((number >> (i * 8)) & 0xff);
            break;
        }
        default:
            if (!HexDecode(body, &value.data)) continue;
            break;
        }
        RegistryKey &key = s.keys[current];
        if (RegistryValue *existing = FindValueLocked(key, name)) *existing = value;
        else key.values.push_back(std::move(value));
    }
    return true;
}

bool SaveFileLocked(State &s) {
    if (s.path.empty()) return false;
    std::ostringstream out;
    out << "; Codes32 - EGLS/WineDvlo self-developed Windows registry store\r\n";
    out << "; format=1 (UTF-8 text; values are <reg_type>:<payload>)\r\n";
    for (const auto &entry : s.keys) {
        const RegistryKey &key = entry.second;
        out << "\r\n[" << key.displayPath << "]\r\n";
        for (const auto &value : key.values) {
            out << "\"" << Escape(value.name) << "\"=" << value.type << ":";
            if (value.type == kRegSz || value.type == kRegExpandSz) {
                out << "\"" << Escape(RegistryDecodeSz(value.data)) << "\"";
            } else if (value.type == kRegDword) {
                char buf[16];
                std::snprintf(buf, sizeof(buf), "0x%08x", RegistryDecodeDword(value.data));
                out << buf;
            } else if (value.type == kRegQword) {
                uint64_t number = 0;
                for (size_t i = 0; i < value.data.size() && i < 8; ++i) number |= uint64_t(value.data[i]) << (i * 8);
                char buf[24];
                std::snprintf(buf, sizeof(buf), "0x%llx", static_cast<unsigned long long>(number));
                out << buf;
            } else {
                out << HexEncode(value.data);
            }
            out << "\r\n";
        }
    }
    const std::string text = out.str();
    const std::string temporary = s.path + ".tmp";
    {
        // 应用私有目录可能还没建好（例如首次启动）：先确保父目录存在。
        std::error_code ec;
        const std::filesystem::path target(s.path);
        if (target.has_parent_path()) std::filesystem::create_directories(target.parent_path(), ec);
        std::ofstream file(temporary, std::ios::binary | std::ios::trunc);
        if (!file.is_open()) return false;
        file.write(text.data(), static_cast<std::streamsize>(text.size()));
        file.flush();
        if (!file.good()) return false;
    }
    std::remove(s.path.c_str());
    if (std::rename(temporary.c_str(), s.path.c_str()) != 0) return false;
    return true;
}

void AddSz(State &s, const std::string &parentLower, const char *name, const std::string &text, uint32_t type = kRegSz) {
    RegistryKey &key = s.keys[parentLower];
    RegistryValue value;
    value.name = name;
    value.type = type;
    value.data = RegistryEncodeSz(text);
    if (RegistryValue *existing = FindValueLocked(key, name)) *existing = value;
    else key.values.push_back(std::move(value));
}

void AddDword(State &s, const std::string &parentLower, const char *name, uint32_t number) {
    RegistryKey &key = s.keys[parentLower];
    RegistryValue value;
    value.name = name;
    value.type = kRegDword;
    value.data = RegistryEncodeDword(number);
    if (RegistryValue *existing = FindValueLocked(key, name)) *existing = value;
    else key.values.push_back(std::move(value));
}

std::string MakeKey(State &s, uint32_t root, const char *subKey) {
    std::string lower;
    WalkLocked(s, LowerAscii(RootName(root)), subKey, true, &lower, nullptr);
    return lower;
}

// Desktop-like defaults so games that probe Windows version, paths, fonts or
// the display feel at home. They are ordinary keys: scripts may overwrite
// them and the file on disk is the single source of truth afterwards.
void SeedDefaultsLocked(State &s) {
    EnsureRootsLocked(s);
    const std::string nt = MakeKey(s, kHkeyLocalMachine, "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion");
    AddSz(s, nt, "ProductName", "Windows 7 Professional");
    AddSz(s, nt, "EditionID", "Professional");
    AddSz(s, nt, "CurrentVersion", "6.1");
    AddSz(s, nt, "CurrentBuild", "7601");
    AddSz(s, nt, "CurrentBuildNumber", "7601");
    AddSz(s, nt, "CSDVersion", "Service Pack 1");
    AddSz(s, nt, "SystemRoot", "C:\\Windows");
    AddSz(s, nt, "PathName", "C:\\Windows");
    AddDword(s, nt, "CurrentMajorVersionNumber", 6);
    AddDword(s, nt, "CurrentMinorVersionNumber", 1);
    AddDword(s, nt, "InstallDate", 0x5f000000u);

    const std::string cv = MakeKey(s, kHkeyLocalMachine, "SOFTWARE\\Microsoft\\Windows\\CurrentVersion");
    AddSz(s, cv, "ProgramFilesDir", "C:\\Program Files");
    AddSz(s, cv, "ProgramFilesDir (x86)", "C:\\Program Files (x86)");
    AddSz(s, cv, "CommonFilesDir", "C:\\Program Files\\Common Files");
    AddSz(s, cv, "ProgramsDir", "C:\\Users\\Player\\AppData\\Roaming\\Microsoft\\Windows\\Start Menu\\Programs");
    AddSz(s, cv, "SM_MyPictures", "C:\\Users\\Player\\Pictures");
    AddSz(s, cv, "SM_MyMusic", "C:\\Users\\Player\\Music");

    const std::string env = MakeKey(s, kHkeyLocalMachine, "SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment");
    AddSz(s, env, "OS", "Windows_NT");
    AddSz(s, env, "NUMBER_OF_PROCESSORS", "4");
    AddSz(s, env, "PROCESSOR_ARCHITECTURE", "AMD64");
    AddSz(s, env, "windir", "C:\\Windows");
    AddSz(s, env, "TEMP", "C:\\Users\\Player\\AppData\\Local\\Temp");
    AddSz(s, env, "TMP", "C:\\Users\\Player\\AppData\\Local\\Temp");

    const std::string win = MakeKey(s, kHkeyLocalMachine, "SYSTEM\\CurrentControlSet\\Control\\Windows");
    AddDword(s, win, "CSDVersion", 0x100);
    AddDword(s, win, "Directory", 1);

    const std::string system = MakeKey(s, kHkeyLocalMachine, "HARDWARE\\DESCRIPTION\\System");
    AddSz(s, system, "SystemBiosVersion", "EGLS Virtual BIOS");
    AddSz(s, system, "VideoBiosVersion", "EGLS Virtual VGA");
    const std::string central = MakeKey(s, kHkeyLocalMachine, "HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0");
    AddSz(s, central, "ProcessorNameString", "EGLS Virtual CPU");
    AddSz(s, central, "Identifier", "ARM64 Family 8 Model 0 Stepping 0");

    // Font table matching the Android-side Japanese font fallback: scripts
    // that check whether a face is "installed" see the bundled CJK faces.
    const std::string fonts = MakeKey(s, kHkeyLocalMachine, "SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Fonts");
    AddSz(s, fonts, "MS Gothic (TrueType)", "msgothic.ttc");
    AddSz(s, fonts, "MS Mincho (TrueType)", "msmincho.ttc");
    AddSz(s, fonts, "MS PGothic (TrueType)", "msgothic.ttc");
    AddSz(s, fonts, "MS PMincho (TrueType)", "msmincho.ttc");
    AddSz(s, fonts, "Meiryo (TrueType)", "meiryo.ttc");
    AddSz(s, fonts, "Yu Gothic (TrueType)", "YuGothR.ttc");
    AddSz(s, fonts, "Yu Mincho (TrueType)", "yumin.ttf");
    AddSz(s, fonts, "Segoe UI (TrueType)", "segoeui.ttf");
    AddSz(s, fonts, "Tahoma (TrueType)", "tahoma.ttf");

    const std::string desktop = MakeKey(s, kHkeyCurrentUser, "Control Panel\\Desktop");
    AddSz(s, desktop, "Wallpaper", "");
    AddSz(s, desktop, "ScreenSaveActive", "0");
    AddSz(s, desktop, "LogPixels", "96");
    AddDword(s, desktop, "ScreenSaveTimeOut", 900);

    const std::string folders = MakeKey(s, kHkeyCurrentUser,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Shell Folders");
    AddSz(s, folders, "AppData", "C:\\Users\\Player\\AppData\\Roaming");
    AddSz(s, folders, "Local AppData", "C:\\Users\\Player\\AppData\\Local");
    AddSz(s, folders, "Desktop", "C:\\Users\\Player\\Desktop");
    AddSz(s, folders, "Personal", "C:\\Users\\Player\\Documents");
    AddSz(s, folders, "Programs", "C:\\Users\\Player\\AppData\\Roaming\\Microsoft\\Windows\\Start Menu\\Programs");

    const std::string userEnv = MakeKey(s, kHkeyCurrentUser, "Environment");
    AddSz(s, userEnv, "USERPROFILE", "C:\\Users\\Player");
    AddSz(s, userEnv, "APPDATA", "C:\\Users\\Player\\AppData\\Roaming");
    AddSz(s, userEnv, "LOCALAPPDATA", "C:\\Users\\Player\\AppData\\Local");
    AddSz(s, userEnv, "TEMP", "C:\\Users\\Player\\AppData\\Local\\Temp");
    AddSz(s, userEnv, "TMP", "C:\\Users\\Player\\AppData\\Local\\Temp");
    AddSz(s, userEnv, "USERNAME", "Player");

    const std::string timeZone = MakeKey(s, kHkeyLocalMachine, "SYSTEM\\CurrentControlSet\\Control\\TimeZoneInformation");
    AddSz(s, timeZone, "TimeZoneKeyName", "Tokyo Standard Time");
    AddDword(s, timeZone, "Bias", 0xfffffdc8u); // UTC+9, like the host phone
}

void ResetLocked(State &s) {
    s.keys.clear();
    s.handles.clear();
    s.loadedFromDisk = false;
    SeedDefaultsLocked(s);
}

} // namespace

// --- Public helpers ---------------------------------------------------------

std::string RegistryWideToUtf8(const wchar_t *text, size_t length) {
    std::string out;
    if (!text) return out;
    for (size_t i = 0; i < length; ++i) {
        uint32_t cp = static_cast<uint32_t>(text[i]);
        if (cp == 0) break;
        AppendUtf8(out, cp);
    }
    return out;
}

std::wstring RegistryUtf8ToWide(const std::string &text) {
    std::wstring out;
    size_t i = 0;
    while (i < text.size()) out += static_cast<wchar_t>(NextUtf8(text, i));
    return out;
}

std::vector<uint8_t> RegistryEncodeSz(const std::string &utf8) {
    std::vector<uint8_t> bytes;
    size_t i = 0;
    auto pushUnit = [&](uint16_t unit) {
        bytes.push_back(uint8_t(unit & 0xff));
        bytes.push_back(uint8_t(unit >> 8));
    };
    while (i < utf8.size()) {
        uint32_t cp = NextUtf8(utf8, i);
        if (cp >= 0x10000 && cp <= 0x10ffff) {
            cp -= 0x10000;
            pushUnit(uint16_t(0xd800 + (cp >> 10)));
            pushUnit(uint16_t(0xdc00 + (cp & 0x3ff)));
        } else pushUnit(uint16_t(cp));
    }
    pushUnit(0);
    return bytes;
}

std::string RegistryDecodeSz(const std::vector<uint8_t> &bytes) {
    std::string out;
    for (size_t i = 0; i + 1 < bytes.size(); i += 2) {
        uint32_t unit = uint32_t(bytes[i]) | (uint32_t(bytes[i + 1]) << 8);
        if (unit == 0) break;
        if (unit >= 0xd800 && unit <= 0xdbff && i + 3 < bytes.size()) {
            const uint32_t low = uint32_t(bytes[i + 2]) | (uint32_t(bytes[i + 3]) << 8);
            if (low >= 0xdc00 && low <= 0xdfff) {
                unit = 0x10000 + ((unit - 0xd800) << 10) + (low - 0xdc00);
                i += 2;
            }
        }
        AppendUtf8(out, unit);
    }
    return out;
}

std::vector<uint8_t> RegistryEncodeDword(uint32_t value) {
    return {uint8_t(value & 0xff), uint8_t((value >> 8) & 0xff),
            uint8_t((value >> 16) & 0xff), uint8_t((value >> 24) & 0xff)};
}

uint32_t RegistryDecodeDword(const std::vector<uint8_t> &bytes, uint32_t fallback) {
    if (bytes.size() < 4) return fallback;
    return uint32_t(bytes[0]) | (uint32_t(bytes[1]) << 8) | (uint32_t(bytes[2]) << 16) | (uint32_t(bytes[3]) << 24);
}

// --- Public store API -------------------------------------------------------

size_t RegistryRepairDefaults(std::string *report) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    // 以一份全新的默认树为模板，把当前树里缺失的键值补回去；已有值一律不覆盖
    // （用户手动编辑过的路径必须保留）。
    State defaults;
    SeedDefaultsLocked(defaults);
    size_t added = 0;
    for (const auto &entry : defaults.keys) {
        const RegistryKey &source = entry.second;
        if (source.values.empty()) continue;
        RegistryKey &target = s.keys[entry.first];
        if (target.displayPath.empty()) {
            target.displayPath = source.displayPath;
        }
        for (const RegistryValue &value : source.values) {
            if (FindValueLocked(target, value.name) != nullptr) continue;
            target.values.push_back(value);
            ++added;
        }
    }
    if (report != nullptr) {
        *report = "Codes32 repair: " + std::to_string(added) + " default value(s) restored";
    }
    if (added != 0 && !s.path.empty()) SaveFileLocked(s);
    return added;
}

void RegistrySetStoragePath(const std::string &path) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    s.path = path;
    s.handles.clear();
    s.loadedFromDisk = !path.empty() && LoadFileLocked(s, path);
    if (s.loadedFromDisk) {
        // 文件存在但一个键都没解析出来（换了格式、写坏了、被截断）时不要带着空
        // 树继续跑：备份原文件、重建默认值，否则之后每次查询都会失败。
        size_t parsedValues = 0;
        for (const auto &entry : s.keys) parsedValues += entry.second.values.size();
        if (parsedValues == 0) {
            const std::string backup = path + ".bad";
            std::rename(path.c_str(), backup.c_str());
            ResetLocked(s);
            s.loadedFromDisk = false;
            SaveFileLocked(s);
        } else {
            // 老版本或用户编辑可能删掉了系统默认值：启动时补齐，保证脚本读得到。
            RegistryRepairDefaults(nullptr);
        }
    }
    if (!s.loadedFromDisk) {
        ResetLocked(s);
        // Materialise the seeded defaults on first use so the EGLS settings
        // page can show the store (and users can inspect it) between runs.
        if (!path.empty()) SaveFileLocked(s);
    }
}

bool RegistrySave() {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    return SaveFileLocked(s);
}

void RegistryResetToDefaults() {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    ResetLocked(s);
    if (!s.path.empty()) { std::remove(s.path.c_str()); SaveFileLocked(s); }
}

bool RegistryLoadedFromDisk() {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    return s.loadedFromDisk;
}

uint32_t RegistryOpenKey(uint32_t parent, const std::string &subKey, uint32_t *result,
                         bool create, uint32_t *disposition) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    EnsureRootsLocked(s);
    std::string parentLower;
    if (!ResolveHandleLocked(s, parent, &parentLower)) return kRegInvalidHandle;
    std::string lower;
    bool createdAny = false;
    if (!WalkLocked(s, parentLower, subKey, create, &lower, &createdAny)) return kRegFileNotFound;
    if (create && createdAny) SaveFileLocked(s);
    const uint32_t handle = s.nextHandle++;
    s.handles[handle] = lower;
    if (result) *result = handle;
    if (disposition) *disposition = createdAny ? 1u : 2u;
    return kRegSuccess;
}

uint32_t RegistryCloseKey(uint32_t handle) {
    if (RootName(handle)) return kRegSuccess;
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    return s.handles.erase(handle) ? kRegSuccess : kRegInvalidHandle;
}

uint32_t RegistryDeleteKey(uint32_t handle, const std::string &subKey) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string parentLower;
    if (!ResolveHandleLocked(s, handle, &parentLower)) return kRegInvalidHandle;
    std::string target;
    if (!WalkLocked(s, parentLower, subKey, false, &target, nullptr)) return kRegFileNotFound;
    // Win32 refuses to delete a key that still has children.
    if (!s.keys[target].subKeys.empty()) return kRegInvalidParameter;
    const auto slash = target.rfind('\\');
    if (slash != std::string::npos) {
        RegistryKey &parent = s.keys[target.substr(0, slash)];
        const std::string leaf = LowerAscii(target.substr(slash + 1));
        parent.subKeys.erase(std::remove_if(parent.subKeys.begin(), parent.subKeys.end(),
            [&](const std::string &name) { return LowerAscii(name) == leaf; }), parent.subKeys.end());
    }
    s.keys.erase(target);
    for (auto it = s.handles.begin(); it != s.handles.end();) {
        if (it->second == target || it->second.rfind(target + "\\", 0) == 0) it = s.handles.erase(it);
        else ++it;
    }
    SaveFileLocked(s);
    return kRegSuccess;
}

uint32_t RegistryDeleteValue(uint32_t handle, const std::string &name) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    const std::string wanted = LowerAscii(name);
    const auto before = key.values.size();
    key.values.erase(std::remove_if(key.values.begin(), key.values.end(),
        [&](const RegistryValue &value) { return LowerAscii(value.name) == wanted; }), key.values.end());
    if (key.values.size() == before) return kRegFileNotFound;
    SaveFileLocked(s);
    return kRegSuccess;
}

uint32_t RegistryQueryValue(uint32_t handle, const std::string &name, uint32_t *type,
                            std::vector<uint8_t> *data) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    RegistryValue *value = FindValueLocked(key, name);
    if (!value) return kRegFileNotFound;
    if (type) *type = value->type;
    if (data) *data = value->data;
    return kRegSuccess;
}

uint32_t RegistrySetValue(uint32_t handle, const std::string &name, uint32_t type,
                          const std::vector<uint8_t> &data) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    RegistryValue value;
    value.name = name;
    value.type = type;
    value.data = data;
    if (RegistryValue *existing = FindValueLocked(key, name)) *existing = std::move(value);
    else key.values.push_back(std::move(value));
    SaveFileLocked(s);
    return kRegSuccess;
}

uint32_t RegistryEnumKey(uint32_t handle, uint32_t index, std::string *name) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    std::vector<std::string> names = key.subKeys;
    std::sort(names.begin(), names.end(), [](const std::string &a, const std::string &b) {
        return LowerAscii(a) < LowerAscii(b);
    });
    if (index >= names.size()) return kRegNoMoreItems;
    if (name) *name = names[index];
    return kRegSuccess;
}

uint32_t RegistryEnumValue(uint32_t handle, uint32_t index, std::string *name,
                           uint32_t *type, std::vector<uint8_t> *data) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    std::vector<const RegistryValue *> sorted;
    sorted.reserve(key.values.size());
    for (const auto &value : key.values) sorted.push_back(&value);
    std::sort(sorted.begin(), sorted.end(), [](const RegistryValue *a, const RegistryValue *b) {
        return LowerAscii(a->name) < LowerAscii(b->name);
    });
    if (index >= sorted.size()) return kRegNoMoreItems;
    if (name) *name = sorted[index]->name;
    if (type) *type = sorted[index]->type;
    if (data) *data = sorted[index]->data;
    return kRegSuccess;
}

uint32_t RegistryQueryInfo(uint32_t handle, uint32_t *subKeyCount, uint32_t *valueCount,
                           uint32_t *maxSubKeyLength, uint32_t *maxValueNameLength,
                           uint32_t *maxValueLength) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    RegistryKey &key = s.keys[lower];
    if (subKeyCount) *subKeyCount = static_cast<uint32_t>(key.subKeys.size());
    if (valueCount) *valueCount = static_cast<uint32_t>(key.values.size());
    uint32_t maxSub = 0, maxName = 0, maxData = 0;
    for (const auto &child : key.subKeys) maxSub = std::max<uint32_t>(maxSub, static_cast<uint32_t>(child.size()));
    for (const auto &value : key.values) {
        maxName = std::max<uint32_t>(maxName, static_cast<uint32_t>(value.name.size()));
        maxData = std::max<uint32_t>(maxData, static_cast<uint32_t>(value.data.size()));
    }
    if (maxSubKeyLength) *maxSubKeyLength = maxSub;
    if (maxValueNameLength) *maxValueNameLength = maxName;
    if (maxValueLength) *maxValueLength = maxData;
    return kRegSuccess;
}

std::string RegistrySummary() {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string out;
    for (const auto &entry : s.keys) {
        const RegistryKey &key = entry.second;
        out += "[" + key.displayPath + "] (" + std::to_string(key.subKeys.size()) + " subkeys, " +
               std::to_string(key.values.size()) + " values)\n";
    }
    return out;
}



// ===========================================================================
// Extended operations (EGLS 1.2): RegGetValue / RegDeleteTree / 环境变量展开 /
// .reg 文件导入 / 启动时自动注册
// ===========================================================================

namespace {

// 把 "HKEY_CURRENT_USER\Software\X" 或紧缩写法 "HKCU\Software\X" 拆成规范
// 根名（小写）与子路径。识别失败时返回 false。
bool SplitFullPath(const std::string &path, std::string *rootLower, std::string *subPath) {
    static const struct { const char *token; const char *root; } kRoots[] = {
        {"hkey_classes_root", "hkey_classes_root"}, {"hkcr", "hkey_classes_root"},
        {"hkey_current_user", "hkey_current_user"}, {"hkcu", "hkey_current_user"},
        {"hkey_local_machine", "hkey_local_machine"}, {"hklm", "hkey_local_machine"},
        {"hkey_users", "hkey_users"}, {"hku", "hkey_users"},
        {"hkey_current_config", "hkey_current_config"}, {"hkcc", "hkey_current_config"},
    };
    size_t begin = 0;
    while (begin < path.size() && (path[begin] == '\\' || path[begin] == '/')) ++begin;
    size_t end = begin;
    while (end < path.size() && path[end] != '\\' && path[end] != '/') ++end;
    const std::string head = LowerAscii(path.substr(begin, end - begin));
    for (const auto &entry : kRoots) {
        if (head == entry.token) {
            *rootLower = entry.root;
            *subPath = end < path.size() ? path.substr(end + 1) : std::string();
            return true;
        }
    }
    return false;
}

// 按 Win32 环境变量规则查找变量值（HKCU\Environment 优先，其次系统环境）。
std::string LookupEnvLocked(State &s, const std::string &name) {
    const std::string wanted = LowerAscii(name);
    for (const char *keyPath : {"hkey_current_user\\environment",
            "hkey_local_machine\\system\\currentcontrolset\\control\\session manager\\environment"}) {
        const auto found = s.keys.find(keyPath);
        if (found == s.keys.end()) continue;
        for (const auto &value : found->second.values) {
            if (LowerAscii(value.name) == wanted &&
                (value.type == kRegSz || value.type == kRegExpandSz))
                return RegistryDecodeSz(value.data);
        }
    }
    // 注册表里没有登记时的兜底，与种子默认值保持一致。
    static const struct { const char *name; const char *value; } kFallback[] = {
        {"SystemRoot", "C:\\Windows"}, {"windir", "C:\\Windows"},
        {"ProgramFiles", "C:\\Program Files"},
        {"USERPROFILE", "C:\\Users\\Player"},
        {"APPDATA", "C:\\Users\\Player\\AppData\\Roaming"},
        {"LOCALAPPDATA", "C:\\Users\\Player\\AppData\\Local"},
        {"TEMP", "C:\\Users\\Player\\AppData\\Local\\Temp"},
        {"TMP", "C:\\Users\\Player\\AppData\\Local\\Temp"},
    };
    for (const auto &entry : kFallback) if (wanted == LowerAscii(entry.name)) return entry.value;
    return std::string();
}

// RRF_RT_* 类型过滤位（每个 REG_* 类型对应一位）。
uint32_t TypeFilterBit(uint32_t type) {
    switch (type) {
    case kRegSz: return 0x0002;
    case kRegExpandSz: return 0x0004;
    case kRegBinary: return 0x0008;
    case kRegDword: return 0x0010;
    case kRegMultiSz: return 0x0020;
    case kRegQword: return 0x0040;
    default: return 0x0001;
    }
}

// 把 UTF-16LE 字节解码成 UTF-8（.reg 文件可能是 UTF-16LE 保存的）。
std::string DecodeUtf16Bytes(const std::string &bytes) {
    std::string out;
    for (size_t i = 0; i + 1 < bytes.size(); i += 2) {
        uint32_t unit = uint32_t(uint8_t(bytes[i])) | (uint32_t(uint8_t(bytes[i + 1])) << 8);
        if (unit == 0) continue;
        if (unit >= 0xd800 && unit <= 0xdbff && i + 3 < bytes.size()) {
            const uint32_t low = uint32_t(uint8_t(bytes[i + 2])) | (uint32_t(uint8_t(bytes[i + 3])) << 8);
            if (low >= 0xdc00 && low <= 0xdfff) { unit = 0x10000 + ((unit - 0xd800) << 10) + (low - 0xdc00); i += 2; }
        }
        AppendUtf8(out, unit);
    }
    return out;
}

// 去掉 hex 字节串里的空白字符并解码。
bool ParseRegHexBytes(const std::string &body, std::vector<uint8_t> *bytes) {
    // .reg 的 hex 数据用逗号分隔字节（"25,00,41,..."），续行处还有空白：两者都要去掉。
    std::string hex;
    for (char c : body) {
        if (!std::isspace(static_cast<unsigned char>(c)) && c != ',') hex += c;
    }
    return HexDecode(hex, bytes);
}

// 从父键的 subKeys 列表里摘除某个叶子名（大小写不敏感）。
void DetachChildLocked(State &s, const std::string &keyLower) {
    const auto slash = keyLower.rfind('\\');
    if (slash == std::string::npos) return;
    const auto parent = s.keys.find(keyLower.substr(0, slash));
    if (parent == s.keys.end()) return;
    const std::string leaf = LowerAscii(keyLower.substr(slash + 1));
    auto &children = parent->second.subKeys;
    children.erase(std::remove_if(children.begin(), children.end(),
        [&](const std::string &name) { return LowerAscii(name) == leaf; }), children.end());
}

// 删除以 target 为根的整棵子树（includeSelf=true 时连 target 一起删）。
void RemoveSubtreeLocked(State &s, const std::string &target, bool includeSelf) {
    std::vector<std::string> doomed;
    for (const auto &entry : s.keys) {
        if (entry.first == target ? includeSelf : entry.first.rfind(target + "\\", 0) == 0)
            doomed.push_back(entry.first);
    }
    for (const auto &path : doomed) {
        s.keys.erase(path);
        for (auto it = s.handles.begin(); it != s.handles.end();) {
            if (it->second == path) it = s.handles.erase(it); else ++it;
        }
    }
    if (includeSelf) DetachChildLocked(s, target);
    else if (auto found = s.keys.find(target); found != s.keys.end()) {
        found->second.subKeys.clear();
        found->second.values.clear();
    }
}

} // namespace

std::string RegistryExpandEnvironment(const std::string &utf8) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string out;
    for (size_t i = 0; i < utf8.size();) {
        if (utf8[i] != '%') { out += utf8[i++]; continue; }
        const size_t close = utf8.find('%', i + 1);
        if (close == std::string::npos || close == i + 1) { out += utf8[i++]; continue; }
        const std::string name = utf8.substr(i + 1, close - i - 1);
        const std::string value = LookupEnvLocked(s, name);
        if (value.empty()) out += utf8.substr(i, close - i + 1);
        else out += value;
        i = close + 1;
    }
    return out;
}

uint32_t RegistryGetValue(uint32_t handle, const std::string &subKey, const std::string &name,
                          uint32_t flags, uint32_t *type, std::vector<uint8_t> *data) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    if (!subKey.empty()) {
        std::string root, rest;
        if (SplitFullPath(subKey, &root, &rest)) {
            if (!WalkLocked(s, root, rest, false, &lower, nullptr)) return kRegFileNotFound;
        } else if (!WalkLocked(s, lower, subKey, false, &lower, nullptr)) return kRegFileNotFound;
    }
    const auto found = s.keys.find(lower);
    if (found == s.keys.end()) return kRegFileNotFound;
    RegistryValue *value = FindValueLocked(found->second, name);
    if (!value) return kRegFileNotFound;
    const uint32_t want = flags & 0xffffu;
    if (want != 0 && want != 0xffffu && (TypeFilterBit(value->type) & want) == 0) return kRegFileNotFound;
    if (type) *type = value->type;
    if (data) {
        *data = value->data;
        if (value->type == kRegExpandSz && !(flags & kRegExpandNoExpand))
            *data = RegistryEncodeSz(RegistryExpandEnvironment(RegistryDecodeSz(value->data)));
    }
    return kRegSuccess;
}

uint32_t RegistryDeleteTree(uint32_t handle, const std::string &subKey) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    std::string lower;
    if (!ResolveHandleLocked(s, handle, &lower)) return kRegInvalidHandle;
    std::string target = lower;
    const bool includeSelf = !subKey.empty();
    if (includeSelf && !WalkLocked(s, lower, subKey, false, &target, nullptr)) return kRegFileNotFound;
    RemoveSubtreeLocked(s, target, includeSelf);
    SaveFileLocked(s);
    return kRegSuccess;
}

size_t RegistryImportRegText(const std::string &text) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);

    // 1) 去 BOM、检测 UTF-16LE、统一换行、合并行尾 '\' 续行。
    std::string body = text;
    if (body.size() >= 3 && static_cast<unsigned char>(body[0]) == 0xef &&
        static_cast<unsigned char>(body[1]) == 0xbb && static_cast<unsigned char>(body[2]) == 0xbf)
        body.erase(0, 3);
    if (body.size() >= 2 && (static_cast<unsigned char>(body[0]) == 0xff && static_cast<unsigned char>(body[1]) == 0xfe))
        body = DecodeUtf16Bytes(body.substr(2));
    else if (body.size() >= 4 && body[1] == 0 && body[3] == 0 && body[0] != 0)
        body = DecodeUtf16Bytes(body);
    std::string normalized;
    normalized.reserve(body.size());
    for (size_t i = 0; i < body.size(); ++i) {
        if (body[i] == '\r') { if (i + 1 < body.size() && body[i + 1] == '\n') ++i; normalized += '\n'; }
        else normalized += body[i];
    }
    std::vector<std::string> lines;
    {
        std::string pending;
        size_t start = 0;
        while (start <= normalized.size()) {
            size_t end = normalized.find('\n', start);
            if (end == std::string::npos) end = normalized.size();
            std::string line = normalized.substr(start, end - start);
            const std::string trimmedRight = Trim(line);
            if (!trimmedRight.empty() && trimmedRight.back() == '\\') {
                pending += trimmedRight.substr(0, trimmedRight.size() - 1);
            } else {
                pending += line;
                lines.push_back(pending);
                pending.clear();
            }
            if (end >= normalized.size()) break;
            start = end + 1;
        }
        if (!pending.empty()) lines.push_back(pending);
    }

    // 2) 逐行合并。
    size_t merged = 0;
    std::string currentLower;
    for (const std::string &rawLine : lines) {
        const std::string line = Trim(rawLine);
        if (line.empty() || line[0] == ';') continue;
        if (line == "REGEDIT4" || line.rfind("Windows Registry Editor", 0) == 0) continue;
        if (line.front() == '[' && line.back() == ']') {
            std::string path = line.substr(1, line.size() - 2);
            bool remove = !path.empty() && path[0] == '-';
            if (remove) path.erase(0, 1);
            std::string root, sub;
            if (!SplitFullPath(path, &root, &sub)) { currentLower.clear(); continue; }
            if (remove) {
                currentLower.clear();
                std::string target;
                if (WalkLocked(s, root, sub, false, &target, nullptr)) RemoveSubtreeLocked(s, target, true);
            } else {
                bool createdAny = false;
                if (WalkLocked(s, root, sub, true, &currentLower, &createdAny)) { if (createdAny) ++merged; }
                else currentLower.clear();
            }
            continue;
        }
        if (currentLower.empty()) continue;
        // 值行："name"=data 或 @=data
        std::string name;
        size_t pos = 0;
        if (line[0] == '@') { pos = 1; }
        else if (line[0] == '"') {
            size_t end = 1;
            std::string rawName;
            while (end < line.size()) {
                if (line[end] == '\\' && end + 1 < line.size()) { rawName += line[end]; rawName += line[end + 1]; end += 2; continue; }
                if (line[end] == '"') break;
                rawName += line[end]; ++end;
            }
            if (end >= line.size()) continue;
            name = Unescape(rawName);
            pos = end + 1;
        } else continue;
        while (pos < line.size() && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
        if (pos >= line.size() || line[pos] != '=') continue;
        ++pos;
        while (pos < line.size() && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
        const std::string data = line.substr(pos);
        RegistryKey &key = s.keys[currentLower];
        if (data == "-") {
            const std::string wanted = LowerAscii(name);
            const auto before = key.values.size();
            key.values.erase(std::remove_if(key.values.begin(), key.values.end(),
                [&](const RegistryValue &value) { return LowerAscii(value.name) == wanted; }), key.values.end());
            if (key.values.size() != before) ++merged;
            continue;
        }
        uint32_t type = kRegSz;
        std::vector<uint8_t> bytes;
        bool ok = false;
        const std::string lowerData = LowerAscii(data);
        if (!data.empty() && data.front() == '"') {
            if (data.size() < 2 || data.back() != '"') continue;
            bytes = RegistryEncodeSz(Unescape(data.substr(1, data.size() - 2)));
            ok = true;
        } else if (lowerData.rfind("dword:", 0) == 0) {
            const std::string digits = Trim(data.substr(6));
            if (digits.empty() || digits.size() > 8) continue;
            uint32_t number = 0;
            try { number = static_cast<uint32_t>(std::stoul(digits, nullptr, 16)); }
            catch (...) { continue; }
            type = kRegDword;
            bytes = RegistryEncodeDword(number);
            ok = true;
        } else if (lowerData.rfind("hex", 0) == 0) {
            const size_t colon = data.find(':');
            if (colon == std::string::npos) continue;
            const std::string kind = lowerData.substr(0, colon);
            if (!ParseRegHexBytes(data.substr(colon + 1), &bytes)) continue;
            if (kind == "hex") type = kRegBinary;
            else if (kind == "hex(2)") type = kRegExpandSz;
            else if (kind == "hex(7)") type = kRegMultiSz;
            else if (kind == "hex(4)") type = kRegDword;
            else if (kind == "hex(b)") type = kRegQword;
            else type = kRegBinary;
            ok = true;
        }
        if (!ok) continue;
        RegistryValue value;
        value.name = name;
        value.type = type;
        value.data = std::move(bytes);
        if (RegistryValue *existing = FindValueLocked(key, name)) *existing = std::move(value);
        else key.values.push_back(std::move(value));
        ++merged;
    }
    if (merged) SaveFileLocked(s);
    return merged;
}

size_t RegistryImportRegFile(const std::string &path) {
    std::ifstream input(path, std::ios::binary);
    if (!input.is_open()) return 0;
    std::ostringstream buffer;
    buffer << input.rdbuf();
    return RegistryImportRegText(buffer.str());
}

size_t RegistryAutoRegisterGame(const std::string &gameDirUtf8, const std::string &localDirUtf8,
                                std::string *report) {
    State &s = Store();
    std::lock_guard<std::recursive_mutex> lock(s.mutex);
    namespace fs = std::filesystem;

    // --- 1) 本游戏的常用目录写进注册表（真实可用的路径，游戏可直接打开）--------
    const std::string root = localDirUtf8;
    const std::string roaming = root + "/AppData/Roaming";
    const std::string localApp = root + "/AppData/Local";
    const std::string documents = root + "/Documents";
    const std::string desktop = root + "/Desktop";
    const std::string temp = root + "/Temp";
    std::error_code ec;
    for (const auto &dir : {roaming, localApp, documents, desktop, temp}) fs::create_directories(dir, ec);

    const std::string folders = MakeKey(s, kHkeyCurrentUser,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Shell Folders");
    AddSz(s, folders, "AppData", roaming);
    AddSz(s, folders, "Local AppData", localApp);
    AddSz(s, folders, "Personal", documents);
    AddSz(s, folders, "Desktop", desktop);
    AddSz(s, folders, "My Pictures", documents);
    AddSz(s, folders, "My Music", documents);
    AddSz(s, folders, "My Video", documents);
    AddSz(s, folders, "My Documents", documents);
    const std::string userFolders = MakeKey(s, kHkeyCurrentUser,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders");
    AddSz(s, userFolders, "AppData", roaming, kRegExpandSz);
    AddSz(s, userFolders, "Local AppData", localApp, kRegExpandSz);
    AddSz(s, userFolders, "Personal", documents, kRegExpandSz);
    AddSz(s, userFolders, "Desktop", desktop, kRegExpandSz);

    const std::string userEnv = MakeKey(s, kHkeyCurrentUser, "Environment");
    AddSz(s, userEnv, "USERPROFILE", root);
    AddSz(s, userEnv, "APPDATA", roaming);
    AddSz(s, userEnv, "LOCALAPPDATA", localApp);
    AddSz(s, userEnv, "TEMP", temp);
    AddSz(s, userEnv, "TMP", temp);

    const std::string cv = MakeKey(s, kHkeyLocalMachine, "SOFTWARE\\Microsoft\\Windows\\CurrentVersion");
    if (!gameDirUtf8.empty()) AddSz(s, cv, "ProgramFilesDir", gameDirUtf8);
    const std::string egls = MakeKey(s, kHkeyLocalMachine, "SOFTWARE\\EGLS");
    if (!gameDirUtf8.empty()) AddSz(s, egls, "GameDir", gameDirUtf8);
    AddSz(s, egls, "LocalDir", root);

    // --- 2) 自动导入游戏目录里的 .reg 文件（最多向下两层）----------------------
    size_t imported = 0;
    std::vector<std::string> importedFiles;
    if (!gameDirUtf8.empty()) {
        std::error_code scanEc;
        if (fs::is_directory(fs::u8path(gameDirUtf8), scanEc)) {
            std::vector<std::string> regFiles;
            auto visit = [&](auto &&self, const fs::path &dir, int depth) -> void {
                std::error_code iterEc;
                fs::directory_iterator it(dir, fs::directory_options::skip_permission_denied, iterEc), end;
                for (; !iterEc && it != end; it.increment(iterEc)) {
                    const fs::path path = it->path();
                    const std::string name = path.filename().string();
                    if (name.empty() || name[0] == '.') continue;
                    std::error_code typeEc;
                    if (it->is_directory(typeEc)) { if (depth < 2) self(self, path, depth + 1); continue; }
                    std::string ext = path.extension().string();
                    for (char &c : ext) c = char(std::tolower(static_cast<unsigned char>(c)));
                    if (ext == ".reg") regFiles.push_back(path.string());
                }
            };
            visit(visit, fs::u8path(gameDirUtf8), 0);
            std::sort(regFiles.begin(), regFiles.end());
            for (const auto &file : regFiles) {
                const size_t n = RegistryImportRegFile(file);
                imported += n;
                importedFiles.push_back(fs::path(file).filename().string() + "(" + std::to_string(n) + ")");
            }
        }
    }
    // 补齐系统默认值（用户已有的值不覆盖），再落盘。
    const size_t repaired = RegistryRepairDefaults(nullptr);
    SaveFileLocked(s);
    // 读回校验：注册表写不进去（目录不可写、空间不足）时这里能立刻发现。
    bool readable = false;
    if (const auto key = s.keys.find(LowerAscii(folders)); key != s.keys.end()) {
        if (const RegistryValue *value = FindValueLocked(key->second, "AppData"))
            readable = !RegistryDecodeSz(value->data).empty();
    }
    if (report) {
        *report = "Codes32 auto-register: game paths registered; .reg files=" +
            std::to_string(importedFiles.size()) + ", imported entries=" + std::to_string(imported) +
            ", defaults repaired=" + std::to_string(repaired) +
            ", readback=" + (readable ? "ok" : "FAILED");
        for (const auto &name : importedFiles) *report += " [" + name + "]";
        if (!s.path.empty()) *report += " file=" + s.path;
    }
    return imported;
}

} // namespace study::win32rt
