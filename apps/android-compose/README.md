# EGLS — Jetpack Compose 启动器（`jp.dvlo.gels`）

EGLS 1.1.1 是 AetherEntisGLS 的 Android 前端：**Jetpack Compose** 单 Activity 界面（游戏库 / 设置两个图标页签），
液态玻璃材质直接构建自 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的源码
（`apps/android-compose/backdrop/` 本地模块，Apache-2.0，对应上游 commit `28df770`），
导航栏、开关、滑块、按钮按上游 catalog 组件（`LiquidBottomTabs` / `LiquidToggle` / `LiquidSlider` / `LiquidButton`）高保真移植。
背景是跟随主题的气泡上升粒子层。运行 Windows 游戏的原生核心叫 **WineDvlo**，由 **Win64x** 与 **Codes32** 两个自研组件结合而成。

## 命名：Win64x / Codes32 / WineDvlo

| 名称 | 是什么 | 源码位置 |
| --- | --- | --- |
| **Win64x** | 自研虚拟 Win32 DLL 运行时：kernel32 / user32 / gdi32 / advapi32 / shell32 的导出表全部映射到 C++ 原生实现，不加载也不模拟任何 Windows 二进制 | `native/compatibility/sdk/legacy/win32_dll_runtime.{h,cpp}`、`native/runtime/cotopha_port/legacy_win32_modules.{h,cpp}` |
| **Codes32** | 自研 Windows 注册表：Win32 语义键值树（HKEY 伪句柄、大小写不敏感、REG_SZ / EXPAND_SZ / DWORD / QWORD / BINARY / MULTI_SZ），每款游戏持久化为可读文本 `files/registry/<gameId>.reg`，并导出 advapi32 的 22 个 `Reg*` 函数 | `native/compatibility/sdk/legacy/codes32.{h,cpp}`、`native/runtime/cotopha_port/codes32_exports.{h,cpp}` |
| **WineDvlo** | **Win64x + Codes32** 的结合体，原生使用（编译进同一个 `libmain.so`）。入口 `study::winedvlo::Initialize(path)` 一次性注册 Win64x 导出表并打开 Codes32 注册表，`libmain.so` 启动时由 `apps/launcher/main.cpp` 调用 | `native/winedvlo/winedvlo.{h,cpp}` |

## 与旧版的区别

| | 旧版 (1.x) | EGLS 2.x |
| --- | --- | --- |
| 软件名 | Yosuga / EntisGLS Launcher | **EGLS** |
| 包名 | `jp.dvlo.yosuga` | **`jp.dvlo.gels`**（全新安装，与旧版共存） |
| 内置游戏 | 自带《缘之空》资源，APK 约 33 MB | **不再自带任何游戏**，用户在首页点「添加游戏文件夹」授权后导入 |
| 页面 | 原生 ViewPager/Fragment | **Jetpack Compose** 单 Activity + 两个图标式 Liquid Glass 页签（无「关于」页、无徽章） |
| 底层运行时 | 无命名 | **WineDvlo** = **Win64x**（自研 DLL）+ **Codes32**（自研注册表），原生使用 |

## 目录结构

