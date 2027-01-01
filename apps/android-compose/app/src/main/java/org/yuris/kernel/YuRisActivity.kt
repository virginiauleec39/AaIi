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
import io.entisgls.launcher.sdl.PsbKeySettings
import io.entisgls.launcher.sdl.YuRisSettings
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * YU-RIS runtime for AaIi: loads yuris-kernel's libyu_host_android.so directly
 * (JSON-configured, API in android/NATIVE_API.md). The game runs in place in
 * the user directory (saves go to <game dir>/save by default); game files are
 * not copied.
 *
 * The render thread owns the kernel session exclusively: each frame does
 * nativeTick then nativeCopyFrame and draws the frame letterboxed into the
 * SurfaceView. Touch events are mapped to game viewport coordinates and sent
 * through nativeSetCursor / nativeSetInput. DIALOG goes to the kernel's
 * reference presenter [DialogPresenter] (system AlertDialog).
 */
class YuRisActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private var surfaceView: SurfaceView? = null
    private lateinit var presenter: DialogPresenter
    private lateinit var settings: YuRisSettings
    private var gameDir: File? = null
    private var gameId: String = ""
    /** Launch EXE chosen by the launcher (auto-detected patched EXE or manual pick). Only used for encoding detection. */
    private var gameExe: String = ""

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var initialized = false
    @Volatile private var surfaceReady = false
    /** The SurfaceView's native window: the wgpu backend presents to it with zero copy. */
    @Volatile private var surfaceRef: android.view.Surface? = null
    /** Bumped on every surface create or recreate so the render thread re-attaches. */
    @Volatile private var surfaceSeq = 0
    @Volatile private var pendingResizeW = 0
    @Volatile private var pendingResizeH = 0
    /** Whether the kernel holds the current Surface directly (zero-copy present); false means Bitmap readback. */
    @Volatile private var zeroCopy = false
    /**
     * Whether this session uses GPU direct output (zero-copy present). Stays
     * true once the initial attach succeeds. Going to the background and back
     * destroys and recreates the Surface, and the kernel must be attached to
     * the new one: its old presenter still points at the dead window, and
     * without re-attaching the new frames never appear (black screen).
     */
    @Volatile private var wantZeroCopy = false
    /** Config for reopening a soft session (fallback when GPU attach fails). */
    @Volatile private var softConfigJson: String? = null
    private var attachFailures = 0
    private var attachedSeq = -1
    private var cursorSeeded = false
    private var renderThread: Thread? = null

    // Status overlay for the user (HUD / version badge)
    private var hudView: TextView? = null

    // Picture rectangle in view pixels. Render and touch share it, so letterboxing does not shift coordinates.
    @Volatile private var presentLeft = 0f
    @Volatile private var presentTop = 0f
    @Volatile private var presentWidth = 1f
    @Volatile private var presentHeight = 1f
    @Volatile private var viewWidth = 1
    @Volatile private var viewHeight = 1
    @Volatile private var frameW = 1
    @Volatile private var frameH = 1

    // Input queue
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
        gameId = intent?.getStringExtra("game_id").orEmpty()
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
        // HUD text layer, shared by the status overlay and the version badge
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
                // Bump the sequence only here. surfaceChanged follows right
                // after and must not count as another rebuild.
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
                // Only mark the current Surface unusable. wantZeroCopy stays,
                // and the render thread re-attaches with nativeAttachSurface
                // when the new Surface arrives (see renderLoop).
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
        // Touch decorView first so DecorView is installed. On Android 16,
        // calling window.insetsController before setContentView throws
        // NullPointerException because mDecor is null.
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
        // Old system back key or gesture exits directly; the kernel shuts down
        // when renderLoop finishes.
        running = false
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // Touch input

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
                // A second finger down means right click (cancel / back menu)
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

    // Config

    private fun buildConfig(dir: File): String {
        val config = JSONObject()
        config.put("data_root", dir.absolutePath)
        config.put("cache_dir", File(cacheDir, "yu-runtime").apply { mkdirs() }.absolutePath)
        config.put("backend", settings.backend)
        config.put("fps", settings.fps.coerceIn(15, 240))
        if (settings.gpuBackend != "auto") config.put("gpu_backend", settings.gpuBackend)
        // With encoding set to auto, pass auto through to the kernel: its
        // detect_route decides gbk/big5/tunnel (sjis_ext.bin)/UIF/UTF-8 from
        // the output signature. Guessing the encoding in the launcher from the
        // patch file name bypasses that chain, so traditional Chinese, tunnel
        // and UIF games end up forced to gbk and show mojibake. Pass a concrete
        // value only when the user picked an encoding in engine settings.
        config.put("patch", settings.patch)
        Log.i(TAG, "patch encoding: ${settings.patch} (auto=内核自识别)")
        if (settings.saveCodec.isNotEmpty()) config.put("save_codec", settings.saveCodec)
        config.put("movie_backend", settings.movieBackend)
        config.put("compat_mode", settings.compatMode)
        if (settings.math3dScale.isNotBlank()) config.put("math3d_scale", settings.math3dScale.trim())
        // Don't lock the host font when the directory has a patch marker: only
        // then can a remapped patch font (hook.ini/UIF) take over, otherwise
        // the host font renders the glyphs with the wrong shapes. Without a
        // patch font the host font applies as usual.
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
        // A custom font imported in the launcher is also used as the YU-RIS
        // host font. Without one, fall back to a system font (family names
        // come from nativeListFonts): the kernel's default font names are
        // Japanese (MS Gothic and friends), none of which exist on Android,
        // so nothing would be drawn without this.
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
        // A translation patch shipped in the game directory, if present:
        // precompiled .yusub first, then translate.json. The kernel detects
        // the format by extension or the YSUB magic number.
        val translate = listOf("translate.yusub", "translate.json")
            .map { File(dir, it) }
            .firstOrNull { it.isFile }
        if (translate != null) config.put("translate", translate.absolutePath)
        return config.toString()
    }

    // Render

    private fun renderLoop() {
        val dir = gameDir ?: return
        try {
            NativeHost.nativeInitAndroidContext(applicationContext)
        } catch (error: Throwable) {
            Log.w(TAG, "nativeInitAndroidContext failed", error)
        }
        // E-mote encrypted PSB body key. The kernel only reads it from the
        // YURIS_EMOTE_KEY environment variable (decimal or 0x hex); the Android
        // host config has no matching key. Use the PSB setting the launcher
        // stored for this game, and clear it when unset so a previous game's
        // key does not linger in the process.
        val emoteKey = runCatching { PsbKeySettings.read(applicationContext, gameId) }.getOrNull()
        runCatching { android.system.Os.setenv("YURIS_EMOTE_KEY", emoteKey ?: "", true) }
        var config = buildConfig(dir)
        Log.i(TAG, "nativeInitJson: " + config)
        var init = runCatching { NativeHost.nativeInitJson(config) }.getOrElse { "ERR: ${it.message}" }
        if (init.startsWith("ERR") && settings.backend == "wgpu") {
            // GPU backend unavailable: tell the user and retry once with CPU software rendering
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
        // The wgpu backend needs the SurfaceView's native window for zero-copy
        // present: without it the kernel has no output target, which shows up
        // as sound but no picture. If attach fails (device GPU or driver does
        // not support it), reopen the session in soft mode so there is always
        // a picture.
        softConfigJson = runCatching { JSONObject(config).put("backend", "soft").toString() }
            .getOrDefault(config)
        // Do the zero-copy attach only when the session actually came up with
        // wgpu (the ERR retry above may already have switched it to soft).
        if (init.contains("backend=wgpu")) {
            // SurfaceView callbacks can arrive after the render thread; wait
            // for the window so a late surface is not mistaken for failure.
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
            // Background/foreground or rotation: the Surface was destroyed and
            // recreated, so the new one must be handed to the kernel again for
            // zero-copy present. The kernel's old presenter still points at the
            // dead window; without re-attaching, new frames never appear
            // (black screen after returning).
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
                        // The new Surface never attaches: the old presenter
                        // points at a dead window and Bitmap readback gets no
                        // frames either. Only reopening a soft session
                        // guarantees a picture (it returns to the title
                        // screen, so the player has to reload the save).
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
                    // The kernel already wrote this frame into the Surface; the shell only syncs the touch mapping rectangle.
                    updatePresentRect(w, h)
                    lastFrameAt = frameStart
                } else {
                    if (bitmap == null || bitmap!!.width != w || bitmap!!.height != h) {
                        pixels = IntArray(w * h)
                        // Must use the (width, height) overload to get a mutable
                        // Bitmap. The int[] colors overload returns an immutable
                        // Bitmap, and setPixels then throws IllegalStateException.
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
                // In-game cursor: the kernel draws its own pointer only after it
                // receives a cursor position. Seed it at the centre of the
                // picture on the first frame, then follow the finger on touch.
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

    /** Zero-copy path: updates the touch mapping rectangle with the same letterbox rules as the Bitmap path. */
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

    /** Reopens the session in soft mode on the current (render) thread. Fallback when GPU direct output is unavailable. */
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
     * Picks a system font family covering Chinese and Japanese when no custom
     * font is imported. The kernel engine only knows Japanese family names
     * (MS Gothic and friends), none of which exist on Android, so one has to
     * be picked from the installed families and passed in; otherwise nothing
     * is drawn.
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