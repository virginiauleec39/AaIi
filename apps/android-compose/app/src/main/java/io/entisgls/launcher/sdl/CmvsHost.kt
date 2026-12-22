package io.entisgls.launcher.sdl

/** JNI 绑定：cmvs-host（Shizuku-in/cmvs-rs）C 宿主 API，libcmvs_host.so。 */
object CmvsHost {
    init { System.loadLibrary("cmvs_host") }

    external fun nativeInit(appContext: android.content.Context): Boolean
    external fun nativeOpen(
        game: String, user: String, font: String, legacyUser: String,
        gameSavedata: Boolean, nativeAudio: Boolean,
    ): Long
    external fun nativeTick(handle: Long, bitmap: android.graphics.Bitmap, deltaMs: Int): Int
    external fun nativeWidth(handle: Long): Int
    external fun nativeHeight(handle: Long): Int
    external fun nativePointer(handle: Long, x: Int, y: Int): Int
    external fun nativeKey(handle: Long, code: Int, pressed: Boolean): Int
    external fun nativePause(handle: Long, paused: Boolean): Int
    external fun nativeSavePreferences(handle: Long): Int
    external fun nativeError(handle: Long): String
    /** 最近一次 nativeOpen 返回 0 时 cmvs-host 给出的原因。 */
    external fun nativeLastOpenError(): String
    external fun nativeDestroy(handle: Long)
}
