package io.entisgls.launcher.sdl

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.AudioManager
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

/**
 * AaIi 的 CMVS 运行时：通过 cmvs-host C API（Rust libcmvs_host.so）在设备上直接运行
 * CMVS/CVNS 游戏。游戏目录只读挂载，存档写入 <游戏目录>/savedata（无法写时才回退到
 * 应用私有 profile，不复制任何游戏文件）；画面由宿主逐帧绘制到 SurfaceView，声音由
 * cmvs-host 内置的 AAudio 后端输出。
 */
class CmvsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: CmvsSettings
    private lateinit var gameDir: File
    private lateinit var gameId: String
    private var surfaceView: SurfaceView? = null
    private var errorView: android.widget.TextView? = null

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var handle = 0L
    @Volatile private var audioOff = false
    @Volatile private var frameW = 1
    @Volatile private var frameH = 1
    private var bitmap: Bitmap? = null
    private val lock = Any()
    private var renderThread: Thread? = null
    private var viewW = 1
    private var viewH = 1
    // 画面等比居中矩形（视图像素），渲染与触摸共用。
    @Volatile private var dst = Rect(0, 0, 1, 1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameDir = File(intent?.getStringExtra("cmvs_dir").orEmpty())
        gameId = intent?.getStringExtra("game_id").orEmpty()
        settings = EglsPrefs.readEngine(this, gameId).cmvs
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
        renderThread = Thread({ renderLoop() }, "cmvs-render").also { it.start() }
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
    }

    private fun pickFont(): String {
        val candidates = listOfNotNull(
            settings.fontPath.takeIf { it.isNotBlank() },
            "/system/fonts/NotoSansCJK-Regular.ttc",
            "/system/fonts/NotoSansCJKsc-Regular.otf",
            "/system/fonts/NotoSansSC-Regular.otf",
            "/system/fonts/DroidSansFallbackFull.ttf",
            "/system/fonts/NotoSansJP-Regular.otf",
        )
        return candidates.firstOrNull { File(it).isFile }.orEmpty()
    }

    private fun renderLoop() {
        try {
            if (!CmvsHost.nativeInit(applicationContext)) {
                fail("CMVS 原生初始化失败（Android 音频上下文不可用）。")
                return
            }
            val font = pickFont()
            val legacyUser = File(filesDir, "cmvs_profile/$gameId").apply { mkdirs() }.absolutePath
            Log.i("AaIi-CMVS", "open game=${gameDir.absolutePath} font=$font audio=${settings.nativeAudio} patch=${intent?.getStringExtra("game_patch").orEmpty()} encoding=${intent?.getStringExtra("game_patch_encoding").orEmpty()}")
            var created = CmvsHost.nativeOpen(
                gameDir.absolutePath, legacyUser, font, legacyUser,
                true, settings.nativeAudio)
            var audioDropped = false
            if (created == 0L && settings.nativeAudio) {
                // AAudio 初始化失败不该把整个游戏挡在门外：关掉原生音频再试一次
                created = CmvsHost.nativeOpen(
                    gameDir.absolutePath, legacyUser, font, legacyUser,
                    true, false)
                if (created != 0L) {
                    audioDropped = true
                    Log.w("AaIi-CMVS", "native audio unavailable, opened without it")
                }
            }
            if (created == 0L) {
                val why = runCatching { CmvsHost.nativeLastOpenError() }.getOrDefault("").trim()
                fail("CMVS 无法打开该游戏：请确认目录包含 data/pack/start.ps3（或 ps2/pss）与 data/pack/script.cpz。" +
                    (if (why.isNotEmpty()) "\n\n底层原因：$why" else "") +
                    "\n\n（如果这本来是 Ethornell/BGI 等其它引擎的游戏：回到游戏列表 → 长按该游戏 → 引擎设置 → 把「运行时」切回「自动」。）")
                return
            }
            if (audioDropped) audioOff = true
            synchronized(lock) {
                handle = created
                frameW = CmvsHost.nativeWidth(created).coerceAtLeast(1)
                frameH = CmvsHost.nativeHeight(created).coerceAtLeast(1)
            }
            val bmp = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
            bitmap = bmp
            updateDestination()
            running = true

            val cap = settings.fpsLimit.toIntOrNull() ?: 0
            val frameNs = if (cap > 0) 1_000_000_000L / cap else 0L
            var last = SystemClock.elapsedRealtime()
            var lastDraw = 0L
            while (running) {
                if (paused) { Thread.sleep(16); last = SystemClock.elapsedRealtime(); continue }
                val now = SystemClock.elapsedRealtime()
                var dt = (now - last).toInt().coerceIn(0, 100)
                if (dt == 0) dt = 1
                last = now
                val rc: Int
                synchronized(lock) {
                    val h = handle
                    rc = if (h != 0L) CmvsHost.nativeTick(h, bmp, dt) else -1
                }
                when (rc) {
                    1 -> {
                        val serialNow = System.nanoTime()
                        if (frameNs == 0L || serialNow - lastDraw >= frameNs) {
                            lastDraw = serialNow
                            drawFrame(bmp)
                        }
                    }
                    2 -> { running = false }
                    -1 -> {
                        val msg = synchronized(lock) { if (handle != 0L) CmvsHost.nativeError(handle) else "" }
                        fail("CMVS 运行错误：${msg.ifBlank { "未知错误" }}")
                        return
                    }
                }
                val spent = SystemClock.elapsedRealtime() - now
                val want = if (cap > 0) 1000L / cap else 8L
                if (spent < want) Thread.sleep((want - spent).coerceAtLeast(1))
            }
        } catch (t: Throwable) {
            Log.e("AaIi-CMVS", "render loop crashed", t)
            fail("CMVS 运行异常：${t.message ?: t.javaClass.simpleName}")
        }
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
            canvas = holder.lockCanvas()
            if (canvas == null) return
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bmp, null, dst, Paint().apply { isFilterBitmap = settings.bilinear })
        } catch (_: Exception) {
        } finally {
            if (canvas != null) {
                try { holder.unlockCanvasAndPost(canvas) } catch (_: Exception) {}
            }
        }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val h = handle
        if (h == 0L) return true
        val r = dst
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val x = ((event.x - r.left) / r.width() * frameW).toInt().coerceIn(0, frameW - 1)
                val y = ((event.y - r.top) / r.height() * frameH).toInt().coerceIn(0, frameH - 1)
                synchronized(lock) {
                    CmvsHost.nativePointer(h, x, y)
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) CmvsHost.nativeKey(h, 1, true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                synchronized(lock) { CmvsHost.nativeKey(h, 1, false) }
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val h = handle
        if (h != 0L) {
            val code = when (event.keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> 22
                KeyEvent.KEYCODE_ESCAPE -> 25
                KeyEvent.KEYCODE_SPACE -> 26
                KeyEvent.KEYCODE_DPAD_LEFT -> 33
                KeyEvent.KEYCODE_DPAD_UP -> 34
                KeyEvent.KEYCODE_DPAD_RIGHT -> 35
                KeyEvent.KEYCODE_DPAD_DOWN -> 36
                KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> 24
                else -> -1
            }
            if (code > 0) {
                val down = event.action == KeyEvent.ACTION_DOWN
                if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                    synchronized(lock) { CmvsHost.nativeKey(h, code, down) }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun fail(message: String) {
        Log.e("AaIi-CMVS", message)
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
            .setTitle("CMVS 启动失败")
            .setMessage(message)
            .setPositiveButton("退出") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    override fun onPause() {
        super.onPause()
        paused = true
        val h = handle
        if (h != 0L) synchronized(lock) { CmvsHost.nativePause(h, true) }
    }

    override fun onResume() {
        super.onResume()
        paused = false
        applyImmersiveFullscreen()
        val h = handle
        if (h != 0L) synchronized(lock) { CmvsHost.nativePause(h, false) }
    }

    override fun onDestroy() {
        running = false
        val thread = renderThread
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(1200) }
        }
        synchronized(lock) {
            val h = handle
            if (h != 0L) {
                CmvsHost.nativeSavePreferences(h)
                CmvsHost.nativeDestroy(h)
                handle = 0L
            }
        }
        bitmap?.recycle()
        bitmap = null
        super.onDestroy()
    }
}
