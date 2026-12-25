package io.entisgls.launcher.sdl

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 自研 AI 供应商功能。
 *
 * 用户自备 OpenAI 兼容接口（地址 / 密钥 / 模型），AaIi 把游戏目录里
 * 散盘脚本的文本行批量发给接口翻译成简体中文，译文按原文哈希缓存
 * 在应用私有目录，同一句不重复翻译。密钥只存本机偏好，不上传仓库。
 *
 * 这一阶段先打通：配置保存、单句/批量翻译、缓存。游戏内实时替换
 * 文本需要各引擎运行时配合，逐步接入。
 */
object AiTranslate {

    private const val PREFS = "egls_ai_translate"

    data class Config(val endpoint: String, val apiKey: String, val model: String) {
        val isReady: Boolean get() = endpoint.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
    }

    fun readConfig(context: Context): Config {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Config(
            endpoint = prefs.getString("endpoint", "https://api.openai.com/v1") ?: "",
            apiKey = prefs.getString("api_key", "") ?: "",
            model = prefs.getString("model", "") ?: "",
        )
    }

    fun writeConfig(context: Context, config: Config) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("endpoint", config.endpoint.trim())
            .putString("api_key", config.apiKey.trim())
            .putString("model", config.model.trim())
            .commit()
    }

    private fun cacheFile(context: Context): File =
        File(context.filesDir, "ai-translate-cache.json")

    private fun readCache(context: Context): JSONObject = runCatching {
        val file = cacheFile(context)
        if (file.isFile) JSONObject(file.readText()) else JSONObject()
    }.getOrDefault(JSONObject())

    private fun writeCache(context: Context, cache: JSONObject) {
        runCatching { cacheFile(context).writeText(cache.toString()) }
    }

    /**
     * 批量翻译。已缓存的直接返回，未缓存的合并成一次请求。
     * 返回与 [lines] 一一对应的译文；失败抛异常由调用方提示。
     */
    fun translate(context: Context, lines: List<String>): List<String> {
        val config = readConfig(context)
        require(config.isReady) { "先在设置里配置 AI 供应商的接口地址、密钥和模型。" }
        val cache = readCache(context)
        val missing = lines.filter { it.isNotBlank() && !cache.has(it) }.distinct()
        if (missing.isNotEmpty()) {
            val translated = requestTranslate(config, missing)
            missing.zip(translated).forEach { (source, target) -> cache.put(source, target) }
            writeCache(context, cache)
        }
        return lines.map { if (it.isBlank()) it else cache.optString(it, it) }
    }

    private fun requestTranslate(config: Config, lines: List<String>): List<String> {
        val prompt = buildString {
            appendLine("把下面每一行日文/英文游戏文本翻译成简体中文，保持行数和顺序一致，只输出译文，每行一句，不要编号，不要解释。")
            lines.forEach { appendLine(it) }
        }
        val body = JSONObject().apply {
            put("model", config.model)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", prompt)
                })
            })
            put("temperature", 0.2)
        }
        val url = URL(config.endpoint.trimEnd('/') + "/chat/completions")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
        require(code in 200..299) { "AI 接口返回 $code：${text.take(200)}" }
        val content = JSONObject(text)
            .getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
        val result = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        require(result.size == lines.size) {
            "AI 返回行数不一致（期望 ${lines.size}，实际 ${result.size}），请重试。"
        }
        return result
    }
}
