package io.entisgls.launcher.sdl

import android.app.AlertDialog
import android.app.NativeActivity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * AaIi's CMVS runtime (cmvs-rs, android-activity native host).
 * The native library libcmvs_android.so runs as a NativeActivity. Before launch the
 * launcher calls [writeCmvsLaunchConfig] to write the game directory, font path, font
 * collection index and scale filter into filesDir/launch.cfg, which native reads from
 * internal_data_path. Saves go to the app-private users/<game>. Comment input and font
 * selection reach this Activity through JNI callbacks.
 */
class CmvsGameActivity : NativeActivity() {
    private val cancelled = AtomicBoolean()
    private var choosingFont = false

    // null means no result pending; "" means cancelled; a leading space marks confirmed text (native strips it).
    private val commentResult = AtomicReference<Pair<Int, String>?>()
    private var commentDialog: AlertDialog? = null

    override fun onCreate(saved: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        applyImmersiveFullscreen()
        super.onCreate(saved)
    }

    private fun applyImmersiveFullscreen() {
        // Touch decorView first so DecorView is installed. On Android 16, calling
        // window.insetsController before setContentView throws NullPointerException
        // because mDecor is null.
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            (decor.windowInsetsController ?: window.insetsController)?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            return
        }
        @Suppress("DEPRECATION")
        decor.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    // Comment input, called by native through JNI.

    fun beginCommentInput(id: Int, initial: String, maxChars: Int) = runOnUiThread {
        commentDialog?.dismiss()
        fun answer(value: String) = commentResult.set(id to value)
        if (isFinishing || isDestroyed) {
            answer("")
            return@runOnUiThread
        }
        val field = EditText(this)
        field.setSingleLine(true)
        field.inputType = InputType.TYPE_CLASS_TEXT
        field.imeOptions = EditorInfo.IME_ACTION_DONE
        field.setText(initial)
        field.filters = arrayOf(InputFilter.LengthFilter(maxChars))
        field.selectAll()
        val dialog = AlertDialog.Builder(this).setView(field)
            .setNegativeButton(android.R.string.cancel) { _, _ -> answer("") }
            .setOnCancelListener { answer("") }
            .setPositiveButton(android.R.string.ok) { _, _ -> answer(" ${field.text}") }
            .create()
        field.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) false else {
                answer(" ${field.text}")
                dialog.dismiss()
                true
            }
        }
        field.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        commentDialog = dialog
        dialog.setOnDismissListener { if (commentDialog === dialog) commentDialog = null }
        dialog.show()
    }

    // null means waiting for input; an empty string means cancelled; a leading space marks a confirmed draft.
    fun takeCommentInput(id: Int): String? = commentResult.getAndSet(null)?.takeIf { it.first == id }?.second

    fun dismissCommentInput() = runOnUiThread {
        commentDialog?.dismiss()
        commentResult.set(null)
    }

    // Font selection, called by native through JNI; the result is written to font-result.cfg.

    fun chooseFont() {
        if (choosingFont || isFinishing || isDestroyed) return
        choosingFont = true
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(intent, 1)
        } catch (_: Exception) {
            answerFont("cancel\n")
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != 1) return
        val uri = data?.data
        if (result != RESULT_OK || uri == null) {
            answerFont("cancel\n")
            return
        }
        val index = EditText(this)
        index.inputType = InputType.TYPE_CLASS_NUMBER
        index.setText("0")
        AlertDialog.Builder(this).setTitle("字体集合索引").setMessage("普通字体使用 0")
            .setView(index).setNegativeButton("取消") { _, _ -> answerFont("cancel\n") }
            .setOnCancelListener { answerFont("cancel\n") }
            .setPositiveButton("确定") { _, _ ->
                val face = try {
                    index.text.toString().toInt().also {
                        if (it !in 0..1024) throw IllegalArgumentException()
                    }
                } catch (_: Exception) {
                    answerFont("cancel\n")
                    return@setPositiveButton
                }
                Thread({
                    try {
                        val font = importFont(uri)
                        answerFont("${font.path}\n$face\n")
                    } catch (_: Exception) {
                        answerFont("cancel\n")
                    }
                }, "cmvs-font-import").start()
            }.show()
    }

    private fun answerFont(value: String) {
        if (isDestroyed) return
        try {
            val temporary = File(filesDir, "font-result.tmp")
            Files.write(temporary.toPath(), value.toByteArray(StandardCharsets.UTF_8))
            Files.move(temporary.toPath(), File(filesDir, "font-result.cfg").toPath(),
                StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) { }
        runOnUiThread { choosingFont = false }
    }

    private fun importFont(uri: Uri): File {
        val directory = File(filesDir, "fonts")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建字体目录")
        val file = File(directory, "font-${UUID.randomUUID()}")
        contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IOException("无法读取字体文件")
            FileOutputStream(file).use { output ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    if (cancelled.get()) throw IOException("已取消")
                }
            }
        }
        return file
    }

    override fun onDestroy() {
        cancelled.set(true)
        super.onDestroy()
    }
}

/**
 * Called by the launcher before start: writes the CMVS launch config to filesDir/launch.cfg.
 * The file has four lines (game directory, font path, font collection index, scale filter)
 * that native reads line by line. Throws IOException on failure; the launcher catches and
 * shows it.
 */
fun writeCmvsLaunchConfig(context: Context, gameDir: File, gameId: String) {
    val settings = EglsPrefs.readEngine(context, gameId).cmvs
    if (!gameDir.isDirectory) throw IOException("游戏目录不可用，请从 AaIi 重新启动。")
    val font = listOfNotNull(
        settings.fontPath.takeIf { it.isNotBlank() },
        "/system/fonts/NotoSansCJK-Regular.ttc",
        "/system/fonts/NotoSansCJKsc-Regular.otf",
        "/system/fonts/NotoSansSC-Regular.otf",
        "/system/fonts/DroidSansFallbackFull.ttf",
        "/system/fonts/NotoSansJP-Regular.otf",
    ).firstOrNull { File(it).isFile } ?: throw IOException("没有可用的字体。")
    val scale = if (settings.bilinear) "bilinear" else "nearest"
    val cfg = "${gameDir.absolutePath}\n$font\n0\n$scale\n"
    val temporary = File(context.filesDir, "launch.tmp")
    Files.write(temporary.toPath(), cfg.toByteArray(StandardCharsets.UTF_8))
    Files.move(temporary.toPath(), File(context.filesDir, "launch.cfg").toPath(),
        StandardCopyOption.REPLACE_EXISTING)
    File(context.filesDir, "launch-error.txt").delete()
}
