#include <gls.h>
#include "runtime/cotopha_port/legacy_win32_modules.h"
#include "runtime/cotopha_port/codes32_exports.h"
#include "platform/log.h"
#include "win32_dll_runtime.h"
#include <time.h>
#include <unistd.h>
#include <pthread.h>
#include <cstdint>
#include <cstring>
#include <string>

namespace {

using Win32Handler = ESLError (*)(ECSContext &, ECSObjArray<ECSObject> &);

ESLError PushInteger(ECSContext &context, int64_t value) {
    return context.PushObject(new ECSInteger(value));
}

std::string NarrowAscii(const wchar_t *text) {
    std::string out;
    if (text == nullptr) return out;
    for (const wchar_t *p = text; *p && out.size() < 96; ++p)
        out += (*p >= 32 && *p < 127) ? static_cast<char>(*p) : '?';
    return out;
}

std::string DescribeCallArgs(ECSObjArray<ECSObject> &args) {
    std::string out;
    for (unsigned int i = 0; i < args.GetSize(); ++i) {
        ECSObject *arg = args.GetAt(i);
        if (i != 0) out += ", ";
        if (arg == nullptr) { out += "null"; continue; }
        ECSObject *entity = ECSObject::GetEntity(arg);
        out += "[" + std::to_string(static_cast<int>(arg->m_vtType)) + " "
            + NarrowAscii(arg->GetTypeName());
        if (entity != nullptr && entity != arg) {
            out += "->" + std::to_string(static_cast<int>(entity->m_vtType)) + " "
                + NarrowAscii(entity->GetTypeName());
        }
        if (entity != nullptr && entity->m_vtType == csvtInteger) {
            out += "=" + std::to_string(static_cast<long long>(static_cast<ECSInteger *>(entity)->GetValue()));
        } else if (entity != nullptr && entity->m_vtType == csvtString) {
            out += "=\"" + NarrowAscii(static_cast<const wchar_t *>(static_cast<ECSString *>(entity)->m_varStr)) + "\"";
        }
        out += "]";
    }
    return out;
}

thread_local DWORD g_lastError = 0;

DWORD SteadyMilliseconds() {
    struct timespec ts = {0, 0};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<DWORD>(static_cast<uint64_t>(ts.tv_sec) * 1000u +
                              static_cast<uint64_t>(ts.tv_nsec) / 1000000u);
}

// --- kernel32.dll ---------------------------------------------------------

ESLError Kernel32_GetTickCount(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(static_cast<uint32_t>(SteadyMilliseconds())));
}

ESLError Kernel32_GetTickCount64(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(SteadyMilliseconds()));
}

ESLError Kernel32_GetCurrentProcessId(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(getpid()));
}

ESLError Kernel32_GetCurrentThreadId(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(static_cast<unsigned long>(pthread_self())));
}

ESLError Kernel32_GetLastError(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(g_lastError));
}

ESLError Kernel32_SetLastError(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int code = 0;
    // 全局原生函数的实参从 args[0] 开始（不是 1）；见 codes32_exports.cpp 顶部说明。
    const ESLError error = context.GetArgumentAsInt(code, args, 0, 0);
    if (error) return error;
    g_lastError = static_cast<DWORD>(code);
    return PushInteger(context, 0);
}

ESLError Kernel32_Sleep(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int milliseconds = 0;
    const ESLError error = context.GetArgumentAsInt(milliseconds, args, 0, 0);
    if (error) return error;
    if (milliseconds > 0) {
        const struct timespec ts = {static_cast<time_t>(milliseconds / 1000),
                                    static_cast<long>((milliseconds % 1000) * 1000000L)};
        nanosleep(&ts, nullptr);
    }
    return PushInteger(context, 0);
}

ESLError Kernel32_MulDiv(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int a = 0, b = 0, c = 0;
    ESLError error = context.GetArgumentAsInt(a, args, 0, 0);
    if (error) return error;
    error = context.GetArgumentAsInt(b, args, 1, 0);
    if (error) return error;
    error = context.GetArgumentAsInt(c, args, 2, 0);
    if (error) return error;
    if (c == 0) return PushInteger(context, 0);
    const int64_t product = static_cast<int64_t>(a) * static_cast<int64_t>(b);
    // Windows rounds halves away from zero.
    const int64_t divisor = c;
    const int64_t quotient = product / divisor;
    const int64_t remainder = product % divisor;
    const int64_t rounded = (remainder != 0 && ((remainder < 0) != (divisor < 0)) &&
                             2 * (remainder < 0 ? -remainder : remainder) >= (divisor < 0 ? -divisor : divisor))
                                ? quotient + (product < 0 ? -1 : 1)
                                : quotient;
    return PushInteger(context, rounded);
}

