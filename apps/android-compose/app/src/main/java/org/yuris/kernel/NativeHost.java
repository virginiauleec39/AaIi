package org.yuris.kernel;

/**
 * JNI binding for the kernel .so.
 *
 * <p>Method names match the exported symbols in
 * {@code crates/yu-platform/host-android/src/lib.rs} one to one (Java method
 * name = symbol suffix). Every method except {@link #nativeExportText}, which
 * is pure file IO and can run on any background thread, must be called on the
 * same thread: the kernel keeps session state in thread-local storage and
 * {@code Engine} is single-threaded {@code Rc/RefCell} inside.
 */
public final class NativeHost {
    static {
        System.loadLibrary("yu_host_android");
    }

    private NativeHost() {}

    /**
     * Recommended entry point: start from one JSON config, with keys matching
     * the {@code yu-cli} flags one to one.
     *
     * <pre>
     * {
     *   "data_root": "/sdcard/Download/yugame",   // 必填
     *   "save_root": "/sdcard/Download/yugame/save", // 省略 = data_root/save
     *   "entry": "SYSTEM_START",
     *   "debug_mode": false,
     *   "script_key": "0x11223344",
     *   "font": "Noto Sans CJK JP",
     *   "os_sound": true,      // @_OS_SOUND 注入值
     *   "audio": true,          // 是否真的出声
     *   "fps": 60,
     *   "screen_color": 32,
     *   "dx_mode": 0,
     *   "save_codec": "zlib|snappy",
     *   "media_readonly": false,
     *   "record_events": false
     * }
     * </pre>
     *
     * New capabilities only add JSON keys; the signature stays the same, so
     * each emulator shell can build the keys it needs. Returns {@code OK ...}
     * or {@code ERR: ...}.
     */
    public static native String nativeInitJson(String json);

    /**
     * Old entry point, equivalent to a JSON init that only sets
     * data/save/entry/font.
     *
     * @param fontPath path of the user-selected font file; empty string means
     *     system fonts and fonts bundled with the data directory only.
     */
    public static native String nativeInit(
            String dataRoot, String saveRoot, String entry, String fontPath, String fontFamily);

    /**
     * Initializes the NDK context (JavaVM + Context).
     *
     * <p>Must be called once before any audio call. oboe (cpal's Android audio
     * backend) uses it to get the JavaVM/Context and build the AudioTrack;
     * without it, opening the audio device panics with
     * {@code android context was not initialized}.
     *
     * @param context pass applicationContext; it is process-wide, so it does
     *     not dangle after the Activity is destroyed.
     */
    public static native int nativeInitAndroidContext(android.content.Context context);

    /**
     * Font families available on this device, newline separated; empty string
     * means none could be enumerated.
     */
    public static native String nativeListFonts();

    /**
     * Checks whether a path is a data entry the engine recognizes.
     *
     * <p>Uses the exact same code as {@code Project::discover} at kernel
     * startup: root {@code *.ypf}, {@code pac/*.ypf}, the {@code data/} layout,
     * loose root files ({@code ysbin/}, {@code cg/} ...), and the
     * {@code update1..9.ypf} incremental layers, including the {@code YPF\0}
     * magic check.
     *
     * <p>Returns JSON: {@code {"ok":true,"root":"…","kind":"packed|loose",
     * "packs":N,"updates":N}} or {@code {"ok":false,"reason":"…"}}.
     * The shell must not decide for itself what is in the directory; a
     * hand-copied rule will drift from the engine.
     */
    public static native String nativeProbeGameRoot(String path);

    /**
     * Reads the window icon from the exe resources in the game root (PE
     * {@code RT_GROUP_ICON}/{@code RT_ICON}).
     *
     * <p>Returns {@code [width, height, ARGB_8888...]}; an empty array means
     * no icon could be decoded (or there is no exe in the root). Same source
     * as {@link #nativeProbeGameRoot}, so scanning and decoding happen once on
     * the kernel side. Call it on a background thread: it reads an exe of up
     * to 64 MiB.
     */
    public static native int[] nativeGameIcon(String gameRoot);

    /**
     * Exports the text and character tables (cross-platform
     * {@code yu-engine::export}; it does not start the engine and does not
     * need the render thread).
     *
     * <p>Pure file IO, safe on any background thread, but a large project
     * blocks for seconds, so keep it off the UI thread. Independent of the
     * {@link #nativeInitJson(String)} session; no init is required.
     *
     * @param dataRoot  game data directory (contains data.ypf / data/ / pac/*.ypf)
     * @param outDir    output directory, created if missing; an app-private
     *                  directory or external storage is a good choice
     * @param format    {@code translate-json} (only translate.json: characters
     *                  and body text) or {@code csv} (full diagnostic tables)
     * @param textCodec {@code auto} / {@code cp932} / {@code gbk} / {@code big5};
     *                  empty means auto
     * @param scriptKey explicit YSTB key (8 hex digits); empty means auto-detect
     * @return {@code OK: <summary>} or {@code ERR: ...}
     */
    public static native String nativeExportText(
            String dataRoot, String outDir, String format, String textCodec, String scriptKey);



    /**
     * Binds a {@link android.view.Surface} for zero-copy presentation: the
     * kernel sends rendered frames straight to this window instead of reading
     * the whole frame back to the CPU each frame.
     *
     * <p>Call after {@code nativeInitJson} and only with the GPU backend.
     * Returns 0 on success; on non-zero, the shell keeps using the Bitmap path
     * in {@link #nativeCopyFrame}, which is not fatal.
     */
    public static native int nativeAttachSurface(android.view.Surface surface);

    /** Called when the window size changes, which rebuilds the swap chain. */
    public static native int nativeResizeSurface(int width, int height);

    /**
     * Advances one frame.
     *
     * @return {@code 0} success, keep going; {@code 1} the game has ended
     *     (script END or the main script ran out, so the shell should
     *     {@code finish()} back to its own UI); {@code -1} not initialized;
     *     {@code -2} tick failed.
     */
    public static native int nativeTick();

    /** Current frame size {@code [width, height]}; {@code [0, 0]} before the first frame. */
    public static native int[] nativeFrameSize();

    /**
     * Copies the current frame into {@code out} (length must be >= w*h) as
     * packed ARGB_8888 pixels. Returns the number of pixels written; a
     * negative value means failure.
     */
    public static native int nativeCopyFrame(int[] out);

    /** Injects an input button ({@code MOUSE_L} / {@code KEY_ENTER} ...). */
    public static native int nativeSetInput(String button, boolean pressed);

    /** Injects the cursor position in engine viewport pixels. */
    public static native int nativeSetCursor(int x, int y);

    /** Diagnostic summary, for an overlay or logcat. */
    public static native String nativeStatus();

    /**
     * Suspends the session: stops the clock (no fast-forward after resume) and
     * mutes audio output.
     *
     * <p>Call from {@code onPause}. It does not flush saves: saves hit disk at
     * the script's {@code SAVE} command already. Returns 0 on success, -1 when
     * not initialized; repeated calls are idempotent.
     */
    public static native int nativeSuspend();

    /** Resumes the session ({@code onResume}). Pairs with {@link #nativeSuspend}. */
    public static native int nativeResume();

    /**
     * Session lifecycle code.
     *
     * <ul>
     *   <li>{@code 0} running (tick can continue)</li>
     *   <li>{@code 1} finished (main script ran out)</li>
     *   <li>{@code 2} exited (script END)</li>
     *   <li>{@code 3} exited with the RESTART flag</li>
     *   <li>{@code -1} not initialized</li>
     * </ul>
     *
     * <p>Same test as the {@link #nativeTick()} return value: tick returns 1
     * if and only if this is not 0 or 1.
     */
    public static native int nativeLifecycle();

    /** Build target tag, used to check that the .so and the shell match. */
    public static native String nativeVersion();

    /**
     * External video decode capability of the device (measured with NDK on the
     * engine side; the same MIME table {@code movie_backend=external} actually
     * tries).
     *
     * <p>Returns JSON: {@code {"protocol":1,"codecs":[
     * {"mime":"video/avc","decoder":true}, ...]}}. Hardware/software flags are
     * not here (the fine-grained NDK API needs Android 16); {@code MovieCodecProbe}
     * fills them in from {@code MediaCodecList}.
     *
     * <p>Safe from any thread; does not depend on a {@code nativeInitJson}
     * session.
     */
    public static native String nativeMovieCodecs();

    /** Releases the session. Returns 0 when it actually released one. */
    public static native int nativeShutdown();

    /**
     * Consumes a cross-thread destroy request and actually releases the
     * session on the calling thread.
     *
     * <p>The idle path while suspended or without a surface does not call
     * {@link #nativeTick()}, and the destroy request is normally picked up
     * only there. Without this, exiting the app in that state would never
     * release the session. The shell polls this in its idle loop: {@code 4}
     * means released (leave the render loop), {@code 0} means no request.
     *
     * <p>Must be called on the thread that owns the session (the render
     * thread).
     */
    public static native int nativeTakeShutdownRequest();

    /**
     * Currently pending DIALOGs (JSON contract; empty string means none).
     *
     * <p>Shape (field meanings in the DIALOG section of the host UI contract in
     * {@code docs/cross-platform.md}):
     * <pre>
     * {"protocol":1,"dialogs":[
     *   {"id":7,"task":"...","caption":"名前","text":"名前を入力してください",
     *    "buttons":["ok"],"default_button":1,"icon":"none",
     *    "input":true,"input_limit":0,"default_input":"..."}
     * ]}
     * </pre>
     *
     * <p>{@code buttons} are 1-based semantic roles (ok/cancel/yes/no); the
     * shell localizes the labels and sends back the index when answering. The
     * snapshot refreshes after every successful {@link #nativeTick()}, so to
     * see a new dialog you must call this after tick returns.
     *
     * <p>Safe from any thread (the snapshot is a read-only cross-thread copy).
     */
    public static native String nativePendingDialogs();

    /**
     * Answers one DIALOG. Safe from any thread: the kernel applies it before
     * the next frame tick (immediately when the calling thread holds the
     * session).
     *
     * @param id     the {@code id} from {@link #nativePendingDialogs()}
     * @param button 1-based button index (the position in the {@code buttons} array)
     * @param text   text when {@code input=true}; pass {@code null} for
     *               non-input dialogs
     * @return {@code "OK"} or {@code "ERR: ..."}; on ERR the shell should
     *         keep the dialog open (usually a character that cannot map to
     *         CP932, a button index out of range, or a stale snapshot).
     */
    public static native String nativeAnswerDialog(long id, int button, String text);

    /**
     * Boot progress JSON (the shell polls it on the UI thread and shows a
     * spinner and stage text).
     *
     * <p>Contract: {@code {"active":true,"stage":"mount","detail":"挂载游戏数据…"}};
     * the kernel exposes facts only, the animation belongs to the shell. Safe
     * from any thread.
     */
    public static native String nativeBootProgress();
}
