package io.entisgls.launcher.sdl

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.entisgls.launcher.sdl.glass.Backdrop
import java.io.File

// Manual registry editor (EGLS 1.2).
//
// The Codes32 registry is a UTF-8 text file at files/registry/<game id>.reg:
//
//   [HKEY_CURRENT_USER\Software\EGLS]
//   "GameDir"=1:"/…/yosuga"
//   "Flags"=4:0x00000001
//
// Every value is written as <type number>:<data>:
//   1 = REG_SZ            quoted string (\" \\ \n \r \t \xNN escapes)
//   2 = REG_EXPAND_SZ     same, with %VAR% expanded
//   4 = REG_DWORD         0x hex
//   7 = REG_MULTI_SZ      hex bytes
//  11 = REG_QWORD         0x hex
//   3/other = REG_BINARY  hex bytes
//
// The editor lets the user browse and search keys, add and remove values,
// change values, paste a Windows .reg import and reset to defaults without
// touching the file. Saving writes back to the same file, which the native
// Codes32 runtime loads on the next game launch. Saving while a game is
// running prompts for a restart.

internal const val REG_SZ = 1
internal const val REG_EXPAND_SZ = 2
internal const val REG_BINARY = 3
internal const val REG_DWORD = 4
internal const val REG_MULTI_SZ = 7
internal const val REG_QWORD = 11

/** Types offered in the editor. Other types keep their original type and can only be edited as hex bytes. */
private val EDITABLE_TYPES = listOf(REG_SZ, REG_EXPAND_SZ, REG_DWORD, REG_QWORD, REG_BINARY)

/** One registry value: name (empty = default value), type as the REG_* number, payload as the raw data from the file. */
internal data class RegValue(var name: String, var type: Int, var payload: String)

/** One registry key: path is the canonical full path starting with HKEY_, values keep file order. */
internal data class RegKeyModel(val path: String, val values: MutableList<RegValue> = mutableListOf())

internal class RegistryDocument {
    val keys = mutableListOf<RegKeyModel>()

    fun key(path: String): RegKeyModel? = keys.firstOrNull { it.path.equals(path, ignoreCase = true) }

    /** Add a key with all missing parents and return it. An existing key is returned as is. */
    fun ensureKey(path: String): RegKeyModel {
        val canonical = RegFormat.canonicalPath(path) ?: path.trim().trimEnd('\\')
        key(canonical)?.let { return it }
        // Add parents first so the key list keeps its hierarchy.
        val separator = canonical.lastIndexOf('\\')
        if (separator > 0) {
            val parent = canonical.substring(0, separator)
            if (parent.substringBefore('\\').startsWith("HKEY_", ignoreCase = true)) ensureKey(parent)
        }
        val created = RegKeyModel(canonical)
        keys.add(created)
        return created
    }

    /** Delete a key and all its subkeys, matching Win32 RegDeleteKey. */
    fun deleteKeyTree(path: String) {
        val prefix = path.lowercase() + "\\"
        keys.removeAll { it.path.equals(path, ignoreCase = true) || it.path.lowercase().startsWith(prefix) }
    }

    /** Write the model back in Codes32 text format, same as native SaveFileLocked. */
    fun serialize(): String {
        val out = StringBuilder()
        out.append("; Codes32 - EGLS self-developed Windows registry store\r\n")
        out.append("; format=1 (UTF-8 text; values are <reg_type>:<payload>)\r\n")
        for (key in keys) {
            out.append("\r\n[").append(key.path).append("]\r\n")
            for (value in key.values) {
                out.append('"').append(RegFormat.escape(value.name)).append("\"=")
                    .append(value.type.toString()).append(':').append(value.payload).append("\r\n")
            }
        }
        return out.toString()
    }

