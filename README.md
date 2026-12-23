# AaIi

Android 多引擎游戏运行环境（ARM64）。基于 SDL3，默认自动识别游戏目录里的引擎标记，
在「引擎设置」里也可以手动切换运行时；应用只提供本地运行环境，不包含任何游戏本体。

| 运行时 | 引擎 | 自动识别标记 | 源码仓库 | 许可证 |
| --- | --- | --- | --- | --- |
| EGLS | EntisGLS | `cotopha.xml` / `entis-launcher.xml` / `.noa` / `.csx` | [EntisGLS-SDL3](https://github.com/nL6DHZc3RhMnC/EntisGLS-SDL3) | 见该仓库（官方 SDK 另有许可条款） |
| AliceSoft | System 1–3 / 3.5–3.9 / 4.x | `.ain` / `.ald` / `System*.ini` 等 | [AliceHub](https://github.com/virginiauleec39/AliceHub) | GPL-2.0 |
| YU-RIS | YU-RIS | `*.ypf` / `pac/*.ypf` / `ysbin` | [yuris-kernel](https://github.com/virginiauleec39/yuris-kernel) | GPL-3.0-or-later |
| SystemNNN | SystemNNN | `spt/sys.spt` | [SystemNNN-Emberfall](https://github.com/virginiauleec39/SystemNNN-Emberfall) | GPL-2.0-only |
| Ethornell / BGI | Ethornell（BGI） | `.bin` / `BGI.gdb` 等 | [openbgi](https://github.com/virginiauleec39/openbgi) | GPL-2.0 |
| CMVS / CVNS | CMVS | `data/pack/start.ps3` + `script.cpz` | [cmvs-rs](https://github.com/virginiauleec39/cmvs-rs) | MIT OR Apache-2.0 |

EntisGLS 运行时基于 [EntisGLS-SDL3](https://github.com/nL6DHZc3RhMnC/EntisGLS-SDL3)（SDL3 + Cotopha 移植）。官方 EntisGLS SDK 仍受其《EntisGLS4 ライブラリ使用許諾書》约束；应用内「设置 → 关于 → 免责声明」列有各运行时仓库的可点击跳转。各运行时的 `LICENSE` 保留在 `vendor/` 对应目录。

## 汉化启动文件自动识别

汉化版常见的 `euphoria_sc.exe`、`SaDisticBlooD_chs.exe` 这类汉化 EXE
只要和原版 EXE 放在同一个游戏目录里，启动时就会自动识别并优先加载，
不需要手动切换「启动 EXE」。识别标记包括 `_chs` / `_sc` / `_cht` / `_tc` /
`_cn` / `_zh-cn` 等后缀以及文件名里的「汉化 / 中文 / 简体 / 繁体」；
安装、卸载、配置类 EXE 不会被误选。EGLS 读取汉化 EXE 内嵌的启动配置，
AliceSoft 优先找汉化 `.ain`，YU-RIS / BGI 在文本编码为自动时按
GBK（繁体为 Big5）加载。在游戏详情页手动选过启动 EXE 时以手动选择为准。

- 客户端源码：<https://github.com/virginiauleec39/AaIi>
- 用户群组：<https://t.me/aaiigame>
- 更新清单：仓库根目录 `update.json`（应用内自动检查更新）

## 构建

只面向 Android（ARM64），原生库已预编译在 `vendor/egls/android/arm64-v8a/`，构建 APK 只需要 JDK 17 + Android SDK：

```sh
cd apps/android-compose
./gradlew :app:assembleRelease
```

需要 `platforms;android-37.2` 与 `build-tools;37.0.0`。产物位于
`apps/android-compose/app/build/outputs/apk/release/app-release.apk`。

GitHub Actions 工作流 `.github/workflows/build-release.yml` 会在推送到 `main`、推送 `v*` 标签或手动触发时
自动构建并发布 GitHub Release（APK + sha256）。配置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEY_ALIAS`、
`ANDROID_STORE_PASSWORD`、`ANDROID_KEY_PASSWORD` 四个 Secret 可使用持久签名，未配置时自动生成临时签名。

## 目录

- `apps/android-compose/`：Jetpack Compose 界面（`:app` + Liquid Glass `:backdrop`）
- `apps/android/`：Android Java 层（游戏库、导入、Activity）
- `apps/launcher/`：原生入口（编译进 `libmain.so`）
- `native/`：启动逻辑、Cotopha 移植、Android 平台适配、Win64x / Codes32 / WineDvlo、E-mote
- `vendor/`：各运行时库与资源（含预编译 `vendor/egls/`）
- `EntisGLS/`：EntisGLS SDK 输入（配合 [EntisGLS-SDL3](https://github.com/nL6DHZc3RhMnC/EntisGLS-SDL3) 运行时）
