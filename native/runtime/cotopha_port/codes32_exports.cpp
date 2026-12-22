#include <gls.h>
#include "runtime/cotopha_port/codes32_exports.h"
#include "platform/log.h"
#include "win32_dll_runtime.h"
#include "codes32.h"
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <cwchar>
#include <string>
#include <vector>

// ===========================================================================
// Codes32 — advapi32.dll 的 Reg* 导出实现
// ===========================================================================
//
// 参数约定（EGLS 1.2 修正）：
//   脚本引擎调用全局原生函数时，m_arg.m_varArray[0] 就是 Win32 原型的第一个
//   参数（见 ECSContext::Call_Sleep / ExecuteExCallArguments —— 只有成员函数
//   才会在 [0] 放 this）。因此：
//       RegOpenKeyExA(hKey, lpSubKey, ulOptions, samDesired, phkResult)
//       ->  hKey=args[0]  lpSubKey=args[1]  ...  phkResult=args[4]
//   上一版把所有下标都多写了 1（把 args[1] 当 hKey 读整数），字符串参数转整数
//   失败后每次调用都直接返回 ERROR_INVALID_PARAMETER(87)，游戏脚本里的注册表
//   读写因此全部失效。下面所有处理函数都按 0 基下标读取，并与 Win32 原型逐位
//   对齐（注释里标出每个位置对应的形参）。
//
// 出参约定：脚本可能用 Integer 变量（按引用）、Pointer(&var / &buffer)、
// Buffer 或 String 变量接收结果 —— 下面的 Write* 辅助函数同时兼容这些形态。

namespace {

using namespace study::win32rt;

// --- 读取实参 ---------------------------------------------------------------

ECSObject *ArgAt(ECSObjArray<ECSObject> &args, int index) {
    if (index < 0 || static_cast<unsigned>(index) >= args.GetSize()) return nullptr;
    return args.GetAt(index);
}

ECSObject *RawEntity(ECSObject *raw) { return raw ? ECSObject::GetEntity(raw) : nullptr; }

ECSObject *ArgEntity(ECSObjArray<ECSObject> &args, int index) { return RawEntity(ArgAt(args, index)); }

// 读取整数（Integer / Real / 可转整数的引用）；缺省参数按 0 处理。
bool ReadI64(ECSContext &context, ECSObjArray<ECSObject> &args, int index, int64_t &out) {
    out = 0;
    if (ArgAt(args, index) == nullptr) return true;
    ECSObject *entity = ArgEntity(args, index);
    if (entity == nullptr) return true;
    if (entity->m_vtType == csvtInteger) {
        out = static_cast<ECSInteger *>(entity)->GetValue();
        return true;
    }
    if (entity->m_vtType == csvtReal) {
        out = static_cast<int64_t>(static_cast<ECSReal *>(entity)->m_varReal);
        return true;
    }
    int value = 0;
    if (context.GetArgumentAsInt(value, args, index, 0)) return false;
    out = value;
    return true;
}

// 读取字符串（String 变量/字面量/引用）。也接受 Pointer/Buffer 里的
// UTF-16LE 字符串（某些脚本把键名放在缓冲区里传进来）。
bool ReadUtf8(ECSContext &context, ECSObjArray<ECSObject> &args, int index, std::string &out) {
    out.clear();
    if (ArgAt(args, index) == nullptr) return true;
    EWideString text;
    if (context.GetArgumentAsStr(text, args, index, L"") == eslErrSuccess) {
        out = RegistryWideToUtf8(text.CharPtr(), text.GetLength());
        return true;
    }
    ECSObject *entity = ArgEntity(args, index);
    if (entity && (entity->m_vtType == csvtPointer || entity->m_vtType == csvtBuffer)) {
        // 最多看 1024 字节的 UTF-16LE 文本（到 NUL 为止）。
        std::string bytes;
        if (entity->m_vtType == csvtPointer) {
            void *p = entity->GetBuffer(0, 1024, false);
            if (!p) p = entity->GetBuffer(0, 2, false);
            if (!p) return false;
            // 逐字符读取到 NUL（避免越过缓冲区末尾）。
            for (int i = 0; i < 512; ++i) {
                void *q = entity->GetBuffer(i * 2, 2, false);
                if (!q) break;
                uint16_t unit = 0;
                std::memcpy(&unit, q, 2);
                if (unit == 0) break;
                bytes.push_back(char(unit & 0xff));
                bytes.push_back(char(unit >> 8));
            }
        } else {
            auto *buffer = static_cast<ECSBuffer *>(entity);
            const uint8_t *raw = buffer->GetBuffer() ? static_cast<const uint8_t *>(buffer->GetBuffer()) : nullptr;
            const size_t available = raw ? static_cast<size_t>(buffer->GetLength()) : 0;
            for (size_t i = 0; i + 1 < available && i < 1024; i += 2) {
                uint16_t unit = 0;
                std::memcpy(&unit, raw + i, 2);
                if (unit == 0) break;
                bytes.push_back(char(unit & 0xff));
                bytes.push_back(char(unit >> 8));
            }
        }
        for (size_t i = 0; i + 1 < bytes.size(); i += 2) {
            uint32_t unit = uint32_t(uint8_t(bytes[i])) | (uint32_t(uint8_t(bytes[i + 1])) << 8);
            if (unit >= 0xd800 && unit <= 0xdbff && i + 3 < bytes.size()) {
                const uint32_t low = uint32_t(uint8_t(bytes[i + 2])) | (uint32_t(uint8_t(bytes[i + 3])) << 8);
                if (low >= 0xdc00 && low <= 0xdfff) { unit = 0x10000 + ((unit - 0xd800) << 10) + (low - 0xdc00); i += 2; }
            }
            // UTF-16 → UTF-8（经 RegistryEncode/Decode 的公共辅助解码）
            std::vector<uint8_t> encoded = {uint8_t(unit & 0xff), uint8_t(unit >> 8)};
            if (unit > 0xffff) {
                const uint32_t v = unit - 0x10000;
                const uint16_t hi = uint16_t(0xd800 + (v >> 10)), lo = uint16_t(0xdc00 + (v & 0x3ff));
                encoded = {uint8_t(hi & 0xff), uint8_t(hi >> 8), uint8_t(lo & 0xff), uint8_t(lo >> 8)};
            }
            out += RegistryDecodeSz(encoded);
        }
        return true;
    }
    return false;
}

// 数值出参/入参：从 Integer、Pointer(4 字节)、Buffer(≥4 字节) 中读出 32 位值。
bool ReadU32(ECSObject *raw, uint32_t &value) {
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) return false;
    if (entity->m_vtType == csvtInteger) {
        value = static_cast<uint32_t>(static_cast<ECSInteger *>(entity)->GetValue());
        return true;
    }
    if (entity->m_vtType == csvtPointer) {
        void *p = entity->GetBuffer(0, 4, false);
        if (!p) return false;
        std::memcpy(&value, p, 4);
        return true;
    }
    if (entity->m_vtType == csvtBuffer) {
        auto *buffer = static_cast<ECSBuffer *>(entity);
        if (!buffer->GetBuffer() || buffer->GetLength() < 4) return false;
        std::memcpy(&value, buffer->GetBuffer(), 4);
        return true;
    }
    return false;
}

