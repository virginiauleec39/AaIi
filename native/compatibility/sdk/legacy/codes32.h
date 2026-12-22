#pragma once

// Codes32 — 自研的 Windows 注册表存储（WineDvlo 原生运行时的注册表组件）。
//
// 这不是 Wine 的注册表，也不读取任何 Windows 二进制注册表文件（NTUSER.DAT /
// SYSTEM 等）。它是一棵与 Win32 语义兼容的键值树：HKEY 伪句柄、键名与值名
// 大小写不敏感、支持 REG_SZ / REG_EXPAND_SZ / REG_DWORD / REG_QWORD /
// REG_BINARY / REG_MULTI_SZ，并以纯文本格式持久化到应用私有目录
// （files/registry/<gameId>.reg）。
//
// 脚本可见的 advapi32.dll 导出（RegOpenKeyExW、RegQueryValueExW …）由
// codes32_exports.cpp 构建在本存储之上；存储本身不依赖 SDK，可在宿主机单测。

#include <cstdint>
#include <string>
#include <vector>

namespace study::win32rt {

// Win32 status codes (LONG) returned by the registry operations.
constexpr uint32_t kRegSuccess = 0;
constexpr uint32_t kRegFileNotFound = 2;
constexpr uint32_t kRegInvalidHandle = 6;
constexpr uint32_t kRegInvalidParameter = 87;
constexpr uint32_t kRegMoreData = 234;
constexpr uint32_t kRegNoMoreItems = 259;

// Registry value types (same numeric values as Win32 REG_*).
constexpr uint32_t kRegSz = 1;
constexpr uint32_t kRegExpandSz = 2;
constexpr uint32_t kRegBinary = 3;
constexpr uint32_t kRegDword = 4;
constexpr uint32_t kRegMultiSz = 7;
constexpr uint32_t kRegQword = 11;

// Win32 predefined root key pseudo handles.
constexpr uint32_t kHkeyClassesRoot = 0x80000000u;
constexpr uint32_t kHkeyCurrentUser = 0x80000001u;
constexpr uint32_t kHkeyLocalMachine = 0x80000002u;
constexpr uint32_t kHkeyUsers = 0x80000003u;
constexpr uint32_t kHkeyCurrentConfig = 0x80000005u;

constexpr uint32_t kRegKeyWow6464 = 0x00000100u;
constexpr uint32_t kRegKeyWow6432 = 0x00000200u;

// --- Store lifetime ---------------------------------------------------------

// Selects the file that persists the registry and loads it. When the file
// does not exist yet the built-in Windows-compatible defaults are seeded and
// written on the next save. Passing an empty path keeps everything in memory.
void RegistrySetStoragePath(const std::string &path);

// Writes the current tree to the storage path (atomic replace). Returns false
// when no storage path is configured or the file cannot be written.
bool RegistrySave();

// Drops every user key, re-seeds the defaults and removes the storage file.
void RegistryResetToDefaults();

// True when the last load found an existing file on disk.
bool RegistryLoadedFromDisk();

// --- Operations -------------------------------------------------------------

// Opens (or creates) a key relative to `parent` (a pseudo HKEY or a handle
// returned by a previous Open/Create call). `disposition` receives 1 when the
// key was created and 2 when it already existed (REG_CREATED_NEW_KEY /
// REG_OPENED_EXISTING_KEY).
uint32_t RegistryOpenKey(uint32_t parent, const std::string &subKey,
                         uint32_t *result, bool create, uint32_t *disposition);

uint32_t RegistryCloseKey(uint32_t handle);
uint32_t RegistryDeleteKey(uint32_t handle, const std::string &subKey);
uint32_t RegistryDeleteValue(uint32_t handle, const std::string &name);

// Returns ERROR_FILE_NOT_FOUND when the key or value does not exist.
uint32_t RegistryQueryValue(uint32_t handle, const std::string &name,
                            uint32_t *type, std::vector<uint8_t> *data);

uint32_t RegistrySetValue(uint32_t handle, const std::string &name,
                          uint32_t type, const std::vector<uint8_t> &data);

// Enumerate subkeys / values by index (Microsoft keeps them sorted by name).
uint32_t RegistryEnumKey(uint32_t handle, uint32_t index, std::string *name);
uint32_t RegistryEnumValue(uint32_t handle, uint32_t index, std::string *name,
                           uint32_t *type, std::vector<uint8_t> *data);

// Counts and longest-name/longest-data sizes for RegQueryInfoKeyW.
uint32_t RegistryQueryInfo(uint32_t handle, uint32_t *subKeyCount,
                           uint32_t *valueCount, uint32_t *maxSubKeyLength,
                           uint32_t *maxValueNameLength, uint32_t *maxValueLength);

// Human-readable dump of all key paths (used by logs and the launcher UI).
std::string RegistrySummary();

// --- Extended operations (EGLS 1.2) ----------------------------------------

// RegGetValueA/W 语义：相对 handle 打开 subKey（可为空串），读取 name。
// flags 中的 RRF_RT_* 位按值类型过滤；REG_EXPAND_SZ 默认展开 %VAR%，
// 指定 kRegExpandNoExpand 时返回原始文本。
constexpr uint32_t kRegExpandNoExpand = 0x10000000u;
uint32_t RegistryGetValue(uint32_t handle, const std::string &subKey, const std::string &name,
                          uint32_t flags, uint32_t *type, std::vector<uint8_t> *data);

// 删除整棵子树（RegDeleteTree 语义）；subKey 为空时删除 handle 自身的
// 全部子键与值，但保留该键本身。
uint32_t RegistryDeleteTree(uint32_t handle, const std::string &subKey);

// 展开 %VAR% 环境变量（数据源：HKCU\Environment 与
// HKLM\SYSTEM\CurrentControlSet\Control\Session Manager\Environment）。
std::string RegistryExpandEnvironment(const std::string &utf8);

// 把 Windows .reg 文本（REGEDIT4 / Windows Registry Editor Version 5.00）
// 合并进当前注册表：支持 "名称"=、@=、dword:、hex:、hex(2):、hex(7):、
// hex(b):、hex(4):、字符串转义、行尾 \ 续行、[-Key] 删除键、[-Key\Value]
// 删除值。返回成功合并的条目数（键 + 值）。
size_t RegistryImportRegText(const std::string &text);

// 从文件读入 .reg 文本并合并；文件不可读时返回 0。
size_t RegistryImportRegFile(const std::string &path);

// 启动游戏时的自动注册（启动器在 RunLegacyGame 之前调用）：
//   1. 把本游戏的路径类键值（Shell Folders / Environment / ProgramFilesDir）
//      指向真实可用的应用目录与游戏目录；
//   2. 把游戏目录（最多向下两层）里的 *.reg 文件自动合并进本游戏的注册表。
// 返回从 .reg 文件导入的值数量；report 收到人类可读摘要。
size_t RegistryAutoRegisterGame(const std::string &gameDirUtf8, const std::string &localDirUtf8,
                                std::string *report);

// --- Helpers shared with the script export layer ----------------------------

// Converts between the engine's wide strings and UTF-8 / UTF-16LE bytes.
std::string RegistryWideToUtf8(const wchar_t *text, size_t length);
std::wstring RegistryUtf8ToWide(const std::string &text);
std::vector<uint8_t> RegistryEncodeSz(const std::string &utf8);      // UTF-16LE + NUL
std::string RegistryDecodeSz(const std::vector<uint8_t> &bytes);     // stops at first NUL
std::vector<uint8_t> RegistryEncodeDword(uint32_t value);
uint32_t RegistryDecodeDword(const std::vector<uint8_t> &bytes, uint32_t fallback = 0);

} // namespace study::win32rt