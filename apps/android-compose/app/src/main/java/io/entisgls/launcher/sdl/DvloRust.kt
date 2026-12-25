package io.entisgls.launcher.sdl

/** DvloRust：自研 Rust 汉化识别 + Windows 环境模拟，原生本地运行。 */
object DvloRust {
    private val loaded = runCatching { System.loadLibrary("dvlorust") }.isSuccess

    private external fun nativeScan(names: String): String

    /** 扫描游戏目录文件名，返回汉化文件列表。 */
    fun scan(names: Collection<String>): List<String> {
        if (!loaded) return emptyList()
        return runCatching { nativeScan(names.joinToString("\n")) }
            .getOrDefault("")
            .split(',')
            .filter { it.isNotBlank() }
    }
}