// --- 写出实参 ---------------------------------------------------------------

// 写 32 位 Win32 出参（句柄、类型、大小、计数……）。
bool WriteU32(ECSObject *raw, uint32_t value) {
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) return false;
    if (entity->m_vtType == csvtInteger) {
        static_cast<ECSInteger *>(entity)->SetValue(int64_t(value));
        return true;
    }
    if (entity->m_vtType == csvtPointer) {
        void *p = entity->GetBuffer(0, 4, true);
        if (!p) return false;
        std::memcpy(p, &value, 4);
        entity->FlushBuffer(0, 4, p, true);
        return true;
    }
    if (entity->m_vtType == csvtBuffer) {
        auto *buffer = static_cast<ECSBuffer *>(entity);
        if (buffer->GetBuffer() && buffer->GetLength() >= 4) {
            std::memcpy(buffer->GetBuffer(), &value, 4);
            return true;
        }
        void *p = buffer->PutBuffer(4);
        if (!p) return false;
        std::memcpy(p, &value, 4);
        buffer->Flush(4);
        return true;
    }
    return false;
}

bool WriteBytes(ECSObject *raw, const void *data, size_t size) {
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) return false;
    if (entity->m_vtType == csvtPointer) {
        void *p = entity->GetBuffer(0, static_cast<int>(size), true);
        if (!p) return false;
        if (size) std::memcpy(p, data, size);
        entity->FlushBuffer(0, static_cast<int>(size), p, true);
        return true;
    }
    if (entity->m_vtType == csvtBuffer) {
        auto *buffer = static_cast<ECSBuffer *>(entity);
        if (buffer->GetBuffer() && buffer->GetLength() >= size) {
            std::memcpy(buffer->GetBuffer(), data, size);
            return true;
        }
        void *p = buffer->PutBuffer(static_cast<int>(size));
        if (!p) return false;
        if (size) std::memcpy(p, data, size);
        buffer->Flush(static_cast<int>(size));
        return true;
    }
    return false;
}

