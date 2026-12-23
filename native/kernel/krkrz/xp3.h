#pragma once

// AaIi 自研 Kirikiri Z（krkrz）引擎 — XP3 封包解析（内核侧）。
//
// XP3 格式：10 字节签名 "XP3\r\n \x1a\x8b\x67\x01" + int64 索引偏移；
// 索引区首字节 0=未压缩 / 1=zlib 压缩；索引由 File 块组成，内含
// info（文件名 UTF-16LE、原始/封包大小）与 segm（数据段）子块。
// 与启动器侧 KrkrzRuntime.kt 同一套解析规则，TJS2 虚拟机在此之上自研。

#include <cstdint>
#include <string>
#include <vector>

namespace aaii::kernel::krkrz {

struct Xp3Entry {
    std::string name; // UTF-8
    std::uint64_t originalSize = 0;
    std::uint64_t archivedSize = 0;
};

/** 解析 XP3 索引（未压缩索引）；失败返回空。压缩索引由上层解压后传入。 */
std::vector<Xp3Entry> ParseXp3Index(const std::uint8_t *data, std::size_t size);

/** 校验 XP3 签名并读出索引偏移；不是 XP3 返回 -1。 */
std::int64_t Xp3IndexOffset(const std::uint8_t *data, std::size_t size);

} // namespace aaii::kernel::krkrz
