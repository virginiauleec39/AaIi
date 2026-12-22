# AaIi — Jetpack Compose 界面

`apps/android-compose/` 是 AaIi 的 Android 前端（包名 `com.aaii.launcher`）：Jetpack Compose 单 Activity，
液态玻璃风格来自本地模块 `:backdrop`（[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)，Apache-2.0）。

- `:app`：游戏库、游戏详情、设置、免责声明/更新对话框；Java 层直接引用 `../android/java` 与 `vendor/` 的运行时资源。
- `:backdrop`：Liquid Glass 组件库（导航栏、开关、滑块、按钮、玻璃背景）。

原生库（`libmain.so`、`libSDL3.so`、`libc++_shared.so` 及各运行时 `.so`）由 Gradle 的 `syncNativeLibs`
从 `vendor/` 同步到 `jniLibs`，无需 NDK。

构建：

```sh
./gradlew :app:assembleRelease
```