bool ReadBytes(ECSObject *raw, size_t size, std::vector<uint8_t> &out) {
    out.clear();
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) return false;
    if (entity->m_vtType == csvtPointer) {
        void *p = entity->GetBuffer(0, static_cast<int>(size), false);
        if (!p) return false;
        out.assign(static_cast<uint8_t *>(p), static_cast<uint8_t *>(p) + size);
        return true;
    }
    if (entity->m_vtType == csvtBuffer) {
        auto *buffer = static_cast<ECSBuffer *>(entity);
        if (!buffer->GetBuffer()) return false;
        const size_t available = std::min<size_t>(buffer->GetLength(), size);
        out.assign(buffer->GetBuffer(), buffer->GetBuffer() + available);
        return true;
    }
    return false;
}

// 找出可以按“脚本字符串”写入的目标：String 变量本身，或指向 String 的
// Pointer（&str）。
ECSString *StringTarget(ECSObject *raw) {
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) return nullptr;
    if (entity->m_vtType == csvtString) return static_cast<ECSString *>(entity);
    if (entity->m_vtType == csvtPointer) {
        auto *ptr = static_cast<ECSPointerReference *>(entity);
        if (ptr->m_iOffset == 0 && ECSObject::IsValidObject(ptr->m_pRef) && ptr->m_pRef->m_vtType == csvtString)
            return static_cast<ECSString *>(ptr->m_pRef);
    }
    return nullptr;
}

// 把 UTF-8 文本写进脚本 String（覆盖原有内容）。
bool WriteTextOut(ECSObject *raw, const std::string &utf8) {
    ECSString *str = StringTarget(raw);
    if (!str) return false;
    const std::wstring wide = RegistryUtf8ToWide(utf8);
    wchar_t *buffer = str->LockBuffer(static_cast<int>(wide.size()) + 1);
    if (!buffer) return false;
    std::wmemcpy(buffer, wide.c_str(), wide.size() + 1);
    str->UnlockBuffer(static_cast<int>(wide.size()));
    return true;
}

// 把注册表值的数据写入脚本出参，返回 Win32 状态：
//   kRegSuccess / kRegMoreData（容量不足，*written 收到所需字节数）/
//   kRegInvalidParameter（目标无法写入）。
// `capacity` 是调用方给的缓冲区字节数（lpcbData 的入值），`hasCapacity`
// 表示脚本确实传了大小参数。
uint32_t WriteValueData(ECSObject *raw, uint32_t type, const std::vector<uint8_t> &data,
                        uint32_t capacity, bool hasCapacity, uint32_t *written) {
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (!entity) { *written = static_cast<uint32_t>(data.size()); return kRegSuccess; } // 只问大小

    const bool isText = type == kRegSz || type == kRegExpandSz;
    if (isText && StringTarget(raw) != nullptr) {
        // 目标（或它指向的变量）是脚本 String：直接替换字符串内容。
        const std::string utf8 = RegistryDecodeSz(data);
        const std::wstring wide = RegistryUtf8ToWide(utf8);
        const uint32_t needed = static_cast<uint32_t>((wide.size() + 1) * sizeof(wchar_t));
        *written = needed;
        if (hasCapacity && capacity < needed) return kRegMoreData;
        return WriteTextOut(raw, utf8) ? kRegSuccess : kRegInvalidParameter;
    }
    if (type == kRegDword && entity->m_vtType == csvtInteger) {
        // 脚本用 Integer 变量接收 DWORD 值。
        static_cast<ECSInteger *>(entity)->SetValue(int64_t(RegistryDecodeDword(data)));
        *written = 4;
        return kRegSuccess;
    }
    *written = static_cast<uint32_t>(data.size());
    if (hasCapacity && capacity < data.size()) return kRegMoreData;
    return WriteBytes(raw, data.data(), data.size()) ? kRegSuccess : kRegInvalidParameter;
}

// 读取 RegSetValueEx 的数据参数：字符串变量 → UTF-16LE；DWORD + Integer →
// 4 字节；其余按 Pointer/Buffer 读 sizeValue 字节。
bool ReadValueData(ECSContext &context, ECSObjArray<ECSObject> &args, int index, uint32_t type,
                   int64_t sizeValue, std::vector<uint8_t> &data) {
    ECSObject *raw = ArgAt(args, index);
    ECSObject *entity = raw ? ECSObject::GetEntity(raw) : nullptr;
    if (type == kRegSz || type == kRegExpandSz) {
        EWideString text;
        if (raw && context.GetArgumentAsStr(text, args, index, L"") == eslErrSuccess) {
            data = RegistryEncodeSz(RegistryWideToUtf8(text.CharPtr(), text.GetLength()));
            return true;
        }
    }
    if (type == kRegDword && entity && entity->m_vtType == csvtInteger) {
        data = RegistryEncodeDword(static_cast<uint32_t>(static_cast<ECSInteger *>(entity)->GetValue()));
        return true;
    }
    if (sizeValue <= 0) { data.clear(); return true; }
    return ReadBytes(raw, static_cast<size_t>(sizeValue), data);
}