```
apps/android-compose/
├── gradle/libs.versions.toml        版本目录（AGP / Kotlin / Compose / kyant shapes）
├── backdrop/                        **Liquid Glass 库源码**（Kyant0/AndroidLiquidGlass 的 backdrop 模块，Apache-2.0，见其 LICENSE）
├── app/build.gradle.kts             模块配置：namespace=applicationId=jp.dvlo.gels（versionName 1.1.1 / 18，Release + R8）
└── app/src/main/
    ├── AndroidManifest.xml          MainActivity（Compose 入口）+ GameActivity（SDL 游戏面）
    ├── res/                         Theme.EGLS（values / values-night 深浅两套）、启动图标（上传插画作为自适应图标背景）
    └── java/io/entisgls/launcher/sdl/
        ├── MainActivity.kt          edge-to-edge、气泡背景层、图标页签切换、FAB、导入/选目录 launcher
        ├── EglsTheme.kt             深浅两套调色板，跟随系统
        ├── EglsPrefs.kt             引擎设置（egls_engine：渲染器 / HUD / 帧数限制 / 日志显示）与注册表文件路径
        ├── GameCovers.kt            封面加载：本地封面图 → VNDB API 自动获取，后台解码缓存
        ├── EglsController.kt        游戏库状态持有者：扫描/导入/就绪检查/启动/驱动导入
        ├── GlassUi.kt               Liquid Glass 组件：GlassSurface/GlassButton/GlassSwitch/GlassSlider/GlassNavBar/EglsFab
        ├── LiquidMotion.kt          AndroidLiquidGlass catalog 的 DampedDragAnimation / InteractiveHighlight / 拖动识别（移植）
        ├── EglsIcons.kt             Canvas 手绘矢量图标（库、设置、播放…）
        ├── EglsBackground.kt        Canvas 绘制的主题气泡上升粒子背景（作为 backdrop 的采样源）
        ├── HomeScreen.kt            首页：EGLS 标题、状态、导入进度、游戏库（点击进详情页，长按出菜单）
        ├── GameDetailScreen.kt      游戏详情页（封面/名称/启动）+ 贴着手指弹出的长按菜单
        ├── StorageSupport.kt        存储卷枚举（内置 + SD 卡）与权限检查
        ├── GameLibrary.kt           库记录维护：改名、移出、替换封面
        ├── SettingsScreen.kt        设置：外观 / 引擎设置（渲染器、HUD 显示、帧数限制、日志显示）/ Codes32 注册表 / 游戏
        └── Dialogs.kt               PSB 参数、Codes32 注册表、编辑游戏（改名/换封面）、移出确认（均支持返回键 / 键盘避让 / 右上角关闭）
```
包名之所以是 `io.entisgls.launcher.sdl` 而不是 `jp.dvlo.gels`，是为了直接复用 `apps/android/java`
下与 `GameActivity` 同包的 Java 类（`ResourceStore`、`ResourceImporter`、`PsbKeySettings`、`EmoteDriverImport`），
而 APK 的 **applicationId / namespace** 仍是 `jp.dvlo.gels`。

## Liquid Glass（AndroidLiquidGlass 源码模块 `:backdrop`）

