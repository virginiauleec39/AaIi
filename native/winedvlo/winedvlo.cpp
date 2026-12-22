#include "winedvlo/winedvlo.h"
// <gls.h> 定义了 ECSContext / ECSObject / ESLError，legacy_win32_modules.h 依赖它。
#include <gls.h>
#include "runtime/cotopha_port/legacy_win32_modules.h"
#include "runtime/cotopha_port/codes32_exports.h"
#include "platform/log.h"

namespace study::winedvlo {

// WineDvlo 的原生启动入口：把 Win64x（虚拟 DLL 导出层）与 Codes32（注册表层）
// 拼成一套可直接被脚本引擎调用的 Win64x API 兼容运行时。
void Initialize(const char *registryFileUtf8) {
    // 1) Win64x：把所有已实现的 kernel32/user32/... 导出注册进各自的虚拟模块
    //    （legacy_win32_modules.cpp 末尾同时会挂上 advapi32 的 Reg* 导出）。
    Win64xRegisterExports();

    // 2) Codes32：选中本游戏对应的 .reg 文本存储并加载（文件不存在时种子默认键
    //    并落盘；空路径保持纯内存）。
    Codes32SetStorageFile(registryFileUtf8);

    study::platform::LogPrint(study::platform::LogPriority::Info, "WineDvlo",
        "%s native runtime ready (%s + %s), registry=%s",
        kRuntimeName, kDllComponent, kRegistryComponent,
        registryFileUtf8 && *registryFileUtf8 ? registryFileUtf8 : "<memory only>");
}

unsigned AutoRegisterRegistry(const char *gameDirUtf8, const char *localDirUtf8) {
    // Codes32 的启动时自动注册：注册路径键值 + 导入游戏目录中的 .reg 文件。
    return Codes32AutoRegister(gameDirUtf8, localDirUtf8);
}

} // namespace study::winedvlo