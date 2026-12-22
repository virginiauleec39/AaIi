#include "win32_dll_runtime.h"

#include <cctype>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

namespace study::win32rt {
namespace {

struct ExportEntry {
    std::string name;
    void *fn = nullptr;
};

struct VirtualModule {
    std::string name; // canonical lowercase "kernel32.dll"
    void *handle = nullptr;
    std::vector<ExportEntry> exports;
};

struct State {
    std::mutex mutex;
    void *(*unimplementedResolver)(const char *, const char *) = nullptr;
    std::vector<VirtualModule> modules;
    std::vector<std::string> missing;
    bool seeded = false;
};

State &state() {
    static State instance;
    return instance;
}

std::string Normalize(const char *raw) {
    if (!raw) return {};
    std::string value(raw);
    // Strip any directory prefix the config may carry.
    const auto slash = value.find_last_of("\\/");
    if (slash != std::string::npos) value = value.substr(slash + 1);
    std::string out;
    for (unsigned char c : value) out += static_cast<char>(std::tolower(c));
    if (out.size() > 4 && out.compare(out.size() - 4, 4, ".dll") == 0)
        out.resize(out.size() - 4);
    if (out.empty() || out.find('.') != std::string::npos) return {};
    return out + ".dll";
}

const char *const kSystemDlls[] = {
    "kernel32.dll", "user32.dll", "gdi32.dll", "advapi32.dll", "shell32.dll",
};

VirtualModule *FindModuleLocked(State &s, const std::string &canonical) {
    for (auto &module : s.modules)
        if (module.name == canonical) return &module;
    return nullptr;
}

void SeedLocked(State &s) {
    if (s.seeded) return;
    s.seeded = true;
    for (const char *name : kSystemDlls) {
        VirtualModule module;
        module.name = name;
        // Distinct, never-dereferenced handle values (real addresses are
        // aligned well above this range on every supported ABI).
        module.handle = reinterpret_cast<void *>(0x57170000u + s.modules.size() * 0x1000u);
        s.modules.push_back(std::move(module));
    }
}

} // namespace

bool EnsureModule(const char *dllName) {
    const auto canonical = Normalize(dllName);
    if (canonical.empty()) return false;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    SeedLocked(s);
    return FindModuleLocked(s, canonical) != nullptr;
}

bool RegisterExport(const char *dllName, const char *exportName, void *fn) {
    const auto canonical = Normalize(dllName);
    if (canonical.empty() || !exportName || !fn) return false;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    SeedLocked(s);
    VirtualModule *module = FindModuleLocked(s, canonical);
    if (!module) return false;
    for (auto &entry : module->exports) {
        if (entry.name == exportName) {
            entry.fn = fn;
            return true;
        }
    }
    module->exports.push_back({exportName, fn});
    return true;
}

void *LoadLibrary(const char *name) {
    const auto canonical = Normalize(name);
    if (canonical.empty()) return nullptr;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    SeedLocked(s);
    VirtualModule *module = FindModuleLocked(s, canonical);
    return module ? module->handle : nullptr;
}

void *LoadLibraryWide(const wchar_t *name) {
    if (!name) return nullptr;
    std::string narrow;
    for (const wchar_t *p = name; *p && narrow.size() < 260; ++p)
        narrow += (*p < 128) ? static_cast<char>(*p) : '?';
    return LoadLibrary(narrow.c_str());
}

void *GetProcAddress(void *module, const char *name) {
    if (!module || !name) return nullptr;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    for (auto &vm : s.modules) {
        if (vm.handle != module) continue;
        for (auto &entry : vm.exports)
            if (entry.name == name) return entry.fn;
        // 解析器兜底只服务"脚本按名字调用的 Win64x API"。ECS_* 插件符号
        // （ECS_PLUGIN_ENTRYPOINT 等）由引擎以原生函数指针方式调用，签名不是
        // 脚本 ABI，直接当作不存在，既不兜底也不记入 missing。
        if (std::strncmp(name, "ECS_", 4) == 0) return nullptr;
        // 兜底：向移植层要一个占位实现，登记后照常返回，避免脚本因为缺少
        // 某个 Win64x 导出而在启动时就中止。
        if (s.unimplementedResolver != nullptr) {
            if (void *stub = s.unimplementedResolver(vm.name.c_str(), name)) {
                vm.exports.push_back({name, stub});
                std::string label = vm.name + "!" + name;
                bool seen = false;
                for (const auto &item : s.missing)
                    if (item == label) { seen = true; break; }
                if (!seen) s.missing.push_back(std::move(label));
                return stub;
            }
        }
        // Remember unresolved lookups once, in order, for the launcher dialog.
        std::string label = vm.name + "!" + name;
        bool seen = false;
        for (const auto &item : s.missing)
            if (item == label) { seen = true; break; }
        if (!seen) s.missing.push_back(std::move(label));
        return nullptr;
    }
    return nullptr;
}

bool FreeLibrary(void *module) { return IsVirtualModule(module); }

bool IsVirtualModule(const void *module) {
    if (!module) return false;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    for (const auto &vm : s.modules)
        if (vm.handle == module) return true;
    return false;
}

void SetUnimplementedExportResolver(void *(*resolver)(const char *, const char *)) {
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    s.unimplementedResolver = resolver;
}

void *FindHandler(const void *fn) {
    if (!fn) return nullptr;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    for (const auto &vm : s.modules)
        for (const auto &entry : vm.exports)
            if (entry.fn == fn) return entry.fn;
    return nullptr;
}

void ClearDiagnostics() {
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    s.missing.clear();
}

bool HasMissingExports() { return MissingReport()[0] != '\0'; }

const char *MissingReport() {
    static thread_local std::string report;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    report.clear();
    for (const auto &item : s.missing) {
        if (!report.empty()) report += ", ";
        report += item;
    }
    return report.c_str();
}

int ExportCount(const char *dllName) {
    const auto canonical = Normalize(dllName);
    if (canonical.empty()) return 0;
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    SeedLocked(s);
    VirtualModule *module = FindModuleLocked(s, canonical);
    return module ? static_cast<int>(module->exports.size()) : 0;
}

std::string DescribeExport(const void *fn) {
    if (!fn) return {};
    auto &s = state();
    std::lock_guard<std::mutex> lock(s.mutex);
    for (const auto &vm : s.modules)
        for (const auto &entry : vm.exports)
            if (entry.fn == fn) return vm.name + "!" + entry.name;
    return {};
}

} // namespace study::win32rt