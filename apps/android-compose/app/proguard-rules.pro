# EGLS release (R8) keep rules.
#
# EGLS's own SDL3 bootstrap (org.libsdl.app, upstream package): libSDL3.so registers
# its natives by class + method name in JNI_OnLoad, so keep it unreservedly.
-keep class org.libsdl.app.** { *; }
-keepclassmembers class org.libsdl.app.** {
    native <methods>;
    public *;
    protected *;
}

# xsystem4's SDL2 bootstrap (io.entisgls.sdl2): libxsystem4.so registers its natives
# by class + method name in JNI_OnLoad, so keep it unreservedly.
-keep class io.entisgls.sdl2.** { *; }
-keepclassmembers class io.entisgls.sdl2.** {
    native <methods>;
    public *;
    protected *;
}

# Launcher classes called from native code (GameActivity.getArguments(),
# getDocumentTreeAccess()) and from JNI callbacks.
-keep class io.entisgls.launcher.sdl.** { *; }

# ethornell-rs mobile engine (com.xmoezzz.ethornell): libethornell_mobile.so
# exports JNI symbols for NativeEngine by class + method name, so keep it.
-keep class com.xmoezzz.ethornell.NativeEngine { *; }
-keepclassmembers class com.xmoezzz.ethornell.NativeEngine {
    native <methods>;
    public *;
}

# CMVS / CVNS runtime (cmvs-rs): libcmvs_android.so NativeActivity.
# 原生库经 JNI 按方法名回调 CmvsGameActivity，必须保留这些方法（R8 会重命名/裁剪）。
-keepclassmembers class io.entisgls.launcher.sdl.CmvsGameActivity {
    void chooseFont();
    void beginCommentInput(int, java.lang.String, int);
    java.lang.String takeCommentInput(int);
    void dismissCommentInput();
}

# Keep annotations used by Compose's runtime and the liquid-glass libraries.
-keepattributes *Annotation*, InnerClasses, Signature, SourceFile, LineNumberTable

# Benign optional references pulled in transitively.
-dontwarn kotlinx.**
-dontwarn org.jetbrains.annotations.**
-dontwarn org.libsdl.**

# YU-RIS runtime JNI bridge (org.yuris.kernel.NativeHost): the exported symbols
# in libyu_host_android.so are named after the exact class + method names.
-keep class org.yuris.kernel.NativeHost { *; }
-keepclassmembers class org.yuris.kernel.NativeHost {
    native <methods>;
}

# SystemNNN-Emberfall player (com.tyranor.runtime.systemnnn): libsystemnnn.so
# resolves its host classes and callbacks by exact name.
-keep class com.tyranor.runtime.systemnnn.** { *; }
-keepclassmembers class com.tyranor.runtime.systemnnn.** {
    native <methods>;
    public *;
    protected *;
}
