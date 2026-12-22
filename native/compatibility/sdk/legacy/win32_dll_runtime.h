#pragma once

#include <string>

// Win64x — 自研的虚拟 Win64x DLL 运行时（Win64x API）（WineDvlo 原生运行时的 DLL 组件）。
//
// 旧式 Cotopha 启动配置会把 kernel32.dll / user32.dll / gdi32.dll /
// advapi32.dll / shell32.dll 等系统 DLL 声明为脚本模块，这里为它们提供运行时。
// 不加载也不执行任何 Windows 二进制：每个被声明的 DLL 名映射到一个带导出表的
// 虚拟模块，每个导出都落到由移植层用 C++ 原生实现的处理函数上。尚未实现的导出
// 会被记录下来，便于启动器精确报告脚本请求了哪个 Win64x API。

namespace study::win32rt {

// Creates the virtual module if the name is one of the supported Windows
// system DLLs. Accepts "kernel32.dll", "KERNEL32.DLL" or "kernel32".
bool EnsureModule(const char *dllName);

bool RegisterExport(const char *dllName, const char *exportName, void *fn);

// HMODULE-shaped handle for a virtual module, or nullptr when the DLL is not
// one of the supported system modules (then dlopen() handles the request).
void *LoadLibrary(const char *name);
void *LoadLibraryWide(const wchar_t *name);
void *GetProcAddress(void *module, const char *name);
bool FreeLibrary(void *module);
bool IsVirtualModule(const void *module);

// Returns the registered export address when fn belongs to a virtual module.
void *FindHandler(const void *fn);

// 缺失导出兜底（EGLS 1.2）：设置一个解析器后，GetProcAddress 在虚拟模块里
// 找不到名字时不再返回 nullptr（那会让脚本报「関数が見つかりません」直接终止），
// 而是向解析器要一个占位实现、登记后照常返回。解析器返回 nullptr 时才按缺
// 失处理。解析器里不能再调用本模块的接口（GetProcAddress 持锁中）。
void SetUnimplementedExportResolver(void *(*resolver)(const char *dllName, const char *exportName));

// Diagnostics gathered since the last ClearDiagnostics().
void ClearDiagnostics();
bool HasMissingExports();
// "kernel32.dll!GetTickCount, user32.dll!MessageBoxW" (empty if none).
const char *MissingReport();
int ExportCount(const char *dllName);

// "user32.dll!UpdateWindow" for a registered export address, empty otherwise.
std::string DescribeExport(const void *fn);

} // namespace study::win32rt