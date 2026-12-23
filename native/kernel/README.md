# AaIi 内核

与具体引擎无关的启动决策层，逐步把散落在启动器和各引擎里的判断收进来。

## 已有模块

- `aaii_kernel.h/.cpp` — 汉化补丁识别：汉化 EXE 判定（chs/cht/sc 等标记
  带版本号/后缀都认）、配套补丁文件（同名 `.pack`/`.dll`/`.noa`/`.ain`）、
  原版 EXE 对照。规则与启动器侧 `ChinesePatchExe.kt` 一致。
  EGLS 启动配置发现（`native/launcher/game_config.cpp`）已接入：汉化小
  加载器 EXE（如 `euphoria_sc.exe`）无内嵌配置时，改读原版配置并把
  `.pack` 补丁注入为最高优先级 archive。

## Windows DLL（Win64x）

自研 Windows 系统 DLL 导出层在
`native/runtime/cotopha_port/legacy_win32_modules.cpp`（WineDvlo 的
Win64x 组件），不加载任何 Windows 二进制。已实现：
kernel32 / user32 / advapi32（Codes32 注册表），1.0.3 扩充
gdi32 / winmm / version / shell32 / ole32 / d3d9 的常用导出。

## 说明

原生运行时 `libmain.so` 目前是预编译的（`vendor/egls/`），内核与 DLL
源码的改动要在下一次原生构建时才会进入 APK；启动器侧（Kotlin/Java）
的识别与传参改动随 APK 立即生效。
