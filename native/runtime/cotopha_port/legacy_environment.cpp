#include <gls.h>
#include "runtime/cotopha_port/legacy_environment.h"
#include "platform/log.h"
#include "win32_dll_runtime.h"
#include <string>

namespace {
std::string NarrowAscii(const wchar_t *text) {
    std::string out;
    if (text == nullptr) return out;
    for (const wchar_t *p = text; *p && out.size() < 96; ++p)
        out += (*p >= 32 && *p < 127) ? static_cast<char>(*p) : '?';
    return out;
}
}

SSystem::SError ECSEnvironment::InitEnvironment() {
    Win64xRegisterExports();
    const auto result = ECSSakura2::EnvironmentVM::InitEnvironment();
    RegisterEnvironmentString(L"CURRENT", L"storage://game");
    return result;
}

EWideString ECSEnvironment::FilterFilePath(const wchar_t *path) {
    SSystem::SString value(path);
    FilterEnvironmentString(value);
    return EWideString(static_cast<const wchar_t *>(value));
}

ESLFileObject *ECSEnvironment::OpenFileObject(const char *name, long flags) {
    if (!name) return nullptr;
    const EWideString wideName(name);
    const EWideString filtered = FilterFilePath(wideName);
    SSystem::SEnvironment::AcceptAllFileForWriting(m_fAcceptOtherSaveDir);
    auto *file = ECSSakura2::EnvironmentVM::NewOpenFile(filtered, flags);
    return file ? new LegacyFileAdapter(file, flags) : nullptr;
}

ESLError ECSEnvironment::AddFileArchive(const wchar_t *path, const char *password,
                                      const wchar_t *id) {
    if (!path) return eslErrInvalidParam;
    const EWideString filtered = FilterFilePath(path);
    const EWideString widePassword(password ? password : "");
    auto *opener = CreateArchiveOpener(filtered, widePassword);
    if (!opener) return eslErrGeneral;
    // SEnvironment retains ownership and appends, matching the original GLS3
    // file search precedence. Dynamic patches stay in script-defined order.
    AddFileOpener(opener, id ? id : L"");
    study::platform::LogPrint(study::platform::LogPriority::Info, "StudySteady", "Legacy archive mounted: %s",
        SSystem::SString(static_cast<const wchar_t *>(filtered)).ToCharArray().GetConstArray());
    return eslErrSuccess;
}

ESLError ECSEnvironment::EnableFilePath(const wchar_t *id, bool enable) {
    if (!id || FindFileOpenerAs(id) < 0) return eslErrGeneral;
    EnableFileOpener(id, enable);
    return eslErrSuccess;
}

void ECSEnvironment::ParseExtendedEnvironment(const SSystem::SXMLDocument &xmlTag) {
    if (xmlTag.GetTag() == L"module") {
        SSystem::SString *file = xmlTag.GetAttributeAs(L"file");
        if (file != NULL) {
            const EWideString wideName(static_cast<const wchar_t *>(*file));
            const ESLError error = AddModule(wideName);
            study::platform::LogPrint(study::platform::LogPriority::Info, "StudySteady",
                "Legacy <module> %s -> %s", NarrowAscii(static_cast<const wchar_t *>(wideName)).c_str(),
                error == eslErrSuccess ? "loaded" : "failed");
        }
        return;
    }
    ECSSakura2::EnvironmentVM::ParseExtendedEnvironment(xmlTag);
}

ESLError ECSEnvironment::AddModule(const wchar_t *name, ECSContext *) {
    if (name == NULL || *name == 0) return eslErrInvalidParam;
    const EWideString filtered = FilterFilePath(name);
    const std::string narrowName = NarrowAscii(name);
    const char *asciiName = narrowName.c_str();
    EString strModulePath(static_cast<const wchar_t *>(filtered));
    for (unsigned int i = 0; i < m_lstModule.GetSize(); i++) {
        EPlugin *existing = m_lstModule.GetAt(i);
        if (existing && !existing->m_strModuleName.CompareNoCase(strModulePath)) return eslErrSuccess;
    }
    // Name resolution order: the virtual Win32 DLL runtime first (system
    // modules such as kernel32.dll are never real files on Android), then
    // nothing else.
    study::win32rt::EnsureModule(asciiName);
    HMODULE hModule = ::LoadLibraryW(static_cast<const wchar_t *>(filtered));
    if (hModule == NULL) hModule = ::LoadLibraryW(name);
    if (hModule == NULL) {
        study::platform::LogPrint(study::platform::LogPriority::Error, "StudySteady",
            "Legacy module not found: %s", asciiName);
        return eslErrGeneral;
    }
    EPlugin *plugin = new EPlugin();
    plugin->m_fStartup = false;
    plugin->m_strModuleName = strModulePath;
    plugin->m_hModule = hModule;
    plugin->m_ppiet = NULL;
    m_lstModule.Add(plugin);
    // 虚拟 Win32 模块（kernel32.dll 等）只是一张导出表，不存在真正的 ECS
    // 插件入口点；跳过 GetProcAddress，既快也避免误拿 Win32 缺省占位函数当
    // entryPoint() 调用（那是脚本 ABI，直接调会 SIGSEGV，EGLS 1.2.1 的闪退）。
    if (!study::win32rt::IsVirtualModule(hModule)) {
        PECS_PLUGIN_ENTRYPOINT entryPoint = (PECS_PLUGIN_ENTRYPOINT)::GetProcAddress(hModule, "ECS_PLUGIN_ENTRYPOINT");
        if (entryPoint != NULL) {
            plugin->m_ppiet = entryPoint();
        }
    }
    study::platform::LogPrint(study::platform::LogPriority::Info, "StudySteady",
        "Win32 runtime module ready: %s (exports=%d)", asciiName, study::win32rt::ExportCount(asciiName));
    return eslErrSuccess;
}

FARPROC ECSEnvironment::FindPluginedFunction(const char *name) {
    if (name == NULL) return NULL;
    for (unsigned int i = 0; i < m_lstModule.GetSize(); i++) {
        EPlugin *plugin = m_lstModule.GetAt(i);
        if (plugin == NULL || plugin->m_hModule == NULL) continue;
        FARPROC function = ::GetProcAddress(plugin->m_hModule, name);
        if (function != NULL) return function;
    }
    return NULL;
}

void ECSExecutionImage::AttachCSEnvironment(ECSEnvironment *environment) {
    m_pEnv = environment;
    ECSSakura2::StandardVM::AttachEnvironment(environment);
}
