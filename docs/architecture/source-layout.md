# 源码布局与职责

本仓库只面向 **Android（ARM64）**，应用名为 **AaIi**。

| 目录 | 职责 |
| --- | --- |
| `EntisGLS/` | 原始 EntisGLS SDK 输入（`Cotopha/`、`EntisGLS3/`） |
| `vendor/` | 固定版本的第三方运行时、预编译库与来源/许可证记录 |
| `native/launcher/` | 游戏发现、配置、PSB 设置与运行时会话编排 |
| `native/runtime/cotopha_port/` | 传统 Cotopha VM / 对象 / 原生绑定的移植适配 |
| `native/io/` | 游戏文件系统抽象与存档策略 |
| `native/platform/sdl/` | SDL 窗口、输入、音频、同步与图形服务 |
| `native/platform/android/` | Android 原生存储 / JNI 适配 |
| `native/extra_hosts/` | BGI / CMVS 等运行时的 Android JNI 宿主 |
| `native/extensions/emote/` | E-mote、PSB 与 TJS 集成 |
| `native/compatibility/` | SDK 兼容头与显式启用的游戏兼容配置 |
| `native/winedvlo/` | Win64x + Codes32（WineDvlo） |
| `apps/launcher/` | 原生入口（编译进 `libmain.so`） |
| `apps/android/` | Android Java 层（游戏库 / 导入 / Activity） |
| `apps/android-compose/` | Jetpack Compose 界面（`:app` + `:backdrop`） |
| `tests/` | 单元、集成与可选的运行时探针 |
| `tools/` | 构建、SDK 生成、CI 与诊断脚本 |
| `cmake/` | CMake 构建编排（Android NDK） |
| `docs/` | 架构、开发说明与历史研究记录 |
| `assets/` | 可再分发的兼容资源与许可证 |

`EntisGLS/` 保留原始 SDK，`native/runtime/cotopha_port/` 是连接引擎与现代平台的移植代码，二者不可互换。
Android 端的原生库（`libmain.so`、`libSDL3.so`、`libc++_shared.so`）已预编译并放在
`vendor/egls/android/arm64-v8a/`，日常打包 APK 只需 Gradle。