ESLError PushLong(ECSContext &context, uint32_t status) {
    return context.PushObject(new ECSInteger(static_cast<int64_t>(static_cast<int32_t>(status))));
}

uint32_t ToU32(int64_t value) { return static_cast<uint32_t>(value); }

void LogCall(const char *function, const std::string &detail) {
    study::platform::LogPrint(study::platform::LogPriority::Info, "Codes32", "Codes32: %s(%s)",
        function, detail.c_str());
}

std::string HandleText(uint32_t handle) {
    char buffer[16];
    std::snprintf(buffer, sizeof(buffer), "0x%08x", handle);
    return buffer;
}

// --- RegOpenKeyEx / RegCreateKeyEx / RegOpenKey / RegCreateKey ---------------

template <bool Create>
ESLError Registry_OpenOrCreate(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // RegOpenKeyEx:   (hKey=0, lpSubKey=1, ulOptions=2, samDesired=3, phkResult=4)
    // RegCreateKeyEx: (hKey=0, lpSubKey=1, Reserved=2, lpClass=3, dwOptions=4,
    //                  samDesired=5, lpSecurityAttributes=6, phkResult=7, lpdwDisposition=8)
    int64_t parent = 0;
    std::string subKey;
    if (!ReadI64(context, args, 0, parent) || !ReadUtf8(context, args, 1, subKey))
        return PushLong(context, kRegInvalidParameter);
    uint32_t handle = 0, disposition = 0;
    const uint32_t status = RegistryOpenKey(ToU32(parent), subKey, &handle, Create, &disposition);
    if (status == kRegSuccess) {
        const int resultIndex = Create ? 7 : 4;
        if (!WriteU32(ArgAt(args, resultIndex), handle))
            study::platform::LogPrint(study::platform::LogPriority::Warn, "Codes32",
                "Codes32: could not store the new key handle in the script out parameter (arg %d)", resultIndex);
        if (Create) WriteU32(ArgAt(args, 8), disposition);
        LogCall(Create ? "RegCreateKeyEx" : "RegOpenKeyEx",
            "\"" + subKey + "\") -> 0 handle=" + HandleText(handle));
    } else {
        LogCall(Create ? "RegCreateKeyEx" : "RegOpenKeyEx",
            "\"" + subKey + "\") -> " + std::to_string(status));
    }
    return PushLong(context, status);
}

// RegOpenKey(hKey=0, lpSubKey=1, phkResult=2) / RegCreateKey(hKey=0, lpSubKey=1, phkResult=2)
template <bool Create>
ESLError Registry_OpenOrCreateSimple(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int64_t parent = 0;
    std::string subKey;
    if (!ReadI64(context, args, 0, parent) || !ReadUtf8(context, args, 1, subKey))
        return PushLong(context, kRegInvalidParameter);
    uint32_t handle = 0, disposition = 0;
    const uint32_t status = RegistryOpenKey(ToU32(parent), subKey, &handle, Create, &disposition);
    if (status == kRegSuccess) {
        if (!WriteU32(ArgAt(args, 2), handle))
            study::platform::LogPrint(study::platform::LogPriority::Warn, "Codes32",
                "Codes32: could not store the new key handle in the script out parameter (arg 2)");
        LogCall(Create ? "RegCreateKey" : "RegOpenKey", "\"" + subKey + "\") -> 0 handle=" + HandleText(handle));
    }
    return PushLong(context, status);
}

// --- RegQueryValueEx --------------------------------------------------------

ESLError Registry_QueryValueEx(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpValueName=1, lpReserved=2, lpType=3, lpData=4, lpcbData=5)
    int64_t handle = 0;
    std::string name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, name))
        return PushLong(context, kRegInvalidParameter);
    uint32_t type = 0;
    std::vector<uint8_t> data;
    const uint32_t status = RegistryQueryValue(ToU32(handle), name, &type, &data);
    if (status != kRegSuccess) {
        LogCall("RegQueryValueEx", "\"" + name + "\") -> " + std::to_string(status));
        return PushLong(context, status);
    }
    WriteU32(ArgAt(args, 3), type);
    ECSObject *dataArg = ArgAt(args, 4);
    ECSObject *sizeArg = ArgAt(args, 5);
    uint32_t capacity = 0;
    const bool hasCapacity = ReadU32(sizeArg, capacity);
    uint32_t written = 0;
    const uint32_t result = WriteValueData(dataArg, type, data, capacity, hasCapacity, &written);
    if (sizeArg) WriteU32(sizeArg, written);
    LogCall("RegQueryValueEx", "\"" + name + "\") -> " + std::to_string(result) + " type=" + std::to_string(type));
    return PushLong(context, result);
}

// --- RegSetValueEx ----------------------------------------------------------