- 来源：[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的 `backdrop` 模块（Apache-2.0，许可证见 `backdrop/LICENSE`），对应上游 commit `28df770`。
- 上游是 Kotlin Multiplatform 工程；这里只保留 Android 需要的 `commonMain` + `androidMain` 源码，并把 4 组 `expect/actual`
  折叠成普通声明（`RuntimeShader.kt`、`Platform.kt`、`internal/Paint.kt`、`internal/RenderEffect.kt`）。
- Gradle 中不再引用 Maven 产物 `io.github.kyant0:backdrop`：`settings.gradle.kts` 里 `include(":backdrop")`，
  app 通过 `implementation(project(":backdrop"))` 使用本地源码模块。形状库 `io.github.kyant0:shapes`（`Capsule` 等）仍是 Maven 依赖。
- 组件移植（`GlassUi.kt`）：`GlassNavBar` ← `LiquidBottomTabs`（拖动切换、按压放大、带色散折射的滑块、边缘回弹）；
  `GlassSwitch` ← `LiquidToggle`；`GlassSlider` ← `LiquidSlider`；`GlassButton` ← `LiquidButton`。
  `LiquidMotion.kt` 是 catalog 的 `DampedDragAnimation` / `InteractiveHighlight` / `inspectDragGestures` 移植。

## 构建

前置：JDK 17、Android SDK（platform `android-37.2`、build-tools `37.0.0`、NDK `27.2.12479018`），
以及先构建好原生库 `build/android-sdl3/libmain.so`、`build/android-sdl3/sdl3/libSDL3.so`：

```sh
python3 tools/build/build_sdl_android.py --sdk-root $ANDROID_HOME --java-home $JAVA_HOME --jobs 2
$ANDROID_HOME/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip --strip-unneeded build/android-sdl3/libmain.so

cd apps/android-compose
gradle --no-daemon :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

`syncNativeLibs` 与 `syncLicenseAssets` 两个 Sync 任务会自动把原生库和 SDL 许可拷进 `app/build/generated/`。
若环境需要企业代理的 CA 证书，给 Gradle 传入 `-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts`。

## 原生侧配套功能

- **WineDvlo**：`native/winedvlo/winedvlo.{h,cpp}`，`libmain.so` 的启动参数 `--registry-file <path>`
  由 `apps/launcher/main.cpp` 读出后调用 `study::winedvlo::Initialize(path)`：
  先 `Win64xRegisterExports()` 注册 Win64x 的全部虚拟导出，再 `Codes32SetStorageFile(path)` 打开本游戏的 Codes32 注册表；
  logcat 标签 `WineDvlo` 会打印 `WineDvlo native runtime ready (Win64x + Codes32)`。
- **Codes32（自研注册表）**：`codes32.{h,cpp}` 负责键值树与文本持久化（`codes32.h` 顶部注释、种子键含 HKLM Windows NT / Fonts / 时区 / HKCU Shell Folders 等），
  `codes32_exports.cpp` 负责 advapi32 的 22 个 `Reg*` 导出。每个游戏的注册表落盘为
  `files/registry/<gameId>.reg`，文本格式可读可改，设置页可预览前 400 行或一键重置为默认种子键。
- **Win64x（自研 DLL 运行时）**：`win32_dll_runtime.{h,cpp}` + `legacy_win32_modules.cpp` 把虚拟模块的
  导出调用桥接到原生 C++ 处理函数；未实现的导出会被记录以便诊断。
- **输入**：虚拟鼠标 / 触控板 / 虚拟箭头指针已在 2.4 删除。手指直接触摸画面（单指=左键、双指轻点=右键、
  双指/单指竖滑=滚轮，`window_implementation.inc` 的 FINGER 分支）；实体键盘与鼠标走 SDL 的 `SDL_EVENT_KEY_*` /
  `SDL_EVENT_MOUSE_*`；实体手柄在 `SDL_INIT_GAMEPAD` 下由 `SDL_EVENT_GAMEPAD_*` 映射（A=Enter、B=Escape、
  X=左键、Y=右键、LB/RB=滚轮、方向键/左摇杆=方向键）。
- **引擎设置按游戏独立**（长按游戏 → 引擎设置 → SharedPreferences `egls_engine_<gameId>` → `GameActivity` 参数 → `libmain.so`）：
  `--hud 0|1` HUD 显示（FPS / 帧时间 / 渲染器 / 分辨率 / 帧率上限）；`--fps-limit N` 帧数限制（**开关式**：
  默认开启 60 FPS，上限可选 30/45/60/90/120，关掉开关传 0 = 不限帧，由 `presentation.h` 的 `WindowFramePacer`
  读取 `FrameIntervalNs()`）；`--log-overlay 0|1` 日志显示（`engine_overlay.cpp` 通过 `SDL_SetLogOutputFunction`
  截获 SDL / SSystem::Trace / LogPrint 日志到环形缓冲并在画面左下角绘制，同时继续转发 logcat）。
  渲染器固定 OpenGL ES：软件光栅器切换代码已删除（它会在窗口状态移交后解引用空指针，曾导致启动 SIGSEGV）。
  全局设置结构在 `native/platform/sdl/engine_settings.h`，GL 叠加层在 `native/platform/sdl/engine_overlay.{h,cpp}`。
- **输入初始化**：`SDL_Init` 只初始化 video / audio / events，实体手柄用 `SDL_InitSubSystem(SDL_INIT_GAMEPAD)` 单独开，
  失败只记一条日志 —— 手柄不可用绝不会让游戏启动失败。
- **启动日志**：`GameActivity` 传 `--log-file <files>/logs/last-run.log`，`engine_overlay.cpp` 把每行日志同时写盘；
  设置 →「启动日志」直接读它，启动失败不需要额外工具。
- **存储卷与权限**：`ResourceStore.storageRoots` 扫描 `getExternalFilesDirs()` 返回的所有卷（内置 + SD 卡 / 读卡器 / U 盘），
  `GameLibrary` 也在所有卷上找库记录；设置 →「检查权限」列出每个卷、每个游戏目录 / SAF 授权与工作目录的可读写结果。
- **游戏详情与库维护**：点击库条目进入详情页（大封面、状态、启动、编辑游戏、引擎设置、移出游戏）；
  长按条目弹出同样的动作菜单。编辑可改显示名（写回 `library/<id>/entry.json` 的 `name`）与封面
  （相册选图 → 复制到 `files/covers/<id>.cover`，立即刷新）；移出只删 `library/<id>` 记录、Codes32 注册表与封面缓存，
  不碰用户自己的游戏目录。
- **游戏封面**：首页列表每项显示 48×64 封面；`GameCovers.kt` 先找游戏目录里的 `cover/folder/icon/thumb/...` 图片
  （SAF 与普通目录都检查），没有则用显示名查询 VNDB Kana API（`POST https://api.vndb.org/kana/vn`），
  下载第一张匹配封面缓存到 `files/covers/<id>.cover`；离线或未收录时显示首字母占位。