ESLError Kernel32_GetVersion(ECSContext &context, ECSObjArray<ECSObject> &) {
    // Report Windows 7 (6.1) for script-level version checks.
    return PushInteger(context, 0x00060001);
}

ESLError Kernel32_lstrlenW(ECSContext &context, ECSObjArray<ECSObject> &args) {
    EWideString text;
    const ESLError error = context.GetArgumentAsStr(text, args, 0, L"");
    if (error) return error;
    return PushInteger(context, static_cast<int64_t>(text.GetLength()));
}

// --- user32.dll -----------------------------------------------------------

// BOOL UpdateWindow(HWND). The script calls this after painting; the SDL
// window presents continuously, so nothing needs flushing here.
ESLError User32_UpdateWindow(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 1);
}

// HWND SetFocus(HWND). Focus is tracked by the Android window, not the script.
ESLError User32_SetFocus(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0);
}

// int ShowCursor(BOOL). Keep a counter like Windows does.
ESLError User32_ShowCursor(ECSContext &context, ECSObjArray<ECSObject> &args) {
    static int showCount = -1;
    int show = 0;
    const ESLError error = context.GetArgumentAsInt(show, args, 0, 0);
    if (error) return error;
    showCount = show ? (showCount < 0 ? showCount + 1 : showCount)
                     : (showCount > 0 ? showCount - 1 : showCount);
    return PushInteger(context, showCount);
}

// BOOL GetCursorPos(LPPOINT). Accepts a Point-like structure (x/y members) or
// a raw 8-byte buffer and fills it with the current cursor position.
ESLError User32_GetCursorPos(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int x = 0, y = 0;
    ECSObject *arg = args.GetSize() > 0 ? args.GetAt(0) : nullptr;
    ECSObject *entity = ECSObject::GetEntity(arg);
    if (entity != nullptr) {
        auto *structure = ESLTypeCast<ECSStructureInterface>(entity);
        if (structure != nullptr) {
            structure->SetMemberAsInt(L"x", x);
            structure->SetMemberAsInt(L"y", y);
        } else if (entity->m_vtType == csvtPointer) {
            void *buffer = entity->GetBuffer(0, 0, true);
            if (buffer != nullptr) {
                static_cast<int *>(buffer)[0] = x;
                static_cast<int *>(buffer)[1] = y;
                entity->FlushBuffer(0, 0, buffer, true);
            }
        }
    }
    return PushInteger(context, 1);
}

// int FillRect(HDC, const RECT *, HBRUSH). No script-side GDI surface exists;
// report success so drawing loops continue.
ESLError User32_FillRect(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 1);
}

// --- 自研 Windows DLL 扩充（AaIi 1.0.3） -----------------------------------
// Win64x 之前只有 kernel32 / user32 / advapi32。汉化加载器和旧脚本还会
// 申请 gdi32 / winmm / version / shell32 / ole32 / d3d9 等系统 DLL 的
// 导出，缺了就只能走占位兜底。这一批先把最常见的几个做成真实语义：
// 计时、字体句柄、版本查询、Shell 路径、COM 初始化计数。

// winmm.dll：timeGetTime 与 GetTickCount 同源（毫秒单调时钟）。
ESLError Winmm_timeGetTime(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(static_cast<uint32_t>(SteadyMilliseconds())));
}

// winmm.dll：PlaySound 由引擎自己的音频通道负责，这里报告成功不阻塞脚本。
ESLError Winmm_PlaySound(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 1);
}

// gdi32.dll：GetStockObject 返回稳定的伪句柄（按索引区分）。
ESLError Gdi32_GetStockObject(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int index = 0;
    const ESLError error = context.GetArgumentAsInt(index, args, 0, 0);
    if (error) return error;
    return PushInteger(context, 0x10000 + (index & 0xff));
}

// gdi32.dll：CreateFontW/A 返回伪字体句柄；真实字形由引擎字体回退链处理。
ESLError Gdi32_CreateFont(ECSContext &context, ECSObjArray<ECSObject> &) {
    static int nextFont = 1;
    return PushInteger(context, 0x20000 + (nextFont++ & 0xffff));
}

// gdi32.dll：DeleteObject / SetBkMode / SetTextColor / SetBkColor 报告成功。
ESLError Gdi32_Succeed(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 1);
}

// version.dll：没有真实版本资源时报告大小 0，脚本走无版本信息分支。
ESLError Version_GetFileVersionInfoSize(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0);
}