ESLError Registry_SetValueEx(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpValueName=1, Reserved=2, dwType=3, lpData=4, cbData=5)
    int64_t handle = 0, typeValue = kRegBinary, sizeValue = 0;
    std::string name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, name) ||
        !ReadI64(context, args, 3, typeValue) || !ReadI64(context, args, 5, sizeValue))
        return PushLong(context, kRegInvalidParameter);
    const uint32_t type = ToU32(typeValue);
    std::vector<uint8_t> data;
    if (!ReadValueData(context, args, 4, type, sizeValue, data))
        return PushLong(context, kRegInvalidParameter);
    const uint32_t status = RegistrySetValue(ToU32(handle), name, type, data);
    LogCall("RegSetValueEx", "\"" + name + "\") -> " + std::to_string(status));
    return PushLong(context, status);
}

// --- RegQueryValue（旧式接口，只有 REG_SZ） -----------------------------------

ESLError Registry_QueryValueLegacy(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpValueName=1, lpData=2, lpcbData=3)
    int64_t handle = 0;
    std::string name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, name))
        return PushLong(context, kRegInvalidParameter);
    uint32_t type = 0;
    std::vector<uint8_t> data;
    uint32_t status = RegistryQueryValue(ToU32(handle), name, &type, &data);
    if (status == kRegSuccess && type != kRegSz && type != kRegExpandSz) return PushLong(context, kRegInvalidParameter);
    if (status != kRegSuccess) return PushLong(context, status);
    uint32_t capacity = 0;
    const bool hasCapacity = ReadU32(ArgAt(args, 3), capacity);
    uint32_t written = 0;
    const uint32_t result = WriteValueData(ArgAt(args, 2), type, data, capacity, hasCapacity, &written);
    if (ArgAt(args, 3)) WriteU32(ArgAt(args, 3), written);
    return PushLong(context, result);
}

// --- RegSetValue（旧式接口） ---------------------------------------------------

ESLError Registry_SetValueLegacy(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpValueName=1, dwType=2, lpData=3, cbData=4)
    int64_t handle = 0, typeValue = kRegSz, sizeValue = 0;
    std::string name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, name) ||
        !ReadI64(context, args, 2, typeValue) || !ReadI64(context, args, 4, sizeValue))
        return PushLong(context, kRegInvalidParameter);
    std::vector<uint8_t> data;
    if (!ReadValueData(context, args, 3, ToU32(typeValue), sizeValue, data))
        return PushLong(context, kRegInvalidParameter);
    return PushLong(context, RegistrySetValue(ToU32(handle), name, ToU32(typeValue), data));
}

// --- RegGetValue ------------------------------------------------------------

ESLError Registry_GetValue(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpSubKey=1, lpValue=2, dwFlags=3, pdwType=4, pvData=5, pcbData=6)
    int64_t handle = 0, flags = 0;
    std::string subKey, name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, subKey) ||
        !ReadUtf8(context, args, 2, name) || !ReadI64(context, args, 3, flags))
        return PushLong(context, kRegInvalidParameter);
    uint32_t type = 0;
    std::vector<uint8_t> data;
    const uint32_t status = RegistryGetValue(ToU32(handle), subKey, name, ToU32(flags), &type, &data);
    if (status != kRegSuccess) return PushLong(context, status);
    WriteU32(ArgAt(args, 4), type);
    uint32_t capacity = 0;
    const bool hasCapacity = ReadU32(ArgAt(args, 6), capacity);
    uint32_t written = 0;
    const uint32_t result = WriteValueData(ArgAt(args, 5), type, data, capacity, hasCapacity, &written);
    if (ArgAt(args, 6)) WriteU32(ArgAt(args, 6), written);
    return PushLong(context, result);
}

// --- 简单调用 ---------------------------------------------------------------

ESLError Registry_CloseKey(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0)
    int64_t handle = 0;
    if (!ReadI64(context, args, 0, handle)) return PushLong(context, kRegInvalidParameter);
    return PushLong(context, RegistryCloseKey(ToU32(handle)));
}

ESLError Registry_DeleteKey(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpSubKey=1)
    int64_t handle = 0;
    std::string subKey;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, subKey))
        return PushLong(context, kRegInvalidParameter);
    const uint32_t status = RegistryDeleteKey(ToU32(handle), subKey);
    LogCall("RegDeleteKey", "\"" + subKey + "\") -> " + std::to_string(status));
    return PushLong(context, status);
}

// RegDeleteKeyEx(hKey=0, lpSubKey=1, samDesired=2, Reserved=3)：不支持 WOW64
// 视图拆分，直接按普通删除处理。
ESLError Registry_DeleteKeyEx(ECSContext &context, ECSObjArray<ECSObject> &args) {
    return Registry_DeleteKey(context, args);
}

