# EGLS release (R8) keep rules.
#
# AliceHub's SDL2 bootstrap (org.libsdl.app): libSDL2.so's JNI_OnLoad looks up
# the exact class names and native methods, so the whole package must survive.
-keep class org.libsdl.app.** { *; }
-keepclassmembers class org.libsdl.app.** {
    native <methods>;
    public *;
    protected *;
}

# EGLS's own SDL3 bootstrap (renamed to io.entisgls.sdl3): libSDL3.so registers
# its natives by class + method name in JNI_OnLoad, so keep it unreservedly.
-keep class io.entisgls.sdl3.** { *; }
-keepclassmembers class io.entisgls.sdl3.** {
    native <methods>;
    public *;
    protected *;
}

# Launcher classes called from native code (GameActivity.getArguments(),
# getDocumentTreeAccess()) and from JNI callbacks.
-keep class io.entisgls.launcher.sdl.** { *; }

# Keep annotations used by Compose's runtime and the liquid-glass libraries.
-keepattributes *Annotation*, InnerClasses, Signature, SourceFile, LineNumberTable

# Benign optional references pulled in transitively.
-dontwarn org.libsdl.**
-dontwarn kotlinx.**
-dontwarn org.jetbrains.annotations.**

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

# Kirikiroid2 runtime (vendor/kirikiroid2, prebuilt classes.dex): the
# Activity is launched by component name and libgame.so resolves its host
# classes (org.tvp.kirikiri2 / cocos2dx) by exact name through JNI, so the
# whole bundled runtime must survive R8 unrenamed.
-keep class org.tvp.** { *; }
-keep class org.cocos2dx.** { *; }
-keep class com.loopj.** { *; }
-keepclassmembers class org.tvp.** {
    native <methods>;
    public *;
    protected *;
}
-keepclassmembers class org.cocos2dx.** {
    native <methods>;
    public *;
    protected *;
}
-dontwarn org.tvp.**
-dontwarn org.cocos2dx.**
-dontwarn com.loopj.**
-dontwarn android.support.**
-dontwarn org.apache.**