    companion object {
        fun parse(text: String): RegistryDocument {
            val document = RegistryDocument()
            var current: RegKeyModel? = null
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith(";")) continue
                if (line.startsWith("[") && line.endsWith("]")) {
                    val path = line.substring(1, line.length - 1).trim()
                    current = if (RegFormat.isValidPath(path)) {
                        val existing = document.key(path)
                        existing ?: RegKeyModel(RegFormat.canonicalPath(path) ?: path).also { document.keys.add(it) }
                    } else null
                    continue
                }
                val key = current ?: continue
                if (!line.startsWith("\"")) continue
                val closing = RegFormat.closingQuote(line, 1) ?: continue
                if (closing + 1 >= line.length || line[closing + 1] != '=') continue
                val name = RegFormat.unescape(line.substring(1, closing))
                val payload = line.substring(closing + 2).trim()
                val colon = payload.indexOf(':')
                if (colon <= 0) continue
                val type = payload.substring(0, colon).toIntOrNull() ?: continue
                val data = payload.substring(colon + 1)
                if (!RegFormat.isValidPayload(type, data)) continue
                val existing = key.values.indexOfFirst { it.name == name }
                if (existing >= 0) key.values[existing] = RegValue(name, type, data)
                else key.values.add(RegValue(name, type, data))
            }
            return document
        }
    }
}

/** Escape, validation and display helpers for the Codes32 text format. */
internal object RegFormat {
    private val ROOTS = mapOf(
        "HKCR" to "HKEY_CLASSES_ROOT",
        "HKCU" to "HKEY_CURRENT_USER",
        "HKLM" to "HKEY_LOCAL_MACHINE",
        "HKU" to "HKEY_USERS",
        "HKCC" to "HKEY_CURRENT_CONFIG",
        "HKEY_CLASSES_ROOT" to "HKEY_CLASSES_ROOT",
        "HKEY_CURRENT_USER" to "HKEY_CURRENT_USER",
        "HKEY_LOCAL_MACHINE" to "HKEY_LOCAL_MACHINE",
        "HKEY_USERS" to "HKEY_USERS",
        "HKEY_CURRENT_CONFIG" to "HKEY_CURRENT_CONFIG",
    )

    /** "HKCU\\Software\\EGLS" to "HKEY_CURRENT_USER\\Software\\EGLS"; null when the root is unknown. */
    fun canonicalPath(input: String): String? {
        val trimmed = input.trim().trim('\\')
        if (trimmed.isEmpty()) return null
        val head = trimmed.substringBefore('\\')
        val root = ROOTS[head.uppercase()] ?: return null
        val tail = trimmed.substringAfter('\\', "")
        return if (tail.isEmpty()) root else root + "\\" + tail
    }

    fun isValidPath(input: String): Boolean = canonicalPath(input) != null

    fun escape(text: String): String {
        val out = StringBuilder()
        for (ch in text) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch.code < 0x20) out.append("\\x%02x".format(ch.code)) else out.append(ch)
            }
        }
        return out.toString()
    }

    fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch != '\\' || i + 1 >= text.length) { out.append(ch); i++; continue }
            i++
            when (val next = text[i]) {
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                '\\' -> out.append('\\')
                '"' -> out.append('"')
                'x' -> {
                    if (i + 2 < text.length && text[i + 1].isHex() && text[i + 2].isHex()) {
                        out.append(text.substring(i + 1, i + 3).toInt(16).toChar())
                        i += 2
                    } else out.append('x')
                }
                else -> out.append(next)
            }
            i++
        }
        return out.toString()
    }

    /** Find the closing quote from [start] (after the opening quote), skipping escapes. Returns null when there is none. */
    fun closingQuote(line: String, start: Int): Int? {
        var i = start
        while (i < line.length) {
            when (line[i]) {
                '\\' -> i += 2
                '"' -> return i
                else -> i++
            }
        }
        return null
    }

    private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    fun isHexString(text: String): Boolean = text.isNotEmpty() && text.all { it.isHex() }

    /** Check that payload fits the type, using the same rules as native LoadFileLocked. */
    fun isValidPayload(type: Int, payload: String): Boolean = when (type) {
        REG_SZ, REG_EXPAND_SZ -> payload.length >= 2 && payload.first() == '"' && payload.last() == '"' &&
            closingQuote(payload, 1) == payload.length - 1
        REG_DWORD -> payload.startsWith("0x", ignoreCase = true) &&
            runCatching { payload.substring(2).toULong(16) <= 0xFFFFFFFFuL }.getOrDefault(false)
        REG_QWORD -> payload.startsWith("0x", ignoreCase = true) &&
            runCatching { payload.substring(2).toULong(16) }.isSuccess
        else -> payload.length % 2 == 0 && (payload.isEmpty() || isHexString(payload))
    }

    fun typeName(type: Int): String = when (type) {
        REG_SZ -> "REG_SZ"
        REG_EXPAND_SZ -> "REG_EXPAND_SZ"
        REG_BINARY -> "REG_BINARY"
        REG_DWORD -> "REG_DWORD"
        REG_MULTI_SZ -> "REG_MULTI_SZ"
        REG_QWORD -> "REG_QWORD"
        else -> "REG_TYPE_$type"
    }

    /** Data of a string value (unquoted and unescaped), or null when the payload is not a string. */
    fun stringValue(payload: String): String? {
        if (payload.length < 2 || payload.first() != '"' || payload.last() != '"') return null
        return unescape(payload.substring(1, payload.length - 1))
    }

    fun quoted(text: String): String = "\"" + escape(text) + "\""

    /**
     * Encode editor input into a payload for the given type.
     * Returns Pair(payload, null) or Pair(null, error message).
     */
    fun encode(type: Int, input: String): Pair<String?, String?> = when (type) {
        REG_SZ, REG_EXPAND_SZ -> quoted(input) to null
        REG_DWORD -> {
            val value = parseUnsigned(input, 32)
            if (value == null) null to "DWORD 需要 0 ~ 4294967295（可写 0x 十六进制）"
            else "0x" + value.toString(16).padStart(8, '0') to null
        }
        REG_QWORD -> {
            val value = parseUnsigned(input, 64)
            if (value == null) null to "QWORD 需要 0 ~ 18446744073709551615（可写 0x 十六进制）"
            else "0x" + value.toString(16) to null
        }
        else -> {
            val hex = input.filterNot { it.isWhitespace() || it == ',' || it == '-' }.lowercase()
            when {
                hex.isNotEmpty() && !hex.all { it.isHex() } -> null to "二进制只能输入十六进制字符 0-9 a-f"
                hex.length % 2 != 0 -> null to "二进制十六进制位数必须是偶数（每字节两位）"
                else -> hex to null
            }
        }
    }

    private fun parseUnsigned(input: String, bits: Int): ULong? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val value = if (text.startsWith("0x", ignoreCase = true)) text.substring(2).toULongOrNull(16) else text.toULongOrNull(10)
        if (value == null) return null
        return if (bits == 32 && value > 0xFFFFFFFFuL) null else value
    }

    /** Text shown in the edit field: the plain string for string types, otherwise the payload as stored, keeping the 0x form to check by eye. */
    fun editorText(type: Int, payload: String): String = when (type) {
        REG_SZ, REG_EXPAND_SZ -> stringValue(payload) ?: ""
        else -> payload
    }

    fun display(type: Int, payload: String, limit: Int = 90): String {
        val raw = when (type) {
            REG_SZ, REG_EXPAND_SZ -> stringValue(payload)?.replace("\n", "\\n") ?: payload
            REG_DWORD -> {
                val n = runCatching { payload.substring(2).toULong(16) }.getOrNull()
                if (n == null) payload else "$n (0x${n.toString(16).padStart(8, '0')})"
            }
            REG_QWORD -> runCatching { payload.substring(2).toULong(16).toString() }.getOrNull() ?: payload
            else -> if (payload.isEmpty()) "(空)" else payload
        }
        return if (raw.length > limit) raw.take(limit) + "…" else raw
    }
}

/**
 * Merge Windows .reg text ("Windows Registry Editor Version 5.00" or
 * "REGEDIT4") into the current document. Supported entries:
 *   [key] create key / [-key] delete key tree / "name"=- delete value / @=... default value
 *   "name"="string" (REG_SZ), dword:, hex:, hex(2):, hex(7):, hex(4):, hex(b):
 * Unsupported lines are skipped and the count is reported in the return value.
 */
internal object RegFileImporter {
    fun merge(document: RegistryDocument, text: String): Pair<Int, String?> {
        // Strip the BOM, normalize newlines and join lines ending in \ with the next line.
        val cleaned = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val lines = mutableListOf<String>()
        val pending = StringBuilder()
        for (raw in cleaned.split('\n')) {
            val line = raw.trim()
            if (pending.isNotEmpty()) {
                if (line.endsWith("\\")) {
                    pending.append(line.dropLast(1))
                    continue
                }
                pending.append(line)
                lines.add(pending.toString())
                pending.clear()
                continue
            }
            if (line.endsWith("\\") && !line.startsWith(";")) {
                pending.append(line.dropLast(1))
                continue
            }
            lines.add(line)
        }
        if (pending.isNotEmpty()) lines.add(pending.toString())

        var applied = 0
        var skipped = 0
        var currentPath: String? = null
        for (line in lines) {
            if (line.isEmpty() || line.startsWith(";")) continue
            if (line.equals("REGEDIT4", true) || line.startsWith("Windows Registry Editor", true)) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                val body = line.substring(1, line.length - 1).trim()
                if (body.startsWith("-")) {
                    val path = RegFormat.canonicalPath(body.substring(1)) ?: run { currentPath = null; skipped++; continue }
                    document.deleteKeyTree(path)
                    currentPath = null
                    applied++
                } else {
                    val path = RegFormat.canonicalPath(body)
                    currentPath = path?.let { document.ensureKey(it).path }
                    if (path == null) skipped++
                }
                continue
            }
            val key = currentPath?.let { document.key(it) } ?: continue
            val parsed = parseAssignment(line) ?: run { skipped++; null }
            if (parsed == null) continue
            val (name, payload, type) = parsed
            if (payload == null) { // "name"=- removes the value.
                if (key.values.removeAll { it.name == name }) applied++
                continue
            }
            val existing = key.values.indexOfFirst { it.name == name }
            if (existing >= 0) key.values[existing] = RegValue(name, type, payload)
            else key.values.add(RegValue(name, type, payload))
            applied++
        }
        return applied to if (skipped > 0) "跳过 $skipped 条无法识别的行" else null
    }

    /** Parse one assignment line. Returns Triple(name, payload or null for delete, type); null when the line cannot be parsed. */
    private fun parseAssignment(line: String): Triple<String, String?, Int>? {
        val name: String
        val rest: String
        if (line.startsWith("@=")) {
            name = ""
            rest = line.substring(2)
        } else if (line.startsWith("\"")) {
            val closing = RegFormat.closingQuote(line, 1) ?: return null
            if (closing + 1 >= line.length || line[closing + 1] != '=') return null
            name = RegFormat.unescape(line.substring(1, closing))
            rest = line.substring(closing + 2)
        } else return null

        if (rest == "-") return Triple(name, null, 0)
        if (rest.startsWith("\"")) {
            val close = RegFormat.closingQuote(rest, 1) ?: return null
            return Triple(name, RegFormat.quoted(RegFormat.unescape(rest.substring(1, close))), REG_SZ)
        }
        val colon = rest.indexOf(':')
        if (colon <= 0) return null
        val kind = rest.substring(0, colon).lowercase()
        val body = rest.substring(colon + 1)
        return when (kind) {
            "dword" -> {
                val value = body.trim().toULongOrNull(16) ?: return null
                Triple(name, "0x" + value.toString(16).padStart(8, '0'), REG_DWORD)
            }
            "hex" -> {
                val hex = body.replace(" ", "").replace(",", "").lowercase()
                if (hex.length % 2 != 0 || !RegFormat.isHexString(hex)) return null
                Triple(name, hex, REG_BINARY)
            }
            "hex(2)" -> Triple(name, RegFormat.quoted(decodeUtf16Hex(body, false)), REG_EXPAND_SZ)
            "hex(7)" -> {
                // Codes32 stores REG_MULTI_SZ as raw UTF-16LE hex bytes; native only accepts hex.
                val bytes = hexBytes(body) ?: return null
                Triple(name, bytes.joinToString("") { "%02x".format(it) }, REG_MULTI_SZ)
            }
            "hex(4)" -> {
                val bytes = hexBytes(body) ?: return null
                if (bytes.size < 4) return null
                val value = (bytes[0].toULong()) or (bytes[1].toULong() shl 8) or (bytes[2].toULong() shl 16) or (bytes[3].toULong() shl 24)
                Triple(name, "0x" + value.toString(16).padStart(8, '0'), REG_DWORD)
            }
            "hex(b)" -> {
                val bytes = hexBytes(body) ?: return null
                if (bytes.size < 8) return null
                var value = 0uL
                for (i in 0 until 8) value = value or (bytes[i].toULong() shl (8 * i))
                Triple(name, "0x" + value.toString(16), REG_QWORD)
            }
            else -> null
        }
    }

    private fun hexBytes(body: String): List<Int>? {
        val hex = body.replace(" ", "").replace(",", "").lowercase().trimEnd('\\')
        if (hex.isEmpty() || hex.length % 2 != 0 || !RegFormat.isHexString(hex)) return null
        return hex.chunked(2).map { it.toInt(16) }
    }

    private fun decodeUtf16Hex(body: String, multi: Boolean): String {
        val bytes = hexBytes(body) ?: return ""
        val units = ArrayList<Char>()
        var i = 0
        while (i + 1 < bytes.size) {
            units.add(((bytes[i] or (bytes[i + 1] shl 8)) and 0xFFFF).toChar())
            i += 2
        }
        val text = String(units.toCharArray())
        return if (multi) text.split('\u0000').filter { it.isNotEmpty() }.joinToString("\n") else text.trimEnd('\u0000')
    }
}

// Compose UI

/** Text loaded when the registry editor opens; empty string when the file is missing. */
internal fun readRegistryText(file: File?): String {
    if (file == null || !file.isFile) return ""
    return try { file.readText() } catch (_: Exception) { "" }
}

/** Manual registry editor: browse and search keys, edit, import .reg, reset to defaults. */
@Composable
fun RegistryDialog(controller: EglsController, backdrop: Backdrop, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Egls.palette
    val game = controller.selected
    val file = remember(game?.id) { game?.let { EglsPrefs.registryFile(context, it.id) } }
    var document by remember(game?.id) { mutableStateOf(RegistryDocument.parse(readRegistryText(file))) }
    var exists by remember(game?.id) { mutableStateOf(file?.isFile == true) }
    var query by remember { mutableStateOf("") }
    var selectedPath by remember(game?.id) { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Sub-page state; null means normal browsing.
    var editing by remember { mutableStateOf<ValueDraft?>(null) }
    var creatingKey by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<String?>(null) }
    var dirty by remember(game?.id) { mutableStateOf(false) }

    fun fail(text: String) { error = text; message = null }
    fun info(text: String) { message = text; error = null }

    fun save(): Boolean {
        val failure = controller.saveRegistry(document.serialize())
        if (failure != null) { fail(failure); return false }
        exists = true
        dirty = false
        return true
    }

    DialogScaffold(backdrop = backdrop, onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("注册表编辑器", size = 18.sp, weight = FontWeight.Bold)
                Txt(
                    "${game?.name ?: "未选择游戏"} · ${document.keys.size} 个键",
                    size = 12.sp, color = palette.dim, maxLines = 1,
                )
            }
        }
        if (game == null) {
            Spacer(Modifier.height(12.dp))
            Txt("请先在首页选择一个游戏。", size = 13.sp, color = palette.dim)
            return@DialogScaffold
        }
        if (!exists && !dirty) {
            Spacer(Modifier.height(8.dp))
            Txt(
                "Codes32 注册表尚未生成：首次启动游戏时会自动注册并创建；也可以点「新增键」手动开始，保存后立即创建文件。",
                size = 12.sp, color = palette.dim, lineHeight = 17.sp,
            )
        }
        message?.let { Spacer(Modifier.height(6.dp)); Txt(it, size = 12.sp, color = palette.accent, lineHeight = 17.sp) }
        error?.let { Spacer(Modifier.height(6.dp)); Txt(it, size = 12.sp, color = palette.danger, lineHeight = 17.sp) }
        Spacer(Modifier.height(10.dp))

        val draft = editing
        val importText = importing
        when {
            draft != null -> ValueEditor(
                draft = draft,
                backdrop = backdrop,
                onChange = { editing = it },
                onConfirm = { confirmed ->
                    val key = document.key(confirmed.keyPath)
                    val encoded = RegFormat.encode(confirmed.type, confirmed.input)
                    if (key == null) fail("键不存在：${confirmed.keyPath}")
                    else if (encoded.first == null) fail(encoded.second ?: "值无效")
                    else {
                        val newValue = RegValue(confirmed.valueName.trim(), confirmed.type, encoded.first!!)
                        val index = key.values.indexOfFirst { v -> v.name == confirmed.originalName }
                        if (index >= 0) key.values[index] = newValue else key.values.add(newValue)
                        dirty = true
                        editing = null
                        error = null
                    }
                },
                onCancel = { editing = null },
            )
            creatingKey -> {
                KeyCreatePane(
                    backdrop = backdrop,
                    onCreate = { input ->
                        val canonical = RegFormat.canonicalPath(input)
                        if (canonical == null) fail("键路径要以 HKEY_CURRENT_USER / HKEY_LOCAL_MACHINE / HKCU / HKLM 等根名开头")
                        else {
                            document.ensureKey(canonical)
                            selectedPath = document.key(canonical)?.path
                            dirty = true
                            creatingKey = false
                            info("已添加键：$canonical（记得点保存）")
                        }
                    },
                    onCancel = { creatingKey = false },
                )
            }
            importText != null -> ImportPane(
                text = importText,
                backdrop = backdrop,
                onTextChange = { importing = it },
                onMerge = {
                    val (applied, note) = RegFileImporter.merge(document, importText)
                    if (applied == 0) {
                        fail(note ?: "没有可导入的条目")
                    } else {
                        dirty = true
                        importing = null
                        info("已导入 $applied 条" + (note?.let { "（$it）" } ?: "") + "，记得点保存")
                    }
                },
                onCancel = { importing = null },
            )
            selectedPath == null -> {
                // Key list
                RegistryField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "搜索键路径或值名",
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                val needle = query.trim().lowercase()
                val filtered = if (needle.isEmpty()) document.keys.toList()
                else document.keys.filter { k ->
                    k.path.lowercase().contains(needle) || k.values.any { it.name.lowercase().contains(needle) }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.track)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    if (filtered.isEmpty()) {
                        Txt(
                            if (document.keys.isEmpty()) "注册表里还没有键。" else "没有匹配「${query.trim()}」的键。",
                            Modifier.padding(12.dp), size = 12.sp, color = palette.dim,
                        )
                    }
                    for (key in filtered) {
                        Row(
                            Modifier.fillMaxWidth().clickable { selectedPath = key.path; query = "" }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt(key.path, Modifier.weight(1f), size = 12.sp, color = palette.ink, maxLines = 2, lineHeight = 16.sp)
                            Spacer(Modifier.width(8.dp))
                            Txt("${key.values.size} 值", size = 11.sp, color = palette.dim)
                        }
                        GlassDivider(Modifier.padding(horizontal = 12.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                GlassButtonRow {
                    GlassButton("新增键", { error = null; creatingKey = true }, backdrop, Modifier.weight(1f), glyph = EglsGlyph.PLUS)
                    GlassButton("导入 .reg", { error = null; importing = "" }, backdrop, Modifier.weight(1f), glyph = EglsGlyph.FOLDER)
                }
                Spacer(Modifier.height(10.dp))
                GlassButtonRow {
                    GlassButton("保存", {
                        if (save()) info("已保存 ${document.keys.size} 个键，启动游戏时生效")
                    }, backdrop, Modifier.weight(1f), accent = true)
                    GlassButton("重置为默认", {
                        controller.resetRegistry()
                        document = RegistryDocument()
                        exists = false
                        dirty = false
                        info("已删除注册表文件，下次启动游戏会重新自动注册。")
                    }, backdrop, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                GlassButton("关闭", onDismiss, backdrop, Modifier.fillMaxWidth())
            }
            else -> {
                // Values of one key
                val keyPath = selectedPath ?: ""
                val key = document.key(keyPath)
                if (key == null) { selectedPath = null; return@DialogScaffold }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassButton("返回", { selectedPath = null; error = null }, backdrop, glyph = EglsGlyph.BACK)
                }
                Spacer(Modifier.height(8.dp))
                Txt(key.path, size = 12.sp, weight = FontWeight.SemiBold, color = palette.accent, lineHeight = 16.sp)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.track)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    if (key.values.isEmpty()) {
                        Txt("这个键还没有值。", Modifier.padding(12.dp), size = 12.sp, color = palette.dim)
                    }
                    key.values.forEachIndexed { index, value ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f).clickable {
                                    error = null
                                    editing = ValueDraft(
                                        keyPath = key.path,
                                        originalName = value.name,
                                        valueName = value.name,
                                        type = value.type,
                                        input = RegFormat.editorText(value.type, value.payload),
                                    )
                                },
                            ) {
                                Txt(if (value.name.isEmpty()) "(默认)" else value.name, size = 13.sp, weight = FontWeight.Medium, maxLines = 1)
                                Txt(
                                    "${RegFormat.typeName(value.type)} · ${RegFormat.display(value.type, value.payload)}",
                                    size = 11.sp, color = palette.dim, maxLines = 2, lineHeight = 15.sp,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            GlassButton("删除", {
                                key.values.removeAt(index)
                                dirty = true
                                error = null
                            }, backdrop)
                        }
                        if (index != key.values.lastIndex) GlassDivider(Modifier.padding(horizontal = 12.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                GlassButtonRow {
                    GlassButton("新增值", {
                        error = null
                        editing = ValueDraft(keyPath = key.path, originalName = null, valueName = "", type = REG_SZ, input = "")
                    }, backdrop, Modifier.weight(1f), glyph = EglsGlyph.PLUS)
                    GlassButton("删除键", {
                        document.deleteKeyTree(key.path)
                        selectedPath = null
                        dirty = true
                        info("已删除键及其子键（记得点保存）")
                    }, backdrop, Modifier.weight(1f), glyph = EglsGlyph.TRASH)
                }
                Spacer(Modifier.height(10.dp))
                GlassButtonRow {
                    GlassButton("保存", {
                        if (save()) info("已保存 ${document.keys.size} 个键，启动游戏时生效")
                    }, backdrop, Modifier.weight(1f), accent = true)
                    GlassButton("关闭", onDismiss, backdrop, Modifier.weight(1f))
                }
            }
        }
    }
}

/** One value being edited; originalName is null for a new value. */
private data class ValueDraft(
    val keyPath: String,
    val originalName: String?,
    val valueName: String,
    val type: Int,
    val input: String,
)

/** Value editor: name, type (5 common types) and data. Other types can only edit hex data. */
@Composable
private fun ValueEditor(
    draft: ValueDraft,
    backdrop: Backdrop,
    onChange: (ValueDraft) -> Unit,
    onConfirm: (ValueDraft) -> Unit,
    onCancel: () -> Unit,
) {
    val palette = Egls.palette
    Txt("值名称（留空 = 默认值）", size = 12.sp, color = palette.dim)
    Spacer(Modifier.height(4.dp))
    RegistryField(
        value = draft.valueName,
        onValueChange = { onChange(draft.copy(valueName = it)) },
        placeholder = "(默认)",
        singleLine = true,
    )
    Spacer(Modifier.height(10.dp))
    Txt("类型", size = 12.sp, color = palette.dim)
    Spacer(Modifier.height(4.dp))
    if (draft.type in EDITABLE_TYPES) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EDITABLE_TYPES.chunked(3).forEach { rowTypes ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowTypes.forEach { type ->
                        val selected = type == draft.type
                        GlassButton(
                            label = RegFormat.typeName(type).removePrefix("REG_"),
                            onClick = {
                                if (!selected) {
                                    // Reinterpret the current input as the new type where possible so it can be edited directly.
                                    val payload = RegFormat.encode(draft.type, draft.input).first
                                    val text = if (payload != null) RegFormat.editorText(type, payload) else draft.input
                                    onChange(draft.copy(type = type, input = text))
                                }
                            },
                            backdrop = backdrop,
                            modifier = Modifier.weight(1f),
                            accent = selected,
                        )
                    }
                }
            }
        }
    } else {
        Txt("${RegFormat.typeName(draft.type)}（保留原类型，只能编辑十六进制数据）", size = 12.sp, color = palette.dim)
    }
    Spacer(Modifier.height(10.dp))
    Txt(
        when (draft.type) {
            REG_SZ -> "字符串内容（REG_SZ）"
            REG_EXPAND_SZ -> "字符串内容（REG_EXPAND_SZ，%USERPROFILE% 等变量会被展开）"
            REG_DWORD -> "DWORD：十进制或 0x 十六进制（32 位）"
            REG_QWORD -> "QWORD：十进制或 0x 十六进制（64 位）"
            else -> "十六进制字节（每字节两位，可用空格分隔）"
        },
        size = 12.sp, color = palette.dim, lineHeight = 16.sp,
    )
    Spacer(Modifier.height(4.dp))
    RegistryField(
        value = draft.input,
        onValueChange = { onChange(draft.copy(input = it)) },
        placeholder = if (draft.type == REG_SZ || draft.type == REG_EXPAND_SZ) "文本" else if (draft.type == REG_DWORD) "0x00000001 或 1" else "十六进制",
        singleLine = draft.type != REG_SZ && draft.type != REG_EXPAND_SZ,
        monospace = true,
    )
    Spacer(Modifier.height(14.dp))
    GlassButtonRow {
        GlassButton("确定", { onConfirm(draft) }, backdrop, Modifier.weight(1f), accent = true)
        GlassButton("取消", onCancel, backdrop, Modifier.weight(1f))
    }
}

@Composable
private fun KeyCreatePane(backdrop: Backdrop, onCreate: (String) -> Unit, onCancel: () -> Unit) {
    val palette = Egls.palette
    var path by remember { mutableStateOf("HKEY_CURRENT_USER\\Software\\") }
    Txt("键路径（HKEY_CURRENT_USER / HKEY_LOCAL_MACHINE，可简写 HKCU / HKLM）", size = 12.sp, color = palette.dim, lineHeight = 16.sp)
    Spacer(Modifier.height(6.dp))
    RegistryField(value = path, onValueChange = { path = it }, placeholder = "HKEY_CURRENT_USER\\Software\\EGLS", singleLine = true, monospace = true)
    Spacer(Modifier.height(14.dp))
    GlassButtonRow {
        GlassButton("创建", { onCreate(path) }, backdrop, Modifier.weight(1f), accent = true)
        GlassButton("取消", onCancel, backdrop, Modifier.weight(1f))
    }
}

@Composable
private fun ImportPane(
    text: String,
    backdrop: Backdrop,
    onTextChange: (String) -> Unit,
    onMerge: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = Egls.palette
    Txt("粘贴 Windows .reg 内容（或游戏目录里 .reg 文件的文本），合并进当前注册表：", size = 12.sp, color = palette.dim, lineHeight = 16.sp)
    Spacer(Modifier.height(6.dp))
    RegistryField(
        value = text,
        onValueChange = onTextChange,
        placeholder = "Windows Registry Editor Version 5.00\n\n[HKEY_CURRENT_USER\\Software\\EGLS]\n\"Key\"=\"Value\"",
        singleLine = false,
        monospace = true,
        minHeight = 150,
    )
    Spacer(Modifier.height(14.dp))
    GlassButtonRow {
        GlassButton("导入合并", onMerge, backdrop, Modifier.weight(1f), accent = true)
        GlassButton("取消", onCancel, backdrop, Modifier.weight(1f))
    }
}

@Composable
private fun RegistryField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean,
    monospace: Boolean = false,
    minHeight: Int = 0,
) {
    val palette = Egls.palette
    val base = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(palette.track)
    val fieldModifier = if (minHeight > 0) base.height(minHeight.dp) else base
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = TextStyle(
            color = palette.ink,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        ),
        cursorBrush = SolidColor(palette.accent),
        modifier = fieldModifier.padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) {
                    Txt(placeholder, size = 13.sp, color = palette.dim.copy(alpha = 0.7f), lineHeight = 19.sp)
                }
                inner()
            }
        },
    )
}
