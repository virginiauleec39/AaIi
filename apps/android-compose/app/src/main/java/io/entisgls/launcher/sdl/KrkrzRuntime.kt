package io.entisgls.launcher.sdl

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.Inflater

/**
 * AaIi 自研 Kirikiri Z（krkrz）引擎，第一阶段：识别 + XP3 封包解析。
 *
 * Kirikiri 游戏的标记是根目录的 *.xp3 封包（data.xp3 等）和
 * startup.tjs 入口脚本。这一阶段先把 XP3 索引完整解析出来（文件清单、
 * 压缩方式、入口脚本定位），TJS2 虚拟机与渲染在内核侧逐步自研
 * （native/kernel/krkrz/），不依赖任何现成 krkrz 二进制。
 */
object KrkrzRuntime {

    @JvmStatic
    fun markerNames(names: Collection<String>): Boolean = names.any {
        val lower = it.lowercase(Locale.ROOT)
        (!lower.contains('/') && lower.endsWith(".xp3")) ||
            lower == "startup.tjs" || lower == "data/startup.tjs"
    }

    @JvmStatic
    fun markerDir(dir: File): Boolean = dir.isDirectory && (
        File(dir, "startup.tjs").isFile ||
            (dir.listFiles()?.any { it.isFile && it.name.endsWith(".xp3", ignoreCase = true) } == true)
        )

    data class Xp3Entry(val name: String, val originalSize: Long, val archivedSize: Long)

    data class Xp3Archive(val file: File, val entries: List<Xp3Entry>) {
        val hasStartup: Boolean
            get() = entries.any { it.name.equals("startup.tjs", ignoreCase = true) }
    }

    private val XP3_SIGNATURE = byteArrayOf(
        'X'.code.toByte(), 'P'.code.toByte(), '3'.code.toByte(),
        '\r'.code.toByte(), '\n'.code.toByte(), ' '.code.toByte(),
        0x1A, 0x8B.toByte(), 'g'.code.toByte(), 0x01,
    )

    /**
     * 解析 XP3 索引。格式：10 字节签名 + int64 索引偏移；索引区首字节
     * 0=未压缩 / 1=zlib 压缩（后跟压缩/原始大小 int64）；索引由
     * File 块组成，内含 info（文件名 UTF-16LE、大小）与 segm 段。
     * 解析失败返回 null，不抛异常。
     */
    fun parseXp3(file: File): Xp3Archive? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 19) return null
            val header = ByteArray(19)
            raf.readFully(header)
            if (!header.copyOf(10).contentEquals(XP3_SIGNATURE)) return null
            val indexOffset = ByteBuffer.wrap(header, 11, 8)
                .order(ByteOrder.LITTLE_ENDIAN).long
            if (indexOffset < 19 || indexOffset >= raf.length()) return null
            raf.seek(indexOffset)
            val flag = raf.read()
            val indexBytes: ByteArray = when (flag) {
                0 -> {
                    val size = (raf.length() - indexOffset - 1).toInt()
                    ByteArray(size).also { raf.readFully(it) }
                }
                1 -> {
                    val sizes = ByteArray(16)
                    raf.readFully(sizes)
                    val buf = ByteBuffer.wrap(sizes).order(ByteOrder.LITTLE_ENDIAN)
                    val compressedSize = buf.long
                    val originalSize = buf.long
                    if (compressedSize <= 0 || originalSize <= 0 || originalSize > 256L * 1024 * 1024) {
                        return null
                    }
                    val compressed = ByteArray(compressedSize.toInt())
                    raf.readFully(compressed)
                    val out = ByteArray(originalSize.toInt())
                    val inflater = Inflater()
                    inflater.setInput(compressed)
                    val produced = inflater.inflate(out)
                    inflater.end()
                    if (produced != out.size) return null
                    out
                }
                else -> return null
            }
            Xp3Archive(file, parseIndex(indexBytes))
        }
    }.getOrNull()

    private fun parseIndex(bytes: ByteArray): List<Xp3Entry> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val entries = ArrayList<Xp3Entry>()
        while (buf.remaining() >= 12) {
            val tag = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val chunkSize = buf.long
            if (chunkSize < 0 || chunkSize > buf.remaining()) break
            val chunkEnd = buf.position() + chunkSize.toInt()
            if (tag == "File") {
                parseFileChunk(buf, chunkEnd)?.let { entries += it }
            }
            buf.position(chunkEnd)
        }
        return entries
    }

    private fun parseFileChunk(buf: ByteBuffer, chunkEnd: Int): Xp3Entry? {
        var name: String? = null
        var originalSize = 0L
        var archivedSize = 0L
        while (buf.position() + 12 <= chunkEnd) {
            val tag = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val size = buf.long
            if (size < 0 || buf.position() + size > chunkEnd) break
            val end = buf.position() + size.toInt()
            if (tag == "info" && size >= 22) {
                buf.int // flags
                originalSize = buf.long
                archivedSize = buf.long
                val nameLength = buf.short.toInt() and 0xFFFF
                if (nameLength in 1..4096 && buf.position() + nameLength * 2 <= end) {
                    val nameBytes = ByteArray(nameLength * 2).also { buf.get(it) }
                    name = String(nameBytes, Charsets.UTF_16LE)
                }
            }
            buf.position(end)
        }
        return name?.let { Xp3Entry(it, originalSize, archivedSize) }
    }

    /** 目录里所有可解析的 XP3 封包（按文件名排序，data.xp3 优先）。 */
    fun archivesIn(dir: File): List<Xp3Archive> =
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xp3", ignoreCase = true) }
            ?.sortedWith(compareBy({ !it.name.equals("data.xp3", ignoreCase = true) }, { it.name }))
            ?.mapNotNull { parseXp3(it) }
            .orEmpty()
}
