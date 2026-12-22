#pragma once

// WineDvlo — EGLS 的原生 Windows 兼容运行时（native runtime）。
//
// WineDvlo 是两个自研组件的结合体，二者都直接编译进 libmain.so 在本机原生执行：
//
//   * Win64x  — 自研的虚拟 Win64x DLL 运行时（Win64x API）
//                （native/compatibility/sdk/legacy/win32_dll_runtime.* +
//                 native/runtime/cotopha_port/legacy_win32_modules.cpp）。
//                把 kernel32 / user32 / gdi32 / advapi32 / shell32 等系统 DLL 的导出
//                表映射到 C++ 原生实现，不加载、不模拟任何 Windows 二进制。
//
//   * Codes32  — 自研的 Windows 注册表存储
//                （native/compatibility/sdk/legacy/codes32.* +
//                 native/runtime/cotopha_port/codes32_exports.*）。
//                Win64x API 语义的键值树（HKEY 伪句柄、大小写不敏感、REG_SZ / DWORD /
//                 QWORD / BINARY / MULTI_SZ …），每款游戏持久化为一份可读文本
//                `<app files>/registry/<gameId>.reg`，并导出 advapi32 的 Reg* 函数。
//
// 因此 "WineDvlo" = Win64x + Codes32，全部是原生实现（不依赖 Wine，也不运行
// Windows 的 DLL/注册表文件）。

namespace study::winedvlo {

/** 运行时总称。 */
inline constexpr char kRuntimeName[] = "WineDvlo";
/** DLL 兼容组件名。 */
inline constexpr char kDllComponent[] = "Win64x";
/** 注册表组件名。 */
inline constexpr char kRegistryComponent[] = "Codes32";

/**
 * 在当前进程内启动 WineDvlo（原生使用入口）：
 *   1. 注册 Win64x 的全部导出表（含 advapi32）；
 *   2. 打开/创建 Codes32 注册表 —— registryFileUtf8 是该游戏的 .reg 文件路径，
 *      传空指针或空字符串则注册表只存在于本次会话的内存中。
 * 可重复调用，内部各组件注册均为幂等。
 */
void Initialize(const char *registryFileUtf8);

/**
 * 启动游戏前的 Codes32 自动注册（EGLS 1.2）：
 *   - 把本游戏的路径类键值（Shell Folders / Environment / ProgramFilesDir 等）
 *     写成真实可用的目录（gameDirUtf8 = 游戏目录，localDirUtf8 = 本游戏应用目录）；
 *   - 自动导入游戏目录里的 *.reg 文件。
 * 需在 Initialize 之后调用；结果立即落盘到该游戏的 .reg 文件。
 */
unsigned AutoRegisterRegistry(const char *gameDirUtf8, const char *localDirUtf8);

} // namespace study::winedvlo