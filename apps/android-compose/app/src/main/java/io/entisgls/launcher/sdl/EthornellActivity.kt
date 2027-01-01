package io.entisgls.launcher.sdl

import com.xmoezzz.ethornell.NativeEngine
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Engine session and window must be created and destroyed on the same thread; the session outlives Activity recreation. */
private object EngineQueue {
    val HANDLER: Handler = Handler(HandlerThread("ethornell-engine").apply { start() }.looper)
    val owners = HashMap<File, EthornellActivity>()
}

/**
 * AaIi's Ethornell / BGI runtime, backed by the ethornell-rs mobile engine (xmoezzz/ethornell-rs).
 * The engine runs on its own thread and is stepped by that thread's Choreographer. It draws
 * straight to the SurfaceView Surface and outputs audio itself. Touch maps to mouse input:
 * one finger is the left button, a two-finger tap is the right button menu, a two-finger
 * vertical drag is the wheel (replay history), and Back is the right button. Only the text
 * encoding (gbk maps to GBK, anything else to CP932) and the diagnostic log take effect;
 * the other settings have no ethornell-rs equivalent and are ignored.
 */
class EthornellActivity : Activity(), SurfaceHolder.Callback, Choreographer.FrameCallback {
    companion object {
        private const val TAG = "AaIi-Ethornell"
    }

    private val ui = Handler(Looper.getMainLooper())
    private val engine = EngineQueue.HANDLER

    private lateinit var settings: BgiSettings
    private lateinit var gameDir: File
    private lateinit var gameId: String
    private lateinit var logFile: File
    private var surfaceView: SurfaceView? = null
    private var errorView: android.widget.TextView? = null

    // Engine thread only.
    private var handle = 0L
    private var generation = 0L
    private var running = false
    private var sessionUser: File? = null
    private val eventMeta = LongArray(3)

    // Written on the engine thread after native teardown; read by UI callbacks.
    @Volatile private var sessionEnded = false

    // UI thread: lifecycle and audio focus.
    private val pauseState = PauseState()
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var audioFocusGeneration = 0
    @Volatile private var destroyed = false

    // UI thread: touch gesture in progress.
    private var leftDown = false
    private var twoFinger = false
    private var twoFingerMoved = false
    private var twoFingerY = 0f
    private var wheelTravel = 0f

    private class PauseState {
        var resumed = false
        var windowFocused = false
        var audioFocused = false

        fun mask(): Int = (if (resumed) 0 else NativeEngine.PAUSE_ACTIVITY) or
                (if (windowFocused && audioFocused) 0 else NativeEngine.PAUSE_FOCUS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        hideSystemBars()

        gameDir = File(intent?.getStringExtra("bgi_dir").orEmpty())
        gameId = intent?.getStringExtra("game_id").orEmpty()
        settings = EglsPrefs.readEngine(this, gameId).bgi
        logFile = File(filesDir, "bgi-log/${gameId.ifEmpty { "game" }}.txt")
        if (settings.logEnabled) logFile.parentFile?.mkdirs() else deleteLogFile()

        audioManager = getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT) { rightClickCenter() }
        }