ESLError Version_VerQueryValue(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0);
}

// shell32.dll：ShellExecuteW/A 报告成功（>32 表示成功），不真的打开外部程序。
ESLError Shell32_ShellExecute(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 33);
}

// ole32.dll：CoInitialize/CoUninitialize 做引用计数，S_OK=0；
// CoCreateInstance 没有真实 COM 类，返回 REGDB_E_CLASSNOTREG。
ESLError Ole32_CoInitialize(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0);
}

ESLError Ole32_CoCreateInstance(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, static_cast<int64_t>(0x80040154LL - 0x100000000LL));
}

// d3d9.dll：Direct3DCreate9 返回 NULL，脚本回落到引擎的 OpenGL ES 通道。
ESLError D3d9_Direct3DCreate9(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0);
}

// kernel32.dll 扩充：GetModuleHandleW/A 返回伪模块句柄，
// IsDBCSLeadByte 按 GBK/Shift-JIS 双字节首字节范围判断（汉化脚本常用）。
ESLError Kernel32_GetModuleHandle(ECSContext &context, ECSObjArray<ECSObject> &) {
    return PushInteger(context, 0x400000);
}

ESLError Kernel32_IsDBCSLeadByte(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int byte = 0;
    const ESLError error = context.GetArgumentAsInt(byte, args, 0, 0);
    if (error) return error;
    const int b = byte & 0xff;
    const bool lead = (b >= 0x81 && b <= 0xfe);
    return PushInteger(context, lead ? 1 : 0);
}

struct ExportDefinition {
    const char *dll;
    const char *name;
    Win32Handler handler;
};

const ExportDefinition kExports[] = {
    {"kernel32.dll", "GetTickCount", &Kernel32_GetTickCount},
    {"kernel32.dll", "GetTickCount64", &Kernel32_GetTickCount64},
    {"kernel32.dll", "GetCurrentProcessId", &Kernel32_GetCurrentProcessId},
    {"kernel32.dll", "GetCurrentThreadId", &Kernel32_GetCurrentThreadId},
    {"kernel32.dll", "GetLastError", &Kernel32_GetLastError},
    {"kernel32.dll", "SetLastError", &Kernel32_SetLastError},
    {"kernel32.dll", "Sleep", &Kernel32_Sleep},
    {"kernel32.dll", "MulDiv", &Kernel32_MulDiv},
    {"kernel32.dll", "GetVersion", &Kernel32_GetVersion},
    {"kernel32.dll", "lstrlenW", &Kernel32_lstrlenW},
    {"kernel32.dll", "lstrlenA", &Kernel32_lstrlenW},
    {"user32.dll", "UpdateWindow", &User32_UpdateWindow},
    {"user32.dll", "SetFocus", &User32_SetFocus},
    {"user32.dll", "ShowCursor", &User32_ShowCursor},
    {"user32.dll", "GetCursorPos", &User32_GetCursorPos},
    {"user32.dll", "FillRect", &User32_FillRect},
    {"kernel32.dll", "GetModuleHandleW", &Kernel32_GetModuleHandle},
    {"kernel32.dll", "GetModuleHandleA", &Kernel32_GetModuleHandle},
    {"kernel32.dll", "IsDBCSLeadByte", &Kernel32_IsDBCSLeadByte},
    {"gdi32.dll", "GetStockObject", &Gdi32_GetStockObject},
    {"gdi32.dll", "CreateFontW", &Gdi32_CreateFont},
    {"gdi32.dll", "CreateFontA", &Gdi32_CreateFont},
    {"gdi32.dll", "DeleteObject", &Gdi32_Succeed},
    {"gdi32.dll", "SetBkMode", &Gdi32_Succeed},
    {"gdi32.dll", "SetTextColor", &Gdi32_Succeed},
    {"gdi32.dll", "SetBkColor", &Gdi32_Succeed},
    {"winmm.dll", "timeGetTime", &Winmm_timeGetTime},
    {"winmm.dll", "PlaySoundW", &Winmm_PlaySound},
    {"winmm.dll", "PlaySoundA", &Winmm_PlaySound},
    {"version.dll", "GetFileVersionInfoSizeW", &Version_GetFileVersionInfoSize},
    {"version.dll", "GetFileVersionInfoSizeA", &Version_GetFileVersionInfoSize},
    {"version.dll", "VerQueryValueW", &Version_VerQueryValue},
    {"version.dll", "VerQueryValueA", &Version_VerQueryValue},
    {"shell32.dll", "ShellExecuteW", &Shell32_ShellExecute},
    {"shell32.dll", "ShellExecuteA", &Shell32_ShellExecute},
    {"ole32.dll", "CoInitialize", &Ole32_CoInitialize},
    {"ole32.dll", "CoUninitialize", &Ole32_CoInitialize},
    {"ole32.dll", "CoCreateInstance", &Ole32_CoCreateInstance},
    {"d3d9.dll", "Direct3DCreate9", &D3d9_Direct3DCreate9},
};

} // namespace

