# AaIi 的 Jetpack Compose 界面

`apps/android-compose/` 是 AaIi 的 Android 前端，包名 `com.aaii.launcher`。启动器界面是一个 Jetpack Compose Activity（`MainActivity`），游戏库、详情页、设置和关于页都在里面；各游戏运行时另有自己的 Activity。

- `:app` 是唯一的 Gradle 模块：游戏库、游戏详情、设置、免责声明和更新对话框。Java 层直接引用 `../android/java` 和 `vendor/` 里的运行时资源。
- 液态玻璃组件在 `app/src/main/java/io/entisgls/launcher/sdl/GlassUi.kt` 和 `sdl/glass/LiquidGlass.kt`，用 Compose 自己绘制。开关、滑块和底部导航栏的部分实现移植自 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）。

各运行时的原生库（`libmain.so`、`libSDL3.so`、`libc++_shared.so` 等）由 Gradle 的 `syncNativeLibs` 任务从 `vendor/` 同步到 `jniLibs`，不需要 NDK。

构建：

```sh
./gradlew :app:assembleRelease
```