        if (!gameDir.isDirectory) {
            showFatal("游戏目录不可用，请从 AaIi 重新启动。")
            return
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val view = SurfaceView(this)
        surfaceView = view
        view.setFocusable(true)
        view.setFocusableInTouchMode(true)
        view.setOnTouchListener { _, event -> onTouch(event) }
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
        view.holder.addCallback(this)

        val userRoot = File(filesDir, "ethornell_user/$gameId").apply { mkdirs() }
        val resourceRoot = gameDir
        // Fonts go through the engine's default loading, same as the stock ethornell-rs player (empty font_path).
        val fontPath = ""
        // A manually chosen Chinese-translated EXE means the script text is GBK, so the
        // "auto" encoding follows that to avoid mojibake. A manual encoding choice wins.
        val encoding = if (EglsPrefs.bgiWantsGbk(settings)) 1 else 0
        val flags = 0
        engine.post {
            if (NativeEngine.nativeInit(applicationContext) != NativeEngine.STATUS_OK) {
                fail(NativeEngine.nativeLastError()); return@post
            }
            val previous = EngineQueue.owners[userRoot]
            if (previous != null) {
                previous.stopSession()
                ui.post { previous.finish() }
            }
            handle = NativeEngine.nativeCreate(
                resourceRoot.absolutePath, userRoot.absolutePath, fontPath, encoding, flags)
            if (handle == 0L) {
                fail(NativeEngine.nativeLastError()); return@post
            }
            sessionUser = userRoot
            EngineQueue.owners[userRoot] = this
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // Engine thread.

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val status = NativeEngine.nativeStep(handle, System.nanoTime())
        if (status < 0) {
            fail(NativeEngine.nativeLastError()); return
        }
        drainEvents()
        if (running) Choreographer.getInstance().postFrameCallback(this)
    }

    private fun drainEvents() {
        var text = NativeEngine.nativePollEvent(handle, eventMeta)
        while (text != null) {
            val kind = eventMeta[0].toInt()
            val requestId = eventMeta[1]
            val code = eventMeta[2].toInt()
            val message = text
            when (kind) {
                NativeEngine.EVENT_DIAGNOSTIC -> appendLog(message)
                NativeEngine.EVENT_CONFIRMATION -> postToUi { showRequest(requestId, code, message) }
                NativeEngine.EVENT_CLOSED -> {
                    running = false
                    postToUi { if (!isFinishing) finish() }
                    return
                }
                NativeEngine.EVENT_TITLE -> postToUi { setTitle(message) }
                NativeEngine.EVENT_DIALOG -> {
                    val payload = NativeEngine.nativeRequestPayload(handle, requestId)
                    postToUi { showDialog(requestId, payload) }
                }
                else -> Unit
            }
            text = NativeEngine.nativePollEvent(handle, eventMeta)
        }
    }

    private fun postToUi(callback: Runnable) {
        ui.post {
            if (!sessionEnded && !destroyed && !isFinishing()) callback.run()
        }
    }

    private fun input(kind: Int, x: Float, y: Float, code: Int, value: Float) {
        engine.post {
            if (handle != 0L && running) NativeEngine.nativeInput(handle, kind, x, y, code, value)
        }
    }

    private fun fail(message: String) {
        running = false
        Log.e(TAG, "engine stopped: $message")
        appendLog("engine stopped: $message")
        postToUi {
            if (isFinishing || isDestroyed) return@postToUi
            showFatalDialog(message + engineErrorDump())
        }
    }

    /** Failure dialog: scrollable, text is selectable, Copy sends it to the clipboard in one tap. */
    private fun showFatalDialog(shown: String) {
        val tv = android.widget.TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(24, 24, 24, 24)
            text = shown
            setTextIsSelectable(true)
        }
        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.argb(238, 0, 0, 0))
            addView(tv)
        }
        AlertDialog.Builder(this)
            .setTitle("Ethornell / BGI 启动失败")
            .setView(scroll)
            .setPositiveButton("退出") { _, _ -> finish() }
            .setNeutralButton("复制") { _, _ ->
                runCatching {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("bgi error", shown))
                }
            }
            .setCancelable(false)
            .show()
    }

    /** The engine writes script error details to BGIError.txt in the user directory; attach it to the failure dialog to locate the real error. */
    private fun engineErrorDump(): String = runCatching {
        val dump = File(filesDir, "ethornell_user/$gameId/BGIError.txt")
        if (!dump.isFile) "" else "\n\n—— BGIError.txt ——\n" + dump.readText(charset("Shift_JIS")).trim()
    }.getOrElse { "" }

    // Requests and dialogs.

    /** A request with a result is a yes/no question (1 yes, 0 no). */
    private fun showRequest(requestId: Long, outputs: Int, text: String) {
        val builder = AlertDialog.Builder(this)
            .setMessage(text)
            .setCancelable(false)
        if (outputs != 0) {
            builder.setPositiveButton(android.R.string.yes) { _, _ -> complete(requestId, 1) }
                .setNegativeButton(android.R.string.no) { _, _ -> complete(requestId, 0) }
        } else {
            builder.setPositiveButton(android.R.string.ok) { _, _ -> complete(requestId, 0) }
        }
        builder.show()
    }

    /** Input dialog (event kind 5). The engine filters and limits the answer itself, so a plain text field is enough. */
    private fun showDialog(requestId: Long, payload: String?) {
        val request = try {
            JSONObject(payload ?: "")
        } catch (e: JSONException) {
            completeDialog(requestId, null); return
        }
        val type = request.optString("type")
        val builder = AlertDialog.Builder(this)
            .setTitle(request.optString("title", null))
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ -> completeDialog(requestId, null) }
        val prompt = request.optString("prompt", "")
        val fields = ArrayList<EditText>()
        val form = LinearLayout(this)
        form.orientation = LinearLayout.VERTICAL
        val padding = (16 * resources.displayMetrics.density).toInt()
        form.setPadding(padding, 0, padding, 0)
        when (type) {
            "input" -> {
                val specs = request.optJSONArray("fields")
                if (specs != null) {
                    for (i in 0 until specs.length()) {
                        val spec = specs.optJSONObject(i)
                        fields.add(addField(form, spec.optString("label"), spec.optString("initial"),
                            spec.optBoolean("numeric")))
                    }
                }
            }
            "segmented" -> {
                val count = request.optInt("segments")
                for (i in 0 until count) {
                    fields.add(addField(form, "${i + 1}/$count", "", request.optBoolean("numeric")))
                }
            }
            "select" -> {
                val options = request.optJSONArray("options")
                val count = options?.length() ?: 0
                val labels = arrayOfNulls<String>(count)
                for (i in 0 until count) labels[i] = options.optString(i)
                builder.setItems(labels) { _, which ->
                    completeDialog(requestId, JSONObject().put("index", which))
                }.show()
                return
            }
            "date" -> {
                val initial = request.optJSONArray("fields")
                for (i in 0 until 4) {
                    fields.add(addField(form, "字段 ${i + 1}", initial?.optString(i) ?: "", false))
                }
                fields.add(addField(form, "月", (request.optInt("month") + 1).toString(), true))
                fields.add(addField(form, "日", (request.optInt("day") + 1).toString(), true))
            }
            else -> {
                completeDialog(requestId, null); return
            }
        }
        if (prompt.isNotEmpty()) builder.setMessage(prompt)
        builder.setView(form).setPositiveButton(android.R.string.ok) { _, _ ->
            val answer = JSONObject()
            val texts = JSONArray()
            if (type == "date") {
                for (i in 0 until 4) texts.put(fields[i].text.toString())
                answer.put("month", number(fields[4]) - 1)
                answer.put("day", number(fields[5]) - 1)
            } else {
                for (field in fields) texts.put(field.text.toString())
            }
            answer.put("texts", texts)
            completeDialog(requestId, answer)
        }.show()
    }

    private fun addField(form: LinearLayout, hint: String, initial: String, numeric: Boolean): EditText {
        val field = EditText(this)
        field.hint = hint
        field.setText(initial)
        field.setSingleLine(true)
        if (numeric) field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        form.addView(field)
        return field
    }

    private fun number(field: EditText): Int =
        field.text.toString().trim().toIntOrNull() ?: 1

    /** A null answer means the dialog was cancelled. */
    private fun completeDialog(requestId: Long, answer: JSONObject?) {
        val json = try {
            val obj = answer ?: JSONObject()
            obj.put("accepted", answer != null)
            obj.toString()
        } catch (e: JSONException) {
            throw IllegalStateException(e)
        }
        engine.post {
            if (handle != 0L) NativeEngine.nativeCompleteDialog(handle, requestId, json)
        }
    }

    private fun complete(requestId: Long, result: Int) {
        engine.post {
            if (handle != 0L) NativeEngine.nativeCompleteRequest(handle, requestId, result)
        }
    }

    // Surface.

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val surface: Surface = holder.surface
        engine.post {
            if (handle == 0L) return@post
            if (width == 0 || height == 0) {
                NativeEngine.nativeDetachSurface(handle, generation); return@post
            }
            generation++
            if (NativeEngine.nativeSetSurface(handle, surface, width, height, generation) < 0) {
                fail(NativeEngine.nativeLastError())
            }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (sessionEnded) return
        val detached = CountDownLatch(1)
        engine.post {
            if (handle != 0L) NativeEngine.nativeDetachSurface(handle, generation)
            detached.countDown()
        }
        try {
            detached.await(5, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // Pause state and audio focus.

    private fun publishPauseState() {
        val mask = pauseState.mask()
        if (!destroyed && !sessionEnded) {
            engine.post {
                if (handle != 0L && running &&
                    NativeEngine.nativeSetPaused(handle, mask) < 0) fail(NativeEngine.nativeLastError())
            }
        }
    }

    private fun requestAudioFocus() {
        if (!pauseState.resumed || destroyed || audioFocusRequest != null) return
        val am = audioManager
        if (am == null) {
            pauseState.audioFocused = true
            publishPauseState(); return
        }
        val gen = ++audioFocusGeneration
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (destroyed || gen != audioFocusGeneration) return@setOnAudioFocusChangeListener
                pauseState.audioFocused = change == AudioManager.AUDIOFOCUS_GAIN
                if (change == AudioManager.AUDIOFOCUS_LOSS) abandonAudioFocus()
                publishPauseState()
            }, ui).build()
        audioFocusRequest = request
        val status = am.requestAudioFocus(request)
        pauseState.audioFocused = status == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (status == AudioManager.AUDIOFOCUS_REQUEST_FAILED) abandonAudioFocus()
        publishPauseState()
    }

    private fun abandonAudioFocus() {
        ++audioFocusGeneration
        pauseState.audioFocused = false
        val am = audioManager
        val req = audioFocusRequest
        if (am != null && req != null) am.abandonAudioFocusRequest(req)
        audioFocusRequest = null
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        pauseState.resumed = true
        publishPauseState()
        requestAudioFocus()
    }

    override fun onPause() {
        pauseState.resumed = false
        abandonAudioFocus()
        publishPauseState()
        super.onPause()
    }

    private fun stopSession() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        if (handle != 0L) {
            NativeEngine.nativeDestroy(handle)
            handle = 0L
            val user = sessionUser
            if (user != null) EngineQueue.owners.remove(user, this)
            sessionUser = null
        }
        sessionEnded = true
    }

    override fun onDestroy() {
        destroyed = true
        abandonAudioFocus()
        engine.post { stopSession() }
        deleteLogFile() // Leaving the game deletes the log. Use Copy in the log panel before exiting to keep it.
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        pauseState.windowFocused = hasFocus
        if (hasFocus) {
            hideSystemBars()
            requestAudioFocus()
        } else {
            leftDown = false
            twoFinger = false
        }
        publishPauseState()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            // Touch decorView first so DecorView is installed. On Android 16,
            // window.insetsController throws NullPointerException when mDecor is null
            // (same as CmvsGameActivity and YuRisActivity).
            val decor = window.decorView
            val controller: WindowInsetsController? = decor.windowInsetsController ?: window.insetsController
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            return
        }
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    // Input.

    /** One finger is the left button; a two-finger tap is the right button (game menu); a two-finger vertical drag is the wheel (replay history). */
    private fun onTouch(event: MotionEvent): Boolean {
        val x = event.getX(0)
        val y = event.getY(0)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestAudioFocus()
                twoFinger = false
                leftDown = true
                input(NativeEngine.INPUT_MOVE, x, y, 0, 0f)
                input(NativeEngine.INPUT_BUTTON_DOWN, x, y, NativeEngine.BUTTON_LEFT, 0f)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2 && !twoFinger) {
                    twoFinger = true
                    twoFingerMoved = false
                    twoFingerY = averageY(event)
                    wheelTravel = 0f
                    leftDown = false
                    input(NativeEngine.INPUT_CANCEL, x, y, 0, 0f)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFinger) {
                    val averageY = averageY(event)
                    wheelTravel += averageY - twoFingerY
                    twoFingerY = averageY
                    val notch = 48 * resources.displayMetrics.density
                    while (kotlin.math.abs(wheelTravel) >= notch) {
                        twoFingerMoved = true
                        val delta = if (wheelTravel > 0) 1f else -1f
                        wheelTravel -= delta * notch
                        input(NativeEngine.INPUT_WHEEL, x, y, 0, delta)
                    }
                } else if (leftDown) {
                    input(NativeEngine.INPUT_MOVE, x, y, 0, 0f)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (twoFinger && !twoFingerMoved && event.pointerCount == 2) {
                    twoFingerMoved = true
                    rightClick(x, y)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (leftDown) {
                    input(NativeEngine.INPUT_MOVE, x, y, 0, 0f)
                    input(NativeEngine.INPUT_BUTTON_UP, x, y, NativeEngine.BUTTON_LEFT, 0f)
                }
                leftDown = false
                twoFinger = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                leftDown = false
                twoFinger = false
                input(NativeEngine.INPUT_CANCEL, x, y, 0, 0f)
                return true
            }
            else -> return false
        }
    }

    private fun averageY(event: MotionEvent): Float {
        var sum = 0f
        val count = minOf(event.pointerCount, 2)
        for (i in 0 until count) sum += event.getY(i)
        return sum / count
    }

    private fun rightClick(x: Float, y: Float) {
        input(NativeEngine.INPUT_BUTTON_DOWN, x, y, NativeEngine.BUTTON_RIGHT, 0f)
        input(NativeEngine.INPUT_BUTTON_UP, x, y, NativeEngine.BUTTON_RIGHT, 0f)
    }

    private fun rightClickCenter() {
        val view = surfaceView ?: return
        rightClick(view.width / 2f, view.height / 2f)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Back opens or closes the game menu, same as the right button.
        rightClickCenter()
    }

    /** Windows virtual key codes (scripts bind input to these keys). */
    private fun virtualKey(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A -> 0x0D
        KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> 0x1B
        KeyEvent.KEYCODE_SPACE -> 0x20
        KeyEvent.KEYCODE_TAB -> 0x09
        KeyEvent.KEYCODE_DEL -> 0x08
        KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> 0x10
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> 0x11
        KeyEvent.KEYCODE_PAGE_UP -> 0x21
        KeyEvent.KEYCODE_PAGE_DOWN -> 0x22
        KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
        KeyEvent.KEYCODE_DPAD_UP -> 0x26
        KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
        KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
        else -> when {
            keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0x70 + keyCode - KeyEvent.KEYCODE_F1
            keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'A'.code + keyCode - KeyEvent.KEYCODE_A
            keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + keyCode - KeyEvent.KEYCODE_0
            else -> 0
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val vk = virtualKey(keyCode)
        if (vk == 0) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) input(NativeEngine.INPUT_KEY_DOWN, 0f, 0f, vk, 0f)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val vk = virtualKey(keyCode)
        if (vk == 0) return super.onKeyUp(keyCode, event)
        input(NativeEngine.INPUT_KEY_UP, 0f, 0f, vk, 0f)
        return true
    }

    // Log.
    private fun appendLog(line: String) {
        if (!settings.logEnabled || !this::logFile.isInitialized) return
        runCatching { logFile.appendText("$line\n") }
    }

    private fun showLog() {
        if (!this::logFile.isInitialized) return
        val tv = android.widget.TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setPadding(24, 24, 24, 24)
            text = readLogTail()
        }
        val scroll = android.widget.ScrollView(this).apply {
            setBackgroundColor(Color.argb(238, 0, 0, 0))
            addView(tv)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Ethornell / BGI 日志")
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
                ui.postDelayed(this, 1500)
            }
        }
        ui.postDelayed(refresher, 1500)
    }

    private fun deleteLogFile() {
        if (!this::logFile.isInitialized) return
        runCatching { if (logFile.exists()) logFile.delete() }
        runCatching { logFile.parentFile?.let { if (it.isDirectory && it.list()?.isEmpty() == true) it.delete() } }
    }

    private fun readLogTail(): String = runCatching {
        val engine = if (logFile.isFile) {
            val lines = logFile.readLines()
            when {
                lines.isEmpty() -> "（日志为空）"
                lines.size <= 500 -> lines.joinToString("\n")
                else -> (lines.take(80) + "…（中间省略 ${lines.size - 500} 行）…" + lines.takeLast(420)).joinToString("\n")
            }
        } else {
            "（还没有日志：先让游戏跑起来，再点这里。）"
        }
        // The engine writes script error details to BGIError.txt in the user directory; list it too so the real error is visible.
        val dump = File(filesDir, "ethornell_user/$gameId/BGIError.txt")
        if (dump.isFile) {
            val text = dump.readText(charset("Shift_JIS"))
            "$engine\n\n—— BGIError.txt ——\n${text.trim()}"
        } else {
            engine
        }
    }.getOrElse { "读取日志失败：${it.message}" }

    private fun showFatal(message: String) {
        running = false
        if (isFinishing || isDestroyed) return
        showFatalDialog(message + engineErrorDump())
    }
}