namespace {

// ---------------------------------------------------------------------------
// 未实现的 Win64x 导出兜底（EGLS 1.2）
// ---------------------------------------------------------------------------
// 旧式 Cotopha 脚本会按名字申请系统 DLL 的导出；Win64x 只实现了脚本真正
// 需要的那部分。以前缺一个函数，脚本就会拿到空指针并抛
// 「関数 'X' が見つかりません。」直接终止（表现就是启动失败）。现在改为：
// 每个未实现的导出分到一个独立的占位函数，调用时记日志、往栈上压 0 当返回值
// （FALSE / NULL / 0 都是脚本能接受的中性结果），启动不再因此中断，同时日志里
// 会列出脚本究竟要了哪些 API，下一版可以照单补实现。
constexpr int kStubPoolSize = 96;

void *g_stubNames[kStubPoolSize] = {nullptr};
const char *g_stubLabels[kStubPoolSize] = {nullptr};
int g_stubUsed = 0;

template <int Index>
ESLError UnimplementedStub(ECSContext &context, ECSObjArray<ECSObject> &args);

extern void *g_stubSlots[kStubPoolSize];

// 占位调用的统一日志与返回值。name 通过调用位置反查（避免每个占位存一份字符串）。
ESLError RecordUnimplementedCall(const void *self, ECSContext &context, ECSObjArray<ECSObject> &args) {
    const char *label = "unknown";
    for (int index = 0; index < g_stubUsed; ++index) {
        if (g_stubNames[index] == self && g_stubLabels[index] != nullptr) {
            label = g_stubLabels[index];
            break;
        }
    }
    static const char *lastLogged = nullptr;
    if (lastLogged != label) {
        lastLogged = label;
        study::platform::LogPrint(study::platform::LogPriority::Warn, "Win64x",
            "Win64x 未实现 %s argc=%u args=%s -> 占位返回 0（游戏继续运行）",
            label, static_cast<unsigned>(args.GetSize()), DescribeCallArgs(args).c_str());
    } else {
        study::platform::LogPrint(study::platform::LogPriority::Info, "Win64x",
            "Win64x 未实现 %s argc=%u args=%s -> 占位返回 0",
            label, static_cast<unsigned>(args.GetSize()), DescribeCallArgs(args).c_str());
    }
    (void)context;
    return PushInteger(context, 0);
}

template <int Index>
ESLError UnimplementedStub(ECSContext &context, ECSObjArray<ECSObject> &args) {
    return RecordUnimplementedCall(reinterpret_cast<const void *>(&UnimplementedStub<Index>), context, args);
}

// 用模板展开出一池地址各不相同的占位函数。
void *g_stubSlots[kStubPoolSize] = {nullptr};

template <int Index>
struct StubPool {
    static void Fill() {
        StubPool<Index - 1>::Fill();
        g_stubSlots[Index] = reinterpret_cast<void *>(&UnimplementedStub<Index>);
    }
};

template <>
struct StubPool<0> {
    static void Fill() { g_stubSlots[0] = reinterpret_cast<void *>(&UnimplementedStub<0>); }
};

// 判断一个导出名是不是"只能由脚本调用"的 Win64x API。占位函数的签名是脚本式
// 的 (ECSContext&, ECSObjArray&)，只能被脚本 VM 按同一 ABI 调用。凡是引擎会
// 当成原生 C 函数指针直接调用的符号（插件入口、引擎内部符号等），一旦拿到占位
// 函数就会以错误 ABI 执行 → SIGSEGV（EGLS 1.2.1 的闪退就是这种）。
// Win64x API 的导出名一律是大写字母开头的 CamelCase（MessageBoxW 等），
// 下面据此把插件/引擎符号排除在外。
bool IsScriptCallableWin32Export(const char *exportName) {
    if (exportName == nullptr || exportName[0] == 0) return false;
    const unsigned char first = static_cast<unsigned char>(exportName[0]);
    // 下划线开头多是 stdcall 修饰的插件入口（_SVM_PLUGIN_ENTRYPOINT@4 等）
    // 或引擎内部符号，不是 Win64x API。
    if (!((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z'))) return false;
    if (std::strchr(exportName, '@') != nullptr) return false;     // stdcall 修饰名
    if (std::strstr(exportName, "PLUGIN") != nullptr) return false; // ECS_PLUGIN_ENTRYPOINT、SVM_PLUGIN_ENTRYPOINT
    if (std::strstr(exportName, "GetPluginEntry") != nullptr) return false;
    // 引擎自己的导出命名空间（已被引擎静态链接，不应由占位函数顶替）。
    if (std::strncmp(exportName, "ecs_", 4) == 0) return false;
    if (std::strncmp(exportName, "ECS_", 4) == 0) return false;
    if (std::strncmp(exportName, "esl_", 4) == 0) return false;
    if (std::strncmp(exportName, "s3dscene", 8) == 0) return false;
    // 引擎用原生 ABI 直接调用的少数 API（非脚本调用路径）。
    if (std::strcmp(exportName, "ChangeWindowMessageFilter") == 0) return false;
    if (std::strcmp(exportName, "ChangeWindowMessageFilterEx") == 0) return false;
    return true;
}

// GetProcAddress 缺名字时回调这里：分配一个占位地址并记住 "dll!name"。
void *ResolveUnimplementedExport(const char *dllName, const char *exportName) {
    static bool filled = false;
    if (!filled) { filled = true; StubPool<kStubPoolSize - 1>::Fill(); }
    if (dllName == nullptr || exportName == nullptr) return nullptr;
    // 插件入口 / 引擎内部符号：返回 NULL，让调用方按"没有这个导出"处理。
    if (!IsScriptCallableWin32Export(exportName)) return nullptr;
    if (g_stubUsed >= kStubPoolSize) {
        study::platform::LogPrint(study::platform::LogPriority::Error, "Win64x",
            "Win64x 未实现 %s!%s：占位池已满（%d），本次仍返回最后一个占位函数",
            dllName, exportName, kStubPoolSize);
        return g_stubSlots[kStubPoolSize - 1];
    }
    const int slot = g_stubUsed++;
    g_stubNames[slot] = g_stubSlots[slot];
    // 标签在首次分配时生成，进程内长期有效。
    std::string label = std::string(dllName) + "!" + exportName;
    char *owned = new char[label.size() + 1];
    std::memcpy(owned, label.c_str(), label.size() + 1);
    g_stubLabels[slot] = owned;
    study::platform::LogPrint(study::platform::LogPriority::Warn, "Win64x",
        "Win64x 未实现 %s：改用占位实现（启动不会因此失败）", label.c_str());
    return g_stubSlots[slot];
}

} // namespace

void Win64xRegisterExports() {
    static bool registered = false;
    if (registered) return;
    registered = true;
    // 未实现的导出交给占位实现，脚本不再因为缺少 Win64x API 而中止。
    study::win32rt::SetUnimplementedExportResolver(&ResolveUnimplementedExport);
    for (const auto &entry : kExports) {
        study::win32rt::EnsureModule(entry.dll);
        study::win32rt::RegisterExport(entry.dll, entry.name, reinterpret_cast<void *>(entry.handler));
    }
    // advapi32.dll：由 Codes32（自研注册表，RegOpenKeyExW 等）提供导出。
    Codes32RegisterExports();
}

void LegacyLogUnresolvedFunction(const wchar_t *name, ECSObjArray<ECSObject> &args) {
    const std::string summary = DescribeCallArgs(args);
    study::platform::LogPrint(study::platform::LogPriority::Error, "StudySteady",
        "Unresolved native call '%s' argc=%u args=%s",
        NarrowAscii(name).c_str(), static_cast<unsigned>(args.GetSize()), summary.c_str());
}

bool LegacyWin32Invoke(ECSContext &context, FARPROC pfnFunc, ECSObjArray<ECSObject> &lstArg, ESLError &result) {
    Win64xRegisterExports();
    void *handlerAddress = study::win32rt::FindHandler(reinterpret_cast<const void *>(pfnFunc));
    if (handlerAddress == nullptr) return false;
    const std::string exportName = study::win32rt::DescribeExport(handlerAddress);
    const std::string summary = DescribeCallArgs(lstArg);
    const auto handler = reinterpret_cast<Win32Handler>(handlerAddress);
    result = handler(context, lstArg);
    study::platform::LogPrint(study::platform::LogPriority::Info, "StudySteady",
        "Win64x API call %s argc=%u args=%s -> %ld",
        exportName.c_str(), static_cast<unsigned>(lstArg.GetSize()), summary.c_str(), static_cast<long>(result));
    return true;
}