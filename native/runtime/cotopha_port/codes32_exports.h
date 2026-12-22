#pragma once

// Codes32 — 自研注册表的 advapi32.dll 导出层（WineDvlo 的注册表组件对外接口）。
//
// 底层存储见 native/compatibility/sdk/legacy/codes32.{h,cpp}。
// 每个导出的处理函数与 legacy_win32_modules.cpp 同形：
// `ESLError (*)(ECSContext &, ECSObjArray<ECSObject> &)`，并把 Win32 LONG
// 状态码（0 == ERROR_SUCCESS）作为 Integer 返回给脚本。

// 把全部 Reg* 导出注册到虚拟的 advapi32.dll 模块中（幂等）。
void Codes32RegisterExports();

// 选中每款游戏自己的 Codes32 注册表文件并加载（UTF-8 路径）。
// 传入空指针/空串时注册表只保存在本次会话的内存里。
void Codes32SetStorageFile(const char *utf8Path);

// 启动游戏时的 Codes32 自动注册（EGLS 1.2）：把本游戏的路径类键值写进注册表，
// 并自动导入游戏目录里的 *.reg 文件。必须在 Codes32SetStorageFile 之后调用。
// 返回从 .reg 文件导入的条目数；摘要写入引擎日志（Codes32 标签）。
unsigned Codes32AutoRegister(const char *gameDirUtf8, const char *localDirUtf8);