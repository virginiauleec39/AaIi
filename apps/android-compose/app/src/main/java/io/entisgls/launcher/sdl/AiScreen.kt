package io.entisgls.launcher.sdl

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.entisgls.launcher.sdl.glass.Backdrop
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * AI 功能（导航栏中间）：
 * - 工作区需用户授权（SAF 文件夹），AI 产出文件只写进工作区；
 * - 可访问游戏库等其他文件夹的信息，无需再授权文件夹即可启动游戏、获取 log；
 * - 输出按 Markdown 渲染；可添加多个 AI 供应商并切换。
 */
data class AiProvider(val name: String, val base: String, val key: String, val model: String)

object AiPrefs {
    fun prefs(c: Context) = c.getSharedPreferences("aaii_ai", Context.MODE_PRIVATE)
    fun workspace(c: Context) = prefs(c).getString("workspace", "") ?: ""
    fun setWorkspace(c: Context, v: String) = prefs(c).edit().putString("workspace", v).apply()

    fun providers(c: Context): List<AiProvider> {
        val raw = prefs(c).getString("providers", "") ?: ""
        if (raw.isNotEmpty()) runCatching {
            val arr = JSONArray(raw)
            return List(arr.length()) {
                val o = arr.getJSONObject(it)
                AiProvider(o.optString("name"), o.optString("base"), o.optString("key"), o.optString("model"))
            }
        }
        // 旧版单供应商迁移。
        val base = prefs(c).getString("provider", "") ?: ""
        if (base.isNotEmpty()) return listOf(
            AiProvider("默认", base, prefs(c).getString("apiKey", "") ?: "",
                prefs(c).getString("model", "gpt-4o-mini") ?: "gpt-4o-mini")
        )
        return emptyList()
    }

    fun saveProviders(c: Context, list: List<AiProvider>, current: Int) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("name", it.name).put("base", it.base)
                .put("key", it.key).put("model", it.model))
        }
        prefs(c).edit().putString("providers", arr.toString()).putInt("current", current).apply()
    }

    fun currentIndex(c: Context) = prefs(c).getInt("current", 0)
}

/** 把产出写进已授权工作区（SAF 目录或普通路径），返回给用户看的结果。 */
fun aiWriteWorkspace(c: Context, fileName: String, content: String): String {
    val ws = AiPrefs.workspace(c)
    if (ws.isEmpty()) return "还没授权工作区，产出没有写文件。"
    return runCatching {
        if (ws.startsWith("content://")) {
            val tree = Uri.parse(ws)
            val treeDocId = DocumentsContract.getTreeDocumentId(tree)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
            var existing: Uri? = null
            c.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == fileName) {
                        existing = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                        break
                    }
                }
            }
            val target = existing ?: DocumentsContract.createDocument(
                c.contentResolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId),
                "text/markdown", fileName,
            ) ?: error("工作区里创建文件失败")
            c.contentResolver.openOutputStream(target, "wt")!!.use {
                it.write(content.toByteArray(Charsets.UTF_8))
            }
        } else {
            File(ws).mkdirs()
            File(ws, fileName).writeText(content, Charsets.UTF_8)
        }
        "已写入工作区 $fileName。"
    }.getOrElse { "写入工作区失败：${it.message}" }
}

private fun norm(s: String) = s.lowercase().replace(Regex("[\\s_\\-·.]"), "")

/** 从一句话里认出要启动的游戏；认不出返回 null。 */
fun aiMatchGame(prompt: String, games: List<ResourceStore.Game>): ResourceStore.Game? {
    val p = norm(prompt)
    val intent = listOf("启动", "打开", "运行", "玩", "launch", "start").any { p.contains(it) }
    if (!intent) return null
    games.firstOrNull { norm(it.name).isNotEmpty() && p.contains(norm(it.name)) }?.let { return it }
    // 名字只说了一部分：取包含关系最长的那个。
    return games.filter { norm(it.name).length >= 2 && norm(it.name).contains(p.removePrefix("启动").removePrefix("打开")) }
        .maxByOrNull { it.name.length }
        ?: if (games.size == 1) games.first() else null
}

fun aiChat(
    c: Context,
    provider: AiProvider,
    prompt: String,
    gameNames: List<String>,
    onResult: (String) -> Unit,
) {
    thread {
        val result = runCatching {
            val conn = URL(provider.base.trimEnd('/') + "/chat/completions")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            if (provider.key.isNotEmpty())
                conn.setRequestProperty("Authorization", "Bearer " + provider.key)
            conn.connectTimeout = 30000
            conn.readTimeout = 120000
            conn.doOutput = true
            val system = "你是 AaIi（Android 多引擎 Galgame 运行环境）里的 AI 助手，用 Markdown 回答。" +
                "用户游戏库里有：" + gameNames.joinToString("、").ifEmpty { "（空）" } +
                "。用户想启动某个游戏时，在回答末尾单独一行写 [启动:游戏名]，AaIi 会真的启动它。"
            val body = JSONObject()
                .put("model", provider.model)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", prompt)))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText() ?: ""
            if (conn.responseCode !in 200..299) error("供应商返回 ${conn.responseCode}：${text.take(300)}")
            JSONObject(text).getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content")
        }.getOrElse { "请求失败：${it.message}" }
        Handler(Looper.getMainLooper()).post { onResult(result) }
    }
}

/** 极简 Markdown 渲染：标题、粗体、行内代码、列表、代码块。 */
@Composable
fun MarkdownText(md: String) {
    val palette = Egls.palette
    var inCode = false
    Column {
        md.lines().forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.startsWith("```") -> inCode = !inCode
                inCode -> BasicText(line.ifEmpty { " " }, style = TextStyle(
                    color = palette.ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace))
                line.startsWith("# ") -> Txt(line.drop(2), size = 19.sp, weight = FontWeight.Bold)
                line.startsWith("## ") -> Txt(line.drop(3), size = 17.sp, weight = FontWeight.Bold)
                line.startsWith("### ") -> Txt(line.drop(4), size = 15.sp, weight = FontWeight.Bold)
                line.isBlank() -> Spacer(Modifier.height(8.dp))
                else -> {
                    val text = if (line.startsWith("- ") || line.startsWith("* "))
                        "• " + line.drop(2) else line
                    BasicText(inlineMarkdown(text), style = TextStyle(
                        color = palette.ink, fontSize = 14.sp, lineHeight = 20.sp))
                }
            }
        }
    }
}

private fun inlineMarkdown(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) -> {
                val end = s.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                    i = end + 2
                } else { append(s[i]); i++ }
            }
            s[i] == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                } else { append(s[i]); i++ }
            }
            else -> { append(s[i]); i++ }
        }
    }
}

@Composable
private fun AiField(value: String, hint: String, onChange: (String) -> Unit) {
    val palette = Egls.palette
    BasicTextField(
        value = value,
        onValueChange = onChange,
        textStyle = TextStyle(color = palette.ink, fontSize = 14.sp),
        cursorBrush = SolidColor(palette.accent),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(palette.track).padding(horizontal = 14.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Txt(hint, size = 14.sp, color = palette.dim.copy(alpha = 0.7f))
                inner()
            }
        },
    )
}

@Composable
fun AiScreen(controller: EglsController, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var workspace by remember { mutableStateOf(AiPrefs.workspace(context)) }
    var providers by remember { mutableStateOf(AiPrefs.providers(context)) }
    var current by remember { mutableIntStateOf(AiPrefs.currentIndex(context)) }
    var name by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val pickWorkspace = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { tree ->
        if (tree != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }
            workspace = tree.toString()
            AiPrefs.setWorkspace(context, workspace)
            output = "工作区已授权，AI 产出文件会写到这里。"
        }
    }

    fun show(text: String, writeFile: Boolean = true) {
        output = if (writeFile) text + "\n\n" + aiWriteWorkspace(context, "ai-output.md", text) else text
    }

    fun launch(game: ResourceStore.Game) {
        val ok = controller.launchGame(game.id)
        show(if (ok) "正在启动 **${game.name}**。" else
            "启动 ${game.name} 没成功：${controller.notice ?: controller.statusMessage}")
    }

    fun send() {
        val text = prompt.trim()
        if (text.isEmpty() || busy) return
        // 本地指令先行：启动游戏、获取 log 不需要供应商，也不需要再授权文件夹。
        aiMatchGame(text, controller.games)?.let { launch(it); return }
        if (text.contains("日志") || norm(text).contains("log")) {
            show("## 启动日志\n\n```\n" + readLogText(context, 200) + "\n```")
            return
        }
        val provider = providers.getOrNull(current)
        if (provider == null) {
            show("先在上面添加一个 AI 供应商。也可以直接说「启动 游戏名」或「看日志」，这两件不用供应商。", false)
            return
        }
        busy = true
        output = "思考中…"
        aiChat(context, provider, text, controller.games.map { it.name }) { reply ->
            busy = false
            val tag = Regex("\\[启动[:：](.+?)]").find(reply)
            val clean = reply.replace(Regex("\\[启动[:：].+?]"), "").trim()
            if (tag != null) {
                val target = controller.games.firstOrNull { norm(it.name) == norm(tag.groupValues[1]) }
                    ?: aiMatchGame("启动" + tag.groupValues[1], controller.games)
                if (target != null) {
                    show(clean)
                    launch(target)
                    return@aiChat
                }
            }
            show(clean.ifEmpty { reply })
        }
    }

    Column(
        modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Txt("AI", size = 26.sp, weight = FontWeight.Bold)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (output.isEmpty()) Txt("说点什么…试试「启动 游戏名」或「看日志」。", size = 14.sp, color = Egls.palette.dim)
            else MarkdownText(output)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { AiField(prompt, "说点什么…") { prompt = it } }
            GlassButton(if (busy) "…" else "发送", { send() }, backdrop, enabled = !busy)
        }
    }
}
