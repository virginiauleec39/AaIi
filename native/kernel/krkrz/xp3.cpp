#include "kernel/krkrz/xp3.h"

#include <cstring>

namespace aaii::kernel::krkrz {
namespace {

std::uint64_t U64(const std::uint8_t *p) {
    std::uint64_t v = 0;
    for (int i = 7; i >= 0; --i) v = (v << 8) | p[i];
    return v;
}

std::uint16_t U16(const std::uint8_t *p) {
    return static_cast<std::uint16_t>(p[0] | (p[1] << 8));
}

std::string Utf16LeToUtf8(const std::uint8_t *p, std::size_t units) {
    std::string out;
    for (std::size_t i = 0; i < units; ++i) {
        std::uint32_t cp = U16(p + i * 2);
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < units) {
            const std::uint32_t low = U16(p + (i + 1) * 2);
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            }
        }
        if (cp < 0x80) {
            out += static_cast<char>(cp);
        } else if (cp < 0x800) {
            out += static_cast<char>(0xC0 | (cp >> 6));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            out += static_cast<char>(0xE0 | (cp >> 12));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else {
            out += static_cast<char>(0xF0 | (cp >> 18));
            out += static_cast<char>(0x80 | ((cp >> 12) & 0x3F));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        }
    }
    return out;
}

bool TagEquals(const std::uint8_t *p, const char *tag) {
    return std::memcmp(p, tag, 4) == 0;
}

} // namespace

std::int64_t Xp3IndexOffset(const std::uint8_t *data, std::size_t size) {
    static const std::uint8_t kSignature[10] = {
        'X', 'P', '3', '\r', '\n', ' ', 0x1A, 0x8B, 'g', 0x01};
    if (data == nullptr || size < 19) return -1;
    if (std::memcmp(data, kSignature, 10) != 0) return -1;
    // 偏移在签名后 1 字节保留位之后（offset 11）。
    return static_cast<std::int64_t>(U64(data + 11));
}

std::vector<Xp3Entry> ParseXp3Index(const std::uint8_t *data, std::size_t size) {
    std::vector<Xp3Entry> entries;
    if (data == nullptr) return entries;
    std::size_t pos = 0;
    while (pos + 12 <= size) {
        const std::uint64_t chunkSize = U64(data + pos + 4);
        if (chunkSize > size - pos - 12) break;
        const std::size_t chunkEnd = pos + 12 + static_cast<std::size_t>(chunkSize);
        if (TagEquals(data + pos, "File")) {
            Xp3Entry entry;
            bool named = false;
            std::size_t sub = pos + 12;
            while (sub + 12 <= chunkEnd) {
                const std::uint64_t subSize = U64(data + sub + 4);
                if (subSize > chunkEnd - sub - 12) break;
                const std::size_t subEnd = sub + 12 + static_cast<std::size_t>(subSize);
                if (TagEquals(data + sub, "info") && subSize >= 22) {
                    const std::uint8_t *info = data + sub + 12;
                    entry.originalSize = U64(info + 4);
                    entry.archivedSize = U64(info + 12);
                    const std::uint16_t nameUnits = U16(info + 20);
                    if (nameUnits > 0 && 22 + nameUnits * 2 <= subSize) {
                        entry.name = Utf16LeToUtf8(info + 22, nameUnits);
                        named = true;
                    }
                }
                sub = subEnd;
            }
            if (named) entries.push_back(entry);
        }
        pos = chunkEnd;
    }
    return entries;
}

} // namespace aaii::kernel::krkrz
