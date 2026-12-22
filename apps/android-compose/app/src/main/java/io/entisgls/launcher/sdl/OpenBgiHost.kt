package io.entisgls.launcher.sdl

import java.nio.ByteBuffer

/** JNI 绑定：OpenBGI（Cytlan/openbgi）C 宿主 API，libopenbgi_host.so。 */
object OpenBgiHost {
    init { System.loadLibrary("openbgi_host") }

    external fun nativeOpen(gameDir: String, userDir: String, fontPath: String, cmdLine: String, logPath: String): Long
    external fun nativeTick(handle: Long, bitmap: android.graphics.Bitmap?, deltaMs: Int): Int
    external fun nativeWidth(handle: Long): Int
    external fun nativeHeight(handle: Long): Int
    external fun nativeKey(handle: Long, vk: Int, down: Boolean): Int
    external fun nativePointer(handle: Long, x: Int, y: Int): Int
    external fun nativeButton(handle: Long, button: Int, down: Boolean, x: Int, y: Int): Int
    /** 引擎的窗口是否激活：大多数游戏每帧都查，未激活时不接受鼠标/键盘、时钟也可能停走。 */
    external fun nativeFocus(handle: Long, active: Boolean): Int
    external fun nativeWheel(handle: Long, delta: Int): Int
    external fun nativeText(handle: Long, text: String): Int
    external fun nativeAudioRead(handle: Long, buffer: ByteBuffer, frames: Int): Int
    external fun nativeSetAudioLead(handle: Long, ms: Int): Int
    external fun nativeRunAudio(handle: Long): Int
    external fun nativeDestroy(handle: Long)
    /** 引擎最近的消息（消息框文本 / 启动状态），结束或失败时展示原因；没有则返回 null。 */
    external fun nativeLastMessage(handle: Long): String?
}
