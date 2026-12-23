# AaIi — Android Java 层

Java 层负责游戏库、目录导入、权限与 Activity 生命周期；界面在 `../android-compose/`。
原生核心为 `libmain.so`（SDL3 + EntisGLS 运行时与各引擎的 JNI 宿主），预编译于 `vendor/egls/` 及各运行时目录。
应用包名为 `com.aaii.launcher`，版本 `1.0.2`。