// RegDeleteTree(hKey=0, lpSubKey=1)：递归删除。
ESLError Registry_DeleteTree(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int64_t handle = 0;
    std::string subKey;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, subKey))
        return PushLong(context, kRegInvalidParameter);
    const uint32_t status = RegistryDeleteTree(ToU32(handle), subKey);
    LogCall("RegDeleteTree", "\"" + subKey + "\") -> " + std::to_string(status));
    return PushLong(context, status);
}

ESLError Registry_DeleteValue(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpValueName=1)
    int64_t handle = 0;
    std::string name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, name))
        return PushLong(context, kRegInvalidParameter);
    const uint32_t status = RegistryDeleteValue(ToU32(handle), name);
    LogCall("RegDeleteValue", "\"" + name + "\") -> " + std::to_string(status));
    return PushLong(context, status);
}

ESLError Registry_FlushKey(ECSContext &context, ECSObjArray<ECSObject> &) {
    // 存储在每次修改时已落盘，Flush 只是再确认一次文件。
    RegistrySave();
    return PushLong(context, kRegSuccess);
}

// RegSetKeyValue(hKey=0, lpSubKey=1, lpValueName=2, dwType=3, lpData=4, cbData=5)
ESLError Registry_SetKeyValue(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int64_t handle = 0, typeValue = kRegSz, sizeValue = 0;
    std::string subKey, name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, subKey) ||
        !ReadUtf8(context, args, 2, name) || !ReadI64(context, args, 3, typeValue) ||
        !ReadI64(context, args, 5, sizeValue))
        return PushLong(context, kRegInvalidParameter);
    uint32_t child = 0, disposition = 0;
    uint32_t status = RegistryOpenKey(ToU32(handle), subKey, &child, true, &disposition);
    if (status != kRegSuccess) return PushLong(context, status);
    std::vector<uint8_t> data;
    if (!ReadValueData(context, args, 4, ToU32(typeValue), sizeValue, data)) {
        RegistryCloseKey(child);
        return PushLong(context, kRegInvalidParameter);
    }
    status = RegistrySetValue(child, name, ToU32(typeValue), data);
    RegistryCloseKey(child);
    return PushLong(context, status);
}

// RegDeleteKeyValue(hKey=0, lpSubKey=1, lpValueName=2)
ESLError Registry_DeleteKeyValue(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int64_t handle = 0;
    std::string subKey, name;
    if (!ReadI64(context, args, 0, handle) || !ReadUtf8(context, args, 1, subKey) ||
        !ReadUtf8(context, args, 2, name))
        return PushLong(context, kRegInvalidParameter);
    uint32_t child = 0;
    uint32_t status = RegistryOpenKey(ToU32(handle), subKey, &child, false, nullptr);
    if (status != kRegSuccess) return PushLong(context, status);
    status = RegistryDeleteValue(child, name);
    RegistryCloseKey(child);
    return PushLong(context, status);
}

// 把 UTF-16LE 字符串（注册表返回的数据）写进脚本出参：String / Pointer→String
// 直接替换内容；Pointer/Buffer 写原始 UTF-16LE 字节（含 NUL）。
// 返回 Win32 状态；`writtenChars` 收名字的宽字符数（不含 NUL）。
uint32_t WriteWideNameOut(ECSObject *raw, const std::string &name, uint32_t capacityInChars,
                          bool hasCapacity, uint32_t &writtenChars) {
    const std::vector<uint8_t> encoded = RegistryEncodeSz(name);
    const size_t totalChars = encoded.size() / 2; // 含结尾 NUL
    writtenChars = static_cast<uint32_t>(totalChars ? totalChars - 1 : 0);
    if (RawEntity(raw) == nullptr) return kRegSuccess; // 只问大小
    if (StringTarget(raw) != nullptr) {
        if (hasCapacity && capacityInChars != 0 && totalChars > capacityInChars) return kRegMoreData;
        return WriteTextOut(raw, name) ? kRegSuccess : kRegInvalidParameter;
    }
    if (hasCapacity && capacityInChars != 0 && totalChars > capacityInChars) return kRegMoreData;
    return WriteBytes(raw, encoded.data(), encoded.size()) ? kRegSuccess : kRegInvalidParameter;
}

// --- RegEnumKeyEx -----------------------------------------------------------

ESLError Registry_EnumKeyEx(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, dwIndex=1, lpName=2, lpcchName=3, lpReserved=4, lpClass=5,
    //  lpcchClass=6, lpftLastWriteTime=7)
    int64_t handle = 0, index = 0;
    if (!ReadI64(context, args, 0, handle) || !ReadI64(context, args, 1, index))
        return PushLong(context, kRegInvalidParameter);
    std::string name;
    const uint32_t status = RegistryEnumKey(ToU32(handle), ToU32(index), &name);
    if (status != kRegSuccess) return PushLong(context, status);
    uint32_t capacity = 0;
    const bool hasCapacity = ReadU32(ArgAt(args, 3), capacity);
    uint32_t written = 0;
    const uint32_t result = WriteWideNameOut(ArgAt(args, 2), name, capacity, hasCapacity, written);
    if (result == kRegSuccess || result == kRegMoreData) WriteU32(ArgAt(args, 3), written + 1);
    return PushLong(context, result);
}

