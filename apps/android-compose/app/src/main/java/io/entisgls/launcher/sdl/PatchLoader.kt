package io.entisgls.launcher.sdl

import java.util.Locale

/**
 * 汉化加载（1.0.3 从零重写）。
 *
 * 以前加载决策散在各处：启动器选 EXE、各引擎各自猜编码、配套补丁文件
 * 没人管，结果是汉化小加载器（euphoria_sc.exe）报文件加载失败、上赶着
 * 启动原版、文本编码变回 auto。现在统一成一条流水线：
 *
 *   目录文件列表 + 手动选择
 *     -> [resolve] 一次算出完整 [Plan]
 *     -> 各运行时只执行 Plan，不再各自猜
 *
 * Plan 包含：启动 EXE、原版 EXE、配套补丁文件（.pack/.dll/.noa/.ain）、
 * 文本编码提示、是不是汉化加载。手动选择优先；手动文件不存在时回退到
 * 自动识别的汉化 EXE（不是原版）；都没有才用原版/自动。
 */
object PatchLoader {

    data class Plan(
        /** 最终启动的 EXE（顶层真实文件名），空串表示交给运行时自动识别。 */
        val exe: String,
        /** 汉化 EXE 对应的原版 EXE，没有为空串。 */
        val originalExe: String,
        /** 配套补丁文件（同名 .pack/.dll/.noa/.ain），真实文件名。 */
        val companions: List<String>,
        /** 文本编码提示：gbk / big5，不是汉化加载为 null。 */
        val textEncoding: String?,
        /** 这次是不是汉化加载（启动 EXE 带汉化标记）。 */
        val isPatch: Boolean,
        /** 手动选择是否生效（false 表示手动文件不存在已回退自动）。 */
        val manualApplied: Boolean,
        /** 汉化数据文件/补丁目录（game_chs.ain、init2/ 等），真实文件名。 */
        val patchFiles: List<String> = emptyList(),
    ) {
        /** 配套补丁里的资源包（.pack/.noa），注入为最高优先级 archive。 */
        val patchArchives: List<String>
            get() = companions.filter {
                val lower = it.lowercase(Locale.ROOT)
                lower.endsWith(".pack") || lower.endsWith(".noa")
            }
    }

    /**
     * [names] 游戏目录顶层+一层子目录的文件名；[manualExe] 用户手动选的
     * 启动 EXE（空串=自动）。大小写不敏感匹配真实文件名。
     */
    fun resolve(names: Collection<String>, manualExe: String): Plan {
        val topLevel = names.filter { !it.contains('/') }
        val manual = topLevel.firstOrNull {
            manualExe.isNotBlank() && it.equals(manualExe, ignoreCase = true)
        }
        val autoPatch = ChinesePatchExe.detect(names)
        val exe = manual ?: autoPatch.orEmpty()
        val exeIsPatch = exe.isNotEmpty() && ChinesePatchExe.isChinesePatchExe(exe)
        // 汉化数据文件单独识别：只给补丁包/补丁目录不给汉化 EXE 的汉化，
        // 以前完全不触发；现在也算汉化加载，编码按补丁文件判定。
        val patchFiles = ChinesePatchExe.patchFiles(names)
        val isPatch = exeIsPatch || patchFiles.isNotEmpty()
        return Plan(
            exe = exe,
            originalExe = if (exeIsPatch) {
                ChinesePatchExe.originalExe(names, exe).orEmpty()
            } else {
                ""
            },
            companions = if (exeIsPatch) ChinesePatchExe.companions(names, exe) else emptyList(),
            textEncoding = when {
                exeIsPatch -> ChinesePatchExe.textEncoding(exe)
                patchFiles.isNotEmpty() -> ChinesePatchExe.patchFileEncoding(patchFiles.first())
                else -> null
            },
            isPatch = isPatch,
            manualApplied = manual != null,
            patchFiles = patchFiles,
        )
    }
}
