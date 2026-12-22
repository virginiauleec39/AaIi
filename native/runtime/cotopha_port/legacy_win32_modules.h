#pragma once

// Win64x 的脚本桥：把脚本里可见的 Windows API 调用（`CallGlobalFunction` ->
// `FindPluginedFunction` -> `CallFunctionWin32x86API`）接到自研虚拟 Win64x DLL
// 运行时的原生处理函数上。

// Returns true when pfnFunc is one of the registered virtual exports and
// stores its call result in `result`.
bool LegacyWin32Invoke(ECSContext &context, FARPROC pfnFunc, ECSObjArray<ECSObject> &lstArg, ESLError &result);

// Win64x：把已实现的全部导出注册进各自的虚拟 Windows 模块（含 advapi32 的
// Codes32 Reg* 导出），幂等。
void Win64xRegisterExports();

// Logs a global script call that matched no script, engine or Win64x API export,
// together with the argument types so missing APIs can be diagnosed from a
// single logcat capture.
void LegacyLogUnresolvedFunction(const wchar_t *name, ECSObjArray<ECSObject> &args);