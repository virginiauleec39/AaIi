#pragma once

// AaIi 内核（kernel）：与具体引擎无关的启动决策层。
//
// 第一块：汉化补丁识别。汉化包常见形态不是一个能独立启动的 EXE，
// 而是「小加载器 EXE + 同名 .pack/.dll」（如 euphoria_sc.exe 7KB +
// euphoria_sc.pack 30MB + euphoria_sc.dll），或「完整汉化 EXE」
// （如 SaDisticBlooD_chs.0110.exe）。内核负责把这几种形态识别出来，
// 让各引擎运行时按补丁方式加载，而不是上赶着启动原版 EXE。
//
// 与启动器侧 ChinesePatchExe.kt 保持同一套标记规则：chs/cht/sc 等
// 标记后面可以带版本号或后缀（_chs.0110、_chs_v2、_chs_fix），
// 多个候选按版本号从高到低选，没写版本号按 0 算。

#include <string>
#include <vector>

namespace aaii::kernel {

/** 文件名是不是汉化启动 EXE（顶层、.exe、带汉化标记）。 */
bool IsChinesePatchExe(const std::string &filename);

/**
 * 汉化 EXE 的配套补丁文件：与汉化 EXE 同主名（大小写不敏感）的
 * .pack / .dll / .noa / .ain。names 是游戏目录顶层文件名列表，
 * 返回命中的真实文件名（保持原大小写）。
 */
std::vector<std::string> PatchCompanions(const std::vector<std::string> &names,
                                         const std::string &patchExe);

/**
 * 汉化 EXE 对应的原版 EXE：去掉汉化标记段后与目录里其它 EXE 对照
 * （euphoria_sc.exe -> euphoria.exe）。找不到返回空串。
 */
std::string OriginalExe(const std::vector<std::string> &names,
                        const std::string &patchExe);

} // namespace aaii::kernel