// RegEnumKey(hKey=0, dwIndex=1, lpName=2, cchName=3)
ESLError Registry_EnumKeyLegacy(ECSContext &context, ECSObjArray<ECSObject> &args) {
    int64_t handle = 0, index = 0;
    if (!ReadI64(context, args, 0, handle) || !ReadI64(context, args, 1, index))
        return PushLong(context, kRegInvalidParameter);
    std::string name;
    const uint32_t status = RegistryEnumKey(ToU32(handle), ToU32(index), &name);
    if (status != kRegSuccess) return PushLong(context, status);
    uint32_t capacity = 0;
    const bool hasCapacity = ReadU32(ArgAt(args, 3), capacity);
    uint32_t written = 0;
    return PushLong(context, WriteWideNameOut(ArgAt(args, 2), name, capacity, hasCapacity, written));
}

// --- RegEnumValue -----------------------------------------------------------

ESLError Registry_EnumValue(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, dwIndex=1, lpValueName=2, lpcchName=3, lpReserved=4, lpType=5,
    //  lpData=6, lpcbData=7)
    int64_t handle = 0, index = 0;
    if (!ReadI64(context, args, 0, handle) || !ReadI64(context, args, 1, index))
        return PushLong(context, kRegInvalidParameter);
    std::string name;
    uint32_t type = 0;
    std::vector<uint8_t> data;
    const uint32_t status = RegistryEnumValue(ToU32(handle), ToU32(index), &name, &type, &data);
    if (status != kRegSuccess) return PushLong(context, status);
    uint32_t nameCapacity = 0;
    const bool hasNameCapacity = ReadU32(ArgAt(args, 3), nameCapacity);
    uint32_t written = 0;
    const uint32_t nameResult = WriteWideNameOut(ArgAt(args, 2), name, nameCapacity, hasNameCapacity, written);
    if (nameResult == kRegMoreData) {
        WriteU32(ArgAt(args, 3), written + 1);
        return PushLong(context, kRegMoreData);
    }
    WriteU32(ArgAt(args, 3), written + 1);
    WriteU32(ArgAt(args, 5), type);
    uint32_t dataCapacity = 0;
    const bool hasDataCapacity = ReadU32(ArgAt(args, 7), dataCapacity);
    uint32_t dataWritten = 0;
    const uint32_t dataResult = WriteValueData(ArgAt(args, 6), type, data, dataCapacity, hasDataCapacity, &dataWritten);
    if (ArgAt(args, 7)) WriteU32(ArgAt(args, 7), dataWritten);
    return PushLong(context, dataResult);
}

// --- RegQueryInfoKey --------------------------------------------------------

ESLError Registry_QueryInfoKey(ECSContext &context, ECSObjArray<ECSObject> &args) {
    // (hKey=0, lpClass=1, lpcchClass=2, lpReserved=3, lpcSubKeys=4,
    //  lpcbMaxSubKeyLen=5, lpcbMaxClassLen=6, lpcValues=7,
    //  lpcbMaxValueNameLen=8, lpcbMaxValueLen=9, lpcbSecurityDescriptor=10,
    //  lpftLastWriteTime=11)
    int64_t handle = 0;
    if (!ReadI64(context, args, 0, handle)) return PushLong(context, kRegInvalidParameter);
    uint32_t subKeys = 0, values = 0, maxSub = 0, maxName = 0, maxData = 0;
    const uint32_t status = RegistryQueryInfo(ToU32(handle), &subKeys, &values, &maxSub, &maxName, &maxData);
    if (status != kRegSuccess) return PushLong(context, status);
    // lpClass / lpcchClass：类名恒为空串，写入 0 长度。
    ECSObject *classArg = ArgAt(args, 1);
    if (StringTarget(classArg) != nullptr) WriteTextOut(classArg, "");
    WriteU32(ArgAt(args, 2), 0);
    WriteU32(ArgAt(args, 4), subKeys);
    WriteU32(ArgAt(args, 5), maxSub);
    WriteU32(ArgAt(args, 6), 0);
    WriteU32(ArgAt(args, 7), values);
    WriteU32(ArgAt(args, 8), maxName);
    WriteU32(ArgAt(args, 9), maxData);
    WriteU32(ArgAt(args, 10), 0);
    return PushLong(context, kRegSuccess);
}

struct RegistryExport {
    const char *name;
    ESLError (*handler)(ECSContext &, ECSObjArray<ECSObject> &);
};

// A/W 变体共用同一实现：脚本引擎的字符串始终是宽字符，这里按 UTF-8 处理。
const RegistryExport kRegistryExports[] = {
    {"RegOpenKeyExW", &Registry_OpenOrCreate<false>},
    {"RegOpenKeyExA", &Registry_OpenOrCreate<false>},
    {"RegOpenKeyW", &Registry_OpenOrCreateSimple<false>},
    {"RegOpenKeyA", &Registry_OpenOrCreateSimple<false>},
    {"RegCreateKeyExW", &Registry_OpenOrCreate<true>},
    {"RegCreateKeyExA", &Registry_OpenOrCreate<true>},
    {"RegCreateKeyW", &Registry_OpenOrCreateSimple<true>},
    {"RegCreateKeyA", &Registry_OpenOrCreateSimple<true>},
    {"RegCloseKey", &Registry_CloseKey},
    {"RegQueryValueExW", &Registry_QueryValueEx},
    {"RegQueryValueExA", &Registry_QueryValueEx},
    {"RegQueryValueW", &Registry_QueryValueLegacy},
    {"RegQueryValueA", &Registry_QueryValueLegacy},
    {"RegSetValueExW", &Registry_SetValueEx},
    {"RegSetValueExA", &Registry_SetValueEx},
    {"RegSetValueW", &Registry_SetValueLegacy},
    {"RegSetValueA", &Registry_SetValueLegacy},
    {"RegGetValueW", &Registry_GetValue},
    {"RegGetValueA", &Registry_GetValue},
    {"RegDeleteKeyW", &Registry_DeleteKey},
    {"RegDeleteKeyA", &Registry_DeleteKey},
    {"RegDeleteKeyExW", &Registry_DeleteKeyEx},
    {"RegDeleteKeyExA", &Registry_DeleteKeyEx},
    {"RegDeleteTreeW", &Registry_DeleteTree},
    {"RegDeleteTreeA", &Registry_DeleteTree},
    {"RegDeleteValueW", &Registry_DeleteValue},
    {"RegDeleteValueA", &Registry_DeleteValue},
    {"RegSetKeyValueW", &Registry_SetKeyValue},
    {"RegSetKeyValueA", &Registry_SetKeyValue},
    {"RegDeleteKeyValueW", &Registry_DeleteKeyValue},
    {"RegDeleteKeyValueA", &Registry_DeleteKeyValue},
    {"RegEnumKeyExW", &Registry_EnumKeyEx},
    {"RegEnumKeyExA", &Registry_EnumKeyEx},
    {"RegEnumKeyW", &Registry_EnumKeyLegacy},
    {"RegEnumKeyA", &Registry_EnumKeyLegacy},
    {"RegEnumValueW", &Registry_EnumValue},
    {"RegEnumValueA", &Registry_EnumValue},
    {"RegQueryInfoKeyW", &Registry_QueryInfoKey},
    {"RegQueryInfoKeyA", &Registry_QueryInfoKey},
    {"RegFlushKey", &Registry_FlushKey},
};

} // namespace

void Codes32RegisterExports() {
    static bool registered = false;
    if (registered) return;
    registered = true;
    study::win32rt::EnsureModule("advapi32.dll");
    for (const auto &entry : kRegistryExports) {
        study::win32rt::RegisterExport("advapi32.dll", entry.name,
                                       reinterpret_cast<void *>(entry.handler));
    }
    study::platform::LogPrint(study::platform::LogPriority::Info, "Codes32",
        "Codes32: %u advapi32 registry exports registered",
        static_cast<unsigned>(sizeof(kRegistryExports) / sizeof(kRegistryExports[0])));
}

void Codes32SetStorageFile(const char *utf8Path) {
    Codes32RegisterExports();
    study::win32rt::RegistrySetStoragePath(utf8Path ? utf8Path : "");
    study::platform::LogPrint(study::platform::LogPriority::Info, "Codes32",
        "Codes32: registry %s (%s)", utf8Path && *utf8Path ? utf8Path : "<memory only>",
        study::win32rt::RegistryLoadedFromDisk() ? "loaded from disk" : "seeded defaults");
}

unsigned Codes32AutoRegister(const char *gameDirUtf8, const char *localDirUtf8) {
    // 启动游戏时的自动注册：路径类键值 + 自动导入游戏目录里的 .reg 文件。
    // 必须在 Codes32SetStorageFile 之后调用，结果立即落盘（游戏结束再启动
    // 时读取到的就是更新后的注册表）。
    std::string report;
    const size_t imported = study::win32rt::RegistryAutoRegisterGame(
        gameDirUtf8 ? gameDirUtf8 : "", localDirUtf8 ? localDirUtf8 : "", &report);
    study::platform::LogPrint(study::platform::LogPriority::Info, "Codes32", "%s", report.c_str());
    return static_cast<unsigned>(imported);
}