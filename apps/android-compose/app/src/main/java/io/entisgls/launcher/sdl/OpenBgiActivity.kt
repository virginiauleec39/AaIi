package io.entisgls.launcher.sdl

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import java.io.File
import java.nio.ByteBuffer

/**
 * AaIi 的 Ethornell / BGI 运行时：OpenBGI（openbgi C99 引擎）原生宿主。
 * 引擎在游戏原目录上直接只读运行，存档由引擎写回游戏目录/savedata；画面由
 * libopenbgi_host.so 转为 RGBA 交给 SurfaceView，声音由 AudioTrack 以 44.1kHz
 * 立体声从 OpenBGI_AudioRead 拉取，触摸映射为鼠标左键和指针位置。
 */
class OpenBgiActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: BgiSettings
    private lateinit var gameDir: File
    private lateinit var gameId: String
    /** 启动器选定的启动 EXE（自动识别的汉化 EXE 或手动选择），只用于编码判定。 */
    private var gameExe: String = ""
    private var surfaceView: SurfaceView? = null
    private var errorView: android.widget.TextView? = null
    private lateinit var logFile: File

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var handle = 0L
    @Volatile private var frameW = 1
    @Volatile private var frameH = 1
    private var bitmap: Bitmap? = null
    private val lock = Any()
    private var renderThread: Thread? = null
    private var audioThread: Thread? = null
    @Volatile private var audioTrack: AudioTrack? = null
    private var viewW = 1
    private var viewH = 1
    @Volatile private var dst = Rect(0, 0, 1, 1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameDir = File(intent?.getStringExtra("bgi_dir").orEmpty())
        gameId = intent?.getStringExtra("game_id").orEmpty()
        // 引擎与宿主的诊断日志（引擎自己写 stderr，宿主把 stderr 指到这个文件）
        logFile = File(filesDir, "bgi-log/${gameId.ifEmpty { "game" }}.txt")
        settings = EglsPrefs.readEngine(this, gameId).bgi
        gameExe = intent?.getStringExtra("game_exe").orEmpty()
        // 日志开关关着就不建文件；上一局残留的也顺手清掉（正常情况下退出时就已删除）
        if (settings.logEnabled) logFile.parentFile?.mkdirs() else deleteLogFile()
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

        if (!gameDir.isDirectory) {
            showFatal("游戏目录不可用，请从 AaIi 重新启动。")
            return
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val view = SurfaceView(this)
        surfaceView = view
        root.addView(view, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val error = android.widget.TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(48, 48, 48, 48)
            visibility = View.GONE
        }
        errorView = error
        root.addView(error, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (settings.logEnabled) {
            // 右上角的小“日志”按钮：点开看引擎/宿主最近的输出（排查“脚本缺失”“没声音”这类问题）
            val logButton = android.widget.TextView(this).apply {
                text = "日志"
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(30, 16, 30, 16)
                setBackgroundColor(Color.argb(150, 0, 0, 0))
                alpha = 0.7f
                setOnClickListener { showLog() }
            }
            root.addView(logButton, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP or android.view.Gravity.END).apply {
                setMargins(0, 28, 28, 0)
            })
        }
        setContentView(root)

        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                viewW = width.coerceAtLeast(1)
                viewH = height.coerceAtLeast(1)
                updateDestination()
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        })
        view.setOnTouchListener { _, event -> handleTouch(event) }
        renderThread = Thread({ renderLoop() }, "bgi-render").also { it.start() }
    }

    private fun applyImmersiveFullscreen() {
        // 先取 decorView 触发 DecorView 安装；Android 16 上在 setContentView 之前直接调用
        // window.insetsController 会因 mDecor 为空而抛 NullPointerException。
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
        val h = handle
        if (h != 0L) synchronized(lock) { OpenBgiHost.nativeFocus(h, hasFocus) }
    }

    private fun pickFont(): String {
        val candidates = listOf(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSansCJKsc-Regular.otf",
            "/system/fonts/NotoSansSC-Regular.otf",
            "/system/fonts/DroidSansFallbackFull.ttf",
            "/system/fonts/NotoSansJP-Regular.otf",
        )
        return candidates.firstOrNull { File(it).isFile }.orEmpty()
    }

    private fun commandLine(): String {
        val parts = ArrayList<String>()
        if (settings.skipDiscCheck) parts += "--no-disc-check"
        // 引擎的 --lang 只认 en / ja；其余语言值传过去只会被当成未知选项忽略。
        if (settings.language == "en" || settings.language == "ja") parts += "--lang=${settings.language}"
        // 死循环一样贴着乱码的根源：脚本编码。auto 交给引擎按每条字符串判定；
        // 但目录里有汉化启动文件（*_sc.exe / *_chs.exe 等）时已经能确定是
        // 汉化版，auto 直接按 GBK 加载（BGI 编码选项里没有 Big5，繁体保持 auto）。
        val patchEncoding = intent?.getStringExtra("game_patch_encoding")
            ?.takeIf { it.isNotEmpty() } ?: ChinesePatchExe.textEncoding(gameExe)
        val textEncoding = if (settings.textEncoding == "auto" && patchEncoding == "gbk") {
            "gbk"
        } else {
            settings.textEncoding
        }
        if (textEncoding != "auto") parts += "--text=$textEncoding"
        return parts.joinToString(" ")
    }

    private fun renderLoop() {
        try {
            val userDir = File(filesDir, "openbgi_user/$gameId").apply { mkdirs() }.absolutePath
            val font = pickFont()
            Log.i("AaIi-OpenBGI", "open game=${gameDir.absolutePath} font=$font cmd=${commandLine()}")
            val h = OpenBgiHost.nativeOpen(gameDir.absolutePath, userDir, font, commandLine(),
                if (settings.logEnabled && this::logFile.isInitialized) logFile.absolutePath else "")
            if (h == 0L) {
                fail("OpenBGI 无法创建引擎（原生库返回空句柄）。")
                return
            }
            synchronized(lock) { handle = h }
            running = true
            if (settings.audioEnabled) {
                OpenBgiHost.nativeSetAudioLead(h, 90)
                startAudio(h)
            }
            val cap = settings.fpsLimit.toIntOrNull() ?: 0
            var last = SystemClock.elapsedRealtime()
            var lastDraw = 0L
            var loggedError = false
            while (running) {
                if (paused) { Thread.sleep(16); last = SystemClock.elapsedRealtime(); continue }
                val now = SystemClock.elapsedRealtime()
                var dt = (now - last).toInt().coerceIn(0, 100)
                if (dt == 0) dt = 1
                last = now
                val w = OpenBgiHost.nativeWidth(h)
                val hgt = OpenBgiHost.nativeHeight(h)
                if (w > 0 && hgt > 0 && (w != frameW || hgt != frameH || bitmap == null)) {
                    frameW = w; frameH = hgt
                    bitmap?.recycle()
                    bitmap = Bitmap.createBitmap(w, hgt, Bitmap.Config.ARGB_8888)
                    updateDestination()
                }
                val rc = synchronized(lock) { OpenBgiHost.nativeTick(h, bitmap, dt) }
                if (rc == 2) { running = false; break }
                if (rc < 0 && !loggedError) { loggedError = true }
                if (rc == 1) {
                    val bmp = bitmap
                    val t = SystemClock.uptimeMillis()
                    if (bmp != null && (cap <= 0 || t - lastDraw >= 1000L / cap)) {
                        lastDraw = t
                        drawFrame(bmp)
                    }
                }
                val want = if (cap > 0) 1000L / cap else 16L
                val spent = SystemClock.elapsedRealtime() - now
                if (spent < want) Thread.sleep((want - spent).coerceAtLeast(1))
            }
            if (!isFinishing && !isDestroyed && running.not()) {
                // 游戏自身结束，或启动阶段就被引擎放弃（例如提示缺少文件 / 未注册）。
                // 把引擎最近一条消息带出来，否则只剩一句“游戏已结束”看不出原因。
                val reason = runCatching { OpenBgiHost.nativeLastMessage(h) }.getOrNull()?.trim().orEmpty()
                Log.i("AaIi-OpenBGI", "run ended, engine message: $reason")
                main.post {
                    if (!isFinishing) {
                        val builder = AlertDialog.Builder(this@OpenBgiActivity)
                            .setTitle("游戏已结束")
                            .setPositiveButton("返回 AaIi") { _, _ -> finish() }
                            .setCancelable(false)
                        if (reason.isNotEmpty()) builder.setMessage("引擎消息：$reason")
                        builder.show()
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e("AaIi-OpenBGI", "render loop crashed", t)
            fail("OpenBGI 运行异常：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun startAudio(h: Long) {
        audioThread = Thread({
            var track: AudioTrack? = null
            try {
                val rate = 44100
                val min = AudioTrack.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val bufferBytes = maxOf(min * 2, 4096)
                track = if (Build.VERSION.SDK_INT >= 23) {
                    AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                        .setAudioFormat(AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                        .setBufferSizeInBytes(bufferBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                } else {
                    @Suppress("DEPRECATION")
                    AudioTrack(AudioManager.STREAM_MUSIC, rate,
                        AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
                        bufferBytes, AudioTrack.MODE_STREAM)
                }
                audioTrack = track
                track.play()
                val frames = 1024
                val bb = ByteBuffer.allocateDirect(frames * 4)
                while (running) {
                    if (paused) { Thread.sleep(20); continue }
                    bb.clear()
                    val n = OpenBgiHost.nativeAudioRead(h, bb, frames)
                    if (n > 0) {
                        bb.limit(n * 4)
                        track.write(bb, n * 4, AudioTrack.WRITE_BLOCKING)
                    } else {
                        Thread.sleep(8)
                    }
                }
            } catch (t: Throwable) {
                Log.e("AaIi-OpenBGI", "audio thread error", t)
            } finally {
                try { track?.stop() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
                audioTrack = null
            }
        }, "bgi-audio").also { it.start() }
    }

    private fun updateDestination() {
        val vw = viewW; val vh = viewH; val fw = frameW; val fh = frameH
        val scale = minOf(vw.toFloat() / fw, vh.toFloat() / fh)
        val w = (fw * scale).toInt().coerceAtLeast(1)
        val h = (fh * scale).toInt().coerceAtLeast(1)
        dst = Rect((vw - w) / 2, (vh - h) / 2, (vw - w) / 2 + w, (vh - h) / 2 + h)
    }

    private fun drawFrame(bmp: Bitmap) {
        val view = surfaceView ?: return
        val holder = view.holder
        var canvas: Canvas? = null
        try {
            if (!holder.surface.isValid) return
            canvas = holder.lockCanvas() ?: return
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bmp, null, dst, Paint().apply { isFilterBitmap = settings.bilinear })
        } catch (_: Exception) {
        } finally {
            if (canvas != null) try { holder.unlockCanvasAndPost(canvas) } catch (_: Exception) {}
        }
    }

    private fun mapPoint(r: Rect, event: MotionEvent): Pair<Int, Int> {
        val x = ((event.x - r.left) / r.width() * frameW).toInt().coerceIn(0, frameW - 1)
        val y = ((event.y - r.top) / r.height() * frameH).toInt().coerceIn(0, frameH - 1)
        return x to y
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val h = handle
        if (h == 0L) return true
        val r = dst
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val (x, y) = mapPoint(r, event)
                synchronized(lock) {
                    OpenBgiHost.nativePointer(h, x, y)
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) OpenBgiHost.nativeButton(h, 0, true, x, y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val (x, y) = mapPoint(r, event)
                synchronized(lock) { OpenBgiHost.nativeButton(h, 0, false, x, y) }
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val h = handle
        if (h != 0L) {
            val vk = when (event.keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> 0x0D
                KeyEvent.KEYCODE_ESCAPE -> 0x1B
                KeyEvent.KEYCODE_SPACE -> 0x20
                KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
                KeyEvent.KEYCODE_DPAD_UP -> 0x26
                KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
                KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
                KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> 0x11
                else -> -1
            }
            if (vk > 0 && (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)) {
                synchronized(lock) { OpenBgiHost.nativeKey(h, vk, event.action == KeyEvent.ACTION_DOWN) }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** 日志面板：引擎（"openbgi: ..."）和宿主的文件访问记录都在这里，游戏跑着也能看。 */
    private fun showLog() {
        if (!this::logFile.isInitialized) return
        val tv = android.widget.TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(24, 24, 24, 24)
            text = readLogTail()
        }
        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.argb(238, 0, 0, 0))
            addView(tv)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("BGI 日志")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制") { _, _ ->
                runCatching {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("bgi log", readLogTail()))
                }
            }
            .create()
        dialog.show()
        val refresher = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                tv.text = readLogTail()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                main.postDelayed(this, 1500)
            }
        }
        main.postDelayed(refresher, 1500)
    }

    /** 退出游戏时删掉本次日志（以及空掉的 bgi-log 目录）；要留存请退出前在日志面板里点“复制”。 */
    private fun deleteLogFile() {
        if (!this::logFile.isInitialized) return
        runCatching { if (logFile.exists()) logFile.delete() }
        runCatching { logFile.parentFile?.let { if (it.isDirectory && it.list()?.isEmpty() == true) it.delete() } }
    }

    private fun readLogTail(): String = runCatching {
        if (!logFile.isFile) return@runCatching "（还没有日志：先让游戏跑起来，再点这里。）"
        val lines = logFile.readLines()
        when {
            lines.isEmpty() -> "（日志为空）"
            lines.size <= 500 -> lines.joinToString("\n")
            // 头部有启动信息（text mode / OpenBGI_Start），尾部是崩溃前最后的动静，两头都要
            else -> (lines.take(80) + "…（中间省略 ${lines.size - 500} 行）…" + lines.takeLast(420)).joinToString("\n")
        }
    }.getOrElse { "读取日志失败：${it.message}" }

    private fun fail(message: String) {        Log.e("AaIi-OpenBGI", message)
        main.post { showFatal(message) }
    }

    private fun showFatal(message: String) {
        running = false
        if (isFinishing || isDestroyed) return
        val tv = errorView
        if (tv != null) {
            tv.text = message
            tv.visibility = View.VISIBLE
            tv.bringToFront()
        }
        AlertDialog.Builder(this)
            .setTitle("Ethornell / BGI 启动失败")
            .setMessage(message)
            .setPositiveButton("退出") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    override fun onPause() {
        super.onPause()
        paused = true
        val h = handle
        if (h != 0L) synchronized(lock) { OpenBgiHost.nativeFocus(h, false) }
        try { audioTrack?.pause() } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        paused = false
        applyImmersiveFullscreen()
        val h = handle
        if (h != 0L) synchronized(lock) { OpenBgiHost.nativeFocus(h, true) }
        try { audioTrack?.play() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        running = false
        val at = audioThread
        if (at != null && at !== Thread.currentThread()) runCatching { at.join(600) }
        val rt = renderThread
        if (rt != null && rt !== Thread.currentThread()) runCatching { rt.join(1200) }
        synchronized(lock) {
            val h = handle
            if (h != 0L) {
                OpenBgiHost.nativeDestroy(h)   // 原生这边先关日志文件、还原 stderr
                handle = 0L
            }
        }
        deleteLogFile()                        // 用户退出游戏 → 日志自动删除
        bitmap?.recycle()
        bitmap = null
        super.onDestroy()
    }
}
