package org.yuris.kernel

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import io.entisgls.launcher.sdl.ChinesePatchExe
import io.entisgls.launcher.sdl.EglsPrefs
import io.entisgls.launcher.sdl.YuRisSettings
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * AaIi 的 YU-RIS 运行时：直接加载 yuris-kernel 的 libyu_host_android.so（JSON 配置驱动，
 * 接口见 android/NATIVE_API.md）。游戏在用户目录原地运行（存档默认写 <游戏目录>/save），
 * 不复制游戏文件。
 *
 * 渲染线程独占内核会话：每帧 nativeTick → nativeCopyFrame → 等比绘制到 SurfaceView，
 * 触摸事件换算成游戏视口坐标后注入 nativeSetCursor / nativeSetInput。
 * DIALOG 交给内核自带的参考呈现器 [DialogPresenter]（系统 AlertDialog）。
 */
class YuRisActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private var surfaceView: SurfaceView? = null
    private lateinit var presenter: DialogPresenter
    private lateinit var settings: YuRisSettings
    private var gameDir: File? = null
    /** 启动器选定的启动 EXE（自动识别的汉化 EXE 或手动选择），只用于编码判定。 */
    private var gameExe: String = ""

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var initialized = false
    @Volatile private var surfaceReady = false
    /** SurfaceView 的原生窗口：wgpu 后端要通过它零拷贝上屏。 */
    @Volatile private var surfaceRef: android.view.Surface? = null
    /** 每次 surface 创建/重建都自增，渲染线程据此重新挂接。 */
    @Volatile private var surfaceSeq = 0
    @Volatile private var pendingResizeW = 0
    @Volatile private var pendingResizeH = 0
    /** 内核是否已直接持有当前 Surface（零拷贝上屏）；false 时走 Bitmap 读回。 */
    @Volatile private var zeroCopy = false
    /**
     * 本次会话是否走「GPU 直出（零拷贝上屏）」。启动挂接成功后就一直为 true：
     * 切后台回来 Surface 会销毁重建，必须用新 Surface 重新挂接（内核里的旧
     * presenter 还连着已失效的旧窗口，不重挂就再也看不到新帧 → 黑屏）。
     */
    @Volatile private var wantZeroCopy = false
    /** 重开 soft 会话时用的配置（GPU 挂接失败时的回退）。 */
    @Volatile private var softConfigJson: String? = null
    private var attachFailures = 0
    private var attachedSeq = -1
    private var cursorSeeded = false
    private var renderThread: Thread? = null

    // 反馈给用户的状态浮层（HUD / 版本角标）
    private var hudView: TextView? = null

    // 画面矩形（视图像素）：渲染与触摸共用，避免黑边造成坐标偏移
    @Volatile private var presentLeft = 0f
    @Volatile private var presentTop = 0f
    @Volatile private var presentWidth = 1f
    @Volatile private var presentHeight = 1f
    @Volatile private var viewWidth = 1
    @Volatile private var viewHeight = 1
    @Volatile private var frameW = 1
    @Volatile private var frameH = 1

    // 输入队列
    private val inputs = ConcurrentLinkedQueue<Int>()
    @Volatile private var pointerX = -1f
    @Volatile private var pointerY = -1f
    @Volatile private var pointerDirty = false
    private var activePointers = 0

    private var fpsDraw = 60
    private var stylePaint: Paint? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameDir = intent?.getStringExtra("yuris_dir")?.takeIf { it.isNotBlank() }?.let { File(it) }
        val gameId = intent?.getStringExtra("game_id").orEmpty()
        settings = EglsPrefs.readEngineForDir(this, gameId, gameDir?.absolutePath).yuris
        gameExe = intent?.getStringExtra("game_exe").orEmpty()
        fpsDraw = settings.fps.coerceIn(15, 240)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }

        val dir = gameDir
        if (dir == null || !dir.isDirectory) {
            Toast.makeText(applicationContext, "游戏目录不可用，请从 AaIi 重新启动。", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        presenter = DialogPresenter(this)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val view = SurfaceView(this)
        surfaceView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        // HUD 文本层（状态浮层 / 版本名角标共用）
        val hud = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setShadowLayer(2f, 1f, 1f, Color.BLACK)
            gravity = Gravity.TOP or Gravity.START
            visibility = View.GONE
        }
        hudView = hud
        root.addView(hud)
        setContentView(root)
        applyImmersiveFullscreen()

        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceRef = holder.surface
                // 只在这里自增序号：surfaceChanged 紧跟其后，不应被当成又一次重建。
                surfaceSeq++
                surfaceReady = true
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                viewWidth = width.coerceAtLeast(1)
                viewHeight = height.coerceAtLeast(1)
                surfaceRef = holder.surface
                pendingResizeW = viewWidth
                pendingResizeH = viewHeight
                surfaceReady = true
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // 只标记「当前 Surface 不能用了」；wantZeroCopy 保留，等新 Surface
                // 到来后由渲染线程重新 nativeAttachSurface（见 renderLoop）。
                surfaceRef = null
                surfaceReady = false
                zeroCopy = false
                pendingResizeW = 0
                pendingResizeH = 0
            }
        })
        view.setOnTouchListener { _, event -> handleTouch(event); true }
        updateHudText()

        renderThread = Thread({ renderLoop() }, "yu-render").also { it.start() }
    }

    private fun updateHudText() {
        val parts = ArrayList<String>()
        if (settings.showHud) parts += "YU-RIS · ${settings.backend}"
        if (settings.versionBadge) parts += "AaIi ${EglsPrefs.VERSION}"
        val text = parts.joinToString("  ")
        main.post {
            val hud = hudView ?: return@post
            hud.text = text
            hud.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            val density = resources.displayMetrics.density
            val params = hud.layoutParams as FrameLayout.LayoutParams
            params.leftMargin = (10 * density).toInt()
            params.topMargin = (8 * density).toInt()
            hud.layoutParams = params
        }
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
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveFullscreen()
    }

    override fun onPause() {
        paused = true
        if (initialized) runCatching { NativeHost.nativeSuspend() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        paused = false
        if (initialized) runCatching { NativeHost.nativeResume() }
        applyImmersiveFullscreen()
    }

    override fun onDestroy() {
        running = false
        runCatching { NativeHost.nativeShutdown() }
        renderThread?.let { thread ->
            runCatching { thread.join(1500) }
        }
        renderThread = null
        presenter.dismissAll()
        super.onDestroy()
    }

    override fun onBackPressed() {
        // 旧系统按键 / 手势力图直接退出，内核在 renderLoop 收尾时 shutdown
        running = false
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ---------------------------------------------------------------- touch ----

    private fun handleTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointers = 1
                pointerX = event.x
                pointerY = event.y
                pointerDirty = true
                inputs += EV_DOWN
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二根手指按下 = 右键（取消/返回菜单）
                if (activePointers < 2) {
                    inputs += EV_R_DOWN
                }
                activePointers++
            }
            MotionEvent.ACTION_MOVE -> {
                pointerX = event.x
                pointerY = event.y
                pointerDirty = true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                activePointers = (activePointers - 1).coerceAtLeast(0)
                if (activePointers <= 1) inputs += EV_R_UP
            }
            MotionEvent.ACTION_UP -> {
                pointerX = event.x
                pointerY = event.y
                pointerDirty = true
                inputs += EV_UP
                activePointers = 0
            }
            MotionEvent.ACTION_CANCEL -> {
                inputs += EV_UP
                if (activePointers >= 2) inputs += EV_R_UP
                activePointers = 0
            }
        }
    }

    private fun injectInputs() {
        val vw = frameW.coerceAtLeast(1)
        val vh = frameH.coerceAtLeast(1)
        if (pointerDirty) {
            pointerDirty = false
            val relX = pointerX - presentLeft
            val relY = pointerY - presentTop
            val vx = (relX * vw / presentWidth.coerceAtLeast(1f)).toInt().coerceIn(0, vw - 1)
            val vy = (relY * vh / presentHeight.coerceAtLeast(1f)).toInt().coerceIn(0, vh - 1)
            NativeHost.nativeSetCursor(vx, vy)
        }
        while (true) {
            val ev = inputs.poll() ?: break
            when (ev) {
                EV_DOWN -> NativeHost.nativeSetInput("MOUSE_L", true)
                EV_UP -> NativeHost.nativeSetInput("MOUSE_L", false)
                EV_R_DOWN -> NativeHost.nativeSetInput("MOUSE_R", true)
                EV_R_UP -> NativeHost.nativeSetInput("MOUSE_R", false)
            }
        }
    }

    // --------------------------------------------------------------- config ----

    private fun buildConfig(dir: File): String {
        val config = JSONObject()
        config.put("data_root", dir.absolutePath)
        config.put("cache_dir", File(cacheDir, "yu-runtime").apply { mkdirs() }.absolutePath)
        config.put("backend", settings.backend)
        config.put("fps", settings.fps.coerceIn(15, 240))
        if (settings.gpuBackend != "auto") config.put("gpu_backend", settings.gpuBackend)
        // 编码 auto 时把 auto 原样交给内核：内核 detect_route 会按产物签名
        // 自己判 gbk/big5/隧道(sjis_ext.bin)/UIF/UTF-8。启动器按汉化文件名
        // 猜编码会绕过这条识别链——繁中、隧道、UIF 游戏被强制 gbk 后乱码。
        // 只有用户在引擎设置里显式选了编码才传具体值。
        config.put("patch", settings.patch)
        Log.i(TAG, "patch encoding: ${settings.patch} (auto=内核自识别)")
        if (settings.saveCodec.isNotEmpty()) config.put("save_codec", settings.saveCodec)
        config.put("movie_backend", settings.movieBackend)
        config.put("compat_mode", settings.compatMode)
        if (settings.math3dScale.isNotBlank()) config.put("math3d_scale", settings.math3dScale.trim())
        // 目录里有汉化补丁标记时不锁宿主字体：补丁重映射字体（hook.ini/UIF）
        // 才能接管，否则载体字会被宿主字体显示成错形。无补丁字体时宿主
        // 字体照常生效，不受影响。
        val patchMarkers = setOf("hook.ini", "uif_config.json", "sjis_ext.bin", "codecs.json")
        val hasPatchMarker = dir.listFiles()?.any { it.name.lowercase() in patchMarkers } == true
        config.put("font_lock", settings.fontLock && !hasPatchMarker)
        if (hasPatchMarker) Log.i(TAG, "汉化补丁标记存在，font_lock 关闭让补丁字体接管")
        config.put("font_fallback", settings.fontFallback)
        config.put("prefetch", settings.prefetch)
        config.put("snapshot_defer", settings.snapshotDefer)
        config.put("bilinear_scale", settings.bilinearScale)
        config.put("vm_profile", settings.vmProfile)
        config.put("asset_timing", settings.assetTiming)
        config.put("tick_split", settings.tickSplit)
        config.put("cg_timing", settings.cgTiming)
        // 启动器里导入的自定义字体同时作为 YU-RIS 的宿主字体。
        // 没导入自定义字体时改用系统字体（字体族来自 nativeListFonts）：
        // 内核默认只认日文字体名（ＭＳ ゴシック 等），Android 上不存在，
        // 不指定就会一个字都不显示。
        val font = getSharedPreferences("egls_font", MODE_PRIVATE).getString("path", null)
            ?.takeIf { File(it).isFile }
        if (font != null) {
            config.put("font_file", font)
        } else {
            val family = pickSystemFontFamily()
            if (family != null) {
                config.put("font", family)
                Log.i(TAG, "no custom font; using system font family: $family")
            } else {
                Log.w(TAG, "no custom font and no system font family available")
            }
        }
        if (settings.debugLog) {
            val log = File(File(filesDir, "logs"), "yuris-kernel.jsonl")
            log.parentFile?.mkdirs()
            config.put("log_file", log.absolutePath)
            config.put("log_level", "verbose")
        }
        // 游戏目录里自带的翻译补丁（若存在）
        val translate = File(dir, "translate.json")
        if (translate.isFile) config.put("translate", translate.absolutePath)
        return config.toString()
    }

    // --------------------------------------------------------------- render ----

    private fun renderLoop() {
        val dir = gameDir ?: return
        try {
            NativeHost.nativeInitAndroidContext(applicationContext)
        } catch (error: Throwable) {
            Log.w(TAG, "nativeInitAndroidContext failed", error)
        }
        var config = buildConfig(dir)
        Log.i(TAG, "nativeInitJson: " + config)
        var init = runCatching { NativeHost.nativeInitJson(config) }.getOrElse { "ERR: ${it.message}" }
        if (init.startsWith("ERR") && settings.backend == "wgpu") {
            // GPU 后端不可用：显式告知用户并回退到 CPU 软渲染重试一次
            Log.w(TAG, "wgpu backend failed: $init")
            runOnUiThread {
                Toast.makeText(applicationContext, "GPU 后端不可用，已改用软渲染（soft）重试。", Toast.LENGTH_LONG).show()
            }
            config = JSONObject(config).put("backend", "soft").toString()
            init = runCatching { NativeHost.nativeInitJson(config) }.getOrElse { "ERR: ${it.message}" }
        }
        if (!init.startsWith("OK")) {
            failAndFinish("YU-RIS 启动失败", init)
            return
        }
        // wgpu 后端必须把 SurfaceView 的原生窗口交给内核零拷贝上屏：
        // 不交接时内核没有出帧目标，表现就是「有声音、没画面」。
        // 交接失败（设备 GPU/驱动不支持）就重开 soft 会话，保证一定有画面。
        softConfigJson = runCatching { JSONObject(config).put("backend", "soft").toString() }
            .getOrDefault(config)
        // 只有会话真的以 wgpu 起来了才做零拷贝交接（上面的 ERR 重试可能已把会话切成 soft）。
        if (init.contains("backend=wgpu")) {
            // SurfaceView 的回调可能比渲染线程晚到：先等窗口就绪，避免误判失败。
            val waitUntil = SystemClock.uptimeMillis() + 3000L
            while (!isFinishing && !isDestroyed && SystemClock.uptimeMillis() < waitUntil) {
                if (surfaceRef?.isValid == true) break
                try {
                    Thread.sleep(20)
                } catch (_: InterruptedException) {
                    break
                }
            }
            val surface = surfaceRef
            val attached = if (surface != null && surface.isValid) {
                runCatching { NativeHost.nativeAttachSurface(surface) }.getOrDefault(-1)
            } else {
                -1
            }
            if (attached == 0) {
                wantZeroCopy = true
                zeroCopy = true
                attachedSeq = surfaceSeq
                pendingResizeW = viewWidth
                pendingResizeH = viewHeight
                runCatching { NativeHost.nativeResizeSurface(viewWidth, viewHeight) }
                Log.i(TAG, "wgpu zero-copy present: ON")
            } else {
                Log.w(TAG, "attachSurface failed ($attached); falling back to soft backend")
                runCatching { NativeHost.nativeShutdown() }
                val softConfig = softConfigJson ?: config
                init = runCatching { NativeHost.nativeInitJson(softConfig) }
                    .getOrElse { "ERR: ${it.message}" }
                if (!init.startsWith("OK")) {
                    failAndFinish("YU-RIS 启动失败", init)
                    return
                }
                runOnUiThread {
                    Toast.makeText(applicationContext, "GPU 直出不可用，已切换为软渲染。", Toast.LENGTH_LONG).show()
                }
            }
        }
        initialized = true
        if (paused) runCatching { NativeHost.nativeSuspend() }
        running = true
        val interval = (1000L / fpsDraw).coerceAtLeast(4L)
        var bitmap: Bitmap? = null
        var pixels = IntArray(0)
        var lastFrameAt = 0L
        while (running) {
            if (paused || !surfaceReady) {
                Thread.sleep(16)
                continue
            }
            // 切后台回来 / 旋转：Surface 已销毁并重建，必须把新 Surface 重新交给内核做
            // 零拷贝上屏。内核里的旧 presenter 还连着已失效的旧窗口，不重挂就再也
            // 看不到新帧（表现就是回来之后黑屏）。
            if (wantZeroCopy && surfaceSeq != attachedSeq) {
                val surface = surfaceRef
                if (surface != null && surface.isValid) {
                    val reattached = runCatching { NativeHost.nativeAttachSurface(surface) }.getOrDefault(-1)
                    if (reattached == 0) {
                        attachedSeq = surfaceSeq
                        attachFailures = 0
                        zeroCopy = true
                        pendingResizeW = viewWidth
                        pendingResizeH = viewHeight
                        Log.i(TAG, "zero-copy re-attach: ON")
                    } else {
                        attachFailures++
                        Log.w(TAG, "zero-copy re-attach failed ($reattached, attempt=$attachFailures)")
                        if (attachFailures < 3) {
                            Thread.sleep(16)
                            continue
                        }
                        // 新 Surface 始终挂不上：旧 presenter 指向失效窗口，Bitmap 读回也拿不到帧，
                        // 只能重开 soft 会话保证一定有画面（会回到标题，需要重新读档）。
                        wantZeroCopy = false
                        zeroCopy = false
                        attachFailures = 0
                        attachedSeq = -1
                        if (!reinitSoft()) {
                            failAndFinish("YU-RIS 运行失败", NativeHost.nativeStatus())
                            break
                        }
                        runOnUiThread {
                            Toast.makeText(applicationContext, "GPU 直出不可用，已切换为软渲染。", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            val frameStart = SystemClock.uptimeMillis()
            injectInputs()
            val tick = NativeHost.nativeTick()
            val dialogs = runCatching { NativeHost.nativePendingDialogs() }.getOrDefault("")
            presenter.publish(dialogs)
            if (tick == 1 || tick == 4) {
                Log.i(TAG, "game finished tick=$tick lifecycle=" + NativeHost.nativeLifecycle())
                break
            }
            if (tick < 0) {
                failAndFinish("YU-RIS 运行失败", NativeHost.nativeStatus())
                break
            }
            if (zeroCopy) {
                val resizeW = pendingResizeW
                val resizeH = pendingResizeH
                if (resizeW > 0 && resizeH > 0) {
                    pendingResizeW = 0
                    pendingResizeH = 0
                    runCatching { NativeHost.nativeResizeSurface(resizeW, resizeH) }
                }
            }
            val size = NativeHost.nativeFrameSize()
            if (size.size >= 2 && size[0] > 0 && size[1] > 0) {
                val w = size[0]
                val h = size[1]
                frameW = w
                frameH = h
                if (zeroCopy) {
                    // 内核已经把这一帧直接写进 Surface，壳只需同步触摸映射矩形。
                    updatePresentRect(w, h)
                    lastFrameAt = frameStart
                } else {
                    if (bitmap == null || bitmap!!.width != w || bitmap!!.height != h) {
                        pixels = IntArray(w * h)
                        // 必须用 (width, height) 重载创建可变 Bitmap；用 int[] 颜色数组
                        // 重载得到的是不可变 Bitmap，setPixels 会抛 IllegalStateException。
                        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    }
                    val copied = NativeHost.nativeCopyFrame(pixels)
                    if (copied > 0) {
                        val frameBitmap = bitmap!!
                        frameBitmap.setPixels(pixels, 0, w, 0, 0, w, h)
                        drawFrame(frameBitmap)
                        lastFrameAt = frameStart
                    }
                }
                // 游戏内光标：内核只有收到光标坐标才会画出自带的鼠标指针。
                // 首次出帧把光标落在画面中心，触摸时再跟随手指。
                if (!cursorSeeded) {
                    cursorSeeded = true
                    runCatching { NativeHost.nativeSetCursor(w / 2, h / 2) }
                }
            }
            val elapsed = SystemClock.uptimeMillis() - frameStart
            if (elapsed < interval) {
                try {
                    Thread.sleep(interval - elapsed)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        running = false
        runCatching { NativeHost.nativeShutdown() }
        initialized = false
        runOnUiThread {
            if (!isFinishing) finish()
        }
    }

    private fun drawFrame(bitmap: Bitmap) {
        val view = surfaceView ?: return
        val holder = view.holder
        if (!surfaceReady) return
        var canvas: Canvas? = null
        try {
            canvas = holder.lockCanvas()
            if (canvas != null) {
                drawOnCanvas(canvas, bitmap)
            }
        } catch (error: Throwable) {
            Log.w(TAG, "drawFrame failed", error)
        } finally {
            if (canvas != null) {
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** 零拷贝路径：按与 Bitmap 路径相同的 letterbox 规则更新触摸映射矩形。 */
    private fun updatePresentRect(frameWidth: Int, frameHeight: Int) {
        val cw = viewWidth.coerceAtLeast(1)
        val ch = viewHeight.coerceAtLeast(1)
        val scale = min(cw.toFloat() / frameWidth.coerceAtLeast(1), ch.toFloat() / frameHeight.coerceAtLeast(1))
        val dstW = frameWidth * scale
        val dstH = frameHeight * scale
        presentLeft = (cw - dstW) / 2f
        presentTop = (ch - dstH) / 2f
        presentWidth = dstW
        presentHeight = dstH
    }

    private fun drawOnCanvas(canvas: Canvas, bitmap: Bitmap) {
        val cw = canvas.width.coerceAtLeast(1)
        val ch = canvas.height.coerceAtLeast(1)
        viewWidth = cw
        viewHeight = ch
        canvas.drawColor(Color.BLACK)
        val scale = min(cw.toFloat() / bitmap.width, ch.toFloat() / bitmap.height)
        val dstW = bitmap.width * scale
        val dstH = bitmap.height * scale
        val left = (cw - dstW) / 2f
        val top = (ch - dstH) / 2f
        presentLeft = left
        presentTop = top
        presentWidth = dstW
        presentHeight = dstH
        canvas.drawBitmap(
            bitmap,
            null,
            android.graphics.RectF(left, top, left + dstW, top + dstH),
            stylePaint ?: Paint(Paint.FILTER_BITMAP_FLAG).also {
                stylePaint = it
            },
        )
    }

    /** 在当前（渲染）线程重开会话，使用 soft 后端（GPU 直出不可用时的保底）。 */
    private fun reinitSoft(): Boolean {
        val soft = softConfigJson ?: return false
        runCatching { NativeHost.nativeShutdown() }
        val init = runCatching { NativeHost.nativeInitJson(soft) }
            .getOrElse { "ERR: ${it.message}" }
        Log.w(TAG, "reinit soft: $init")
        if (!init.startsWith("OK")) return false
        cursorSeeded = false
        frameW = 1
        frameH = 1
        return true
    }

    /**
     * 未导入自定义字体时挑一款覆盖中日文的系统字体族（宿主 default family）。
     * 内核引擎默认只认日文字体名（ＭＳ ゴシック 等），Android 上都没有，
     * 所以必须从系统已装字体里挑一个传给内核，否则一个字都不显示。
     */
    private fun pickSystemFontFamily(): String? {
        val families = runCatching { NativeHost.nativeListFonts().orEmpty() }
            .getOrDefault("")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (families.isEmpty()) return null
        val preferred = listOf(
            "Noto Sans CJK SC", "Noto Sans SC", "Noto Sans CJK JP", "Noto Sans JP",
            "Noto Serif CJK SC", "Noto Serif CJK JP",
            "Source Han Sans SC", "Source Han Sans CN", "Source Han Sans JP",
            "Droid Sans Fallback",
            "Noto Sans CJK TC", "Noto Sans CJK KR", "Noto Sans CJK HK",
            "Noto Sans TC", "Noto Sans KR",
        )
        for (name in preferred) {
            families.firstOrNull { it.equals(name, ignoreCase = true) }?.let { return it }
        }
        families.firstOrNull { it.contains("CJK", ignoreCase = true) && it.contains("Sans", ignoreCase = true) }
            ?.let { return it }
        families.firstOrNull { it.contains("CJK", ignoreCase = true) }?.let { return it }
        families.firstOrNull { it.contains("Noto Sans", ignoreCase = true) }?.let { return it }
        families.firstOrNull { it.contains("Fallback", ignoreCase = true) }?.let { return it }
        return families.first()
    }

    private fun failAndFinish(title: String, message: String) {
        main.post {
            if (isFinishing || isDestroyed) return@post
            runCatching {
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message.ifBlank { "未知错误" })
                    .setPositiveButton("确定") { _, _ -> finish() }
                    .setCancelable(false)
                    .show()
            }.onFailure {
                Toast.makeText(applicationContext, "$title：$message", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    companion object {
        private const val TAG = "AaIi-YuRis"
        private const val EV_DOWN = 1
        private const val EV_UP = 2
        private const val EV_R_DOWN = 3
        private const val EV_R_UP = 4
    }
}