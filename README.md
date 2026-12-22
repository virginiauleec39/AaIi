# EntisGLS Launcher

基于 SDL3 的通用 EntisGLS 启动器，当前接入的是传统 Cotopha `ECSContext` / 对象 CSX 运行时。
优先维护 Android ARM64 与 macOS；公共平台接口兼顾 iOS、Linux、Windows。
StudySteady 是兼容性样例，所需补丁独立放在 `native/compatibility/games/compatibility_profiles.cpp` 与
`assets/compatibility/`，普通游戏不会继承它的脚本入口、资源包清单、字体或 PSB 解密参数。

SDK 输入为 `EntisGLS/`，其中 `Cotopha/` 和 `EntisGLS3/` 提供引擎源码；适配在项目代码或构建时生成的副本中完成。
**构建不需要 `StudySteadyR18/`，安装包不包含商业游戏脚本或资源包。**
构建过程不修改原 SDK、游戏目录；已单独获取并附许可的 Noto 字体是可选兼容资源。

## 开源与运行时仓库

- **客户端源码**：[virginiauleec39/EGLS](https://github.com/virginiauleec39/EGLS)（本仓库）。应用内「设置 → 关于 → 免责声明」同样提供下方运行时仓库的可点击跳转。
- **用户群组**：[t.me/aaiigame](https://t.me/aaiigame)
- **免责声明**：本应用只提供本地运行环境与兼容层，不包含任何游戏本体；游戏版权归原厂商所有，各运行时遵循其原始许可证，使用本应用的风险由用户自行承担。

| 运行时 | 引擎 | 源码仓库 | 许可证 |
| --- | --- | --- | --- |
| AliceSoft 运行环境 | System 1–3 / 3.5–3.9 / 4.x | [virginiauleec39/AliceHub](https://github.com/virginiauleec39/AliceHub) | GPL-2.0 |
| YU-RIS | YU-RIS | [virginiauleec39/yuris-kernel](https://github.com/virginiauleec39/yuris-kernel) | GPL-3.0-or-later |
| SystemNNN | SystemNNN | [virginiauleec39/SystemNNN-Emberfall](https://github.com/virginiauleec39/SystemNNN-Emberfall) | GPL-2.0-only |
| Ethornell / BGI | Ethornell（BGI） | [virginiauleec39/openbgi](https://github.com/virginiauleec39/openbgi) | GPL-2.0 |
| CMVS / CVNS | CMVS | [virginiauleec39/cmvs-rs](https://github.com/virginiauleec39/cmvs-rs) | MIT OR Apache-2.0 |
| EGLS / EntisGLS | EntisGLS | 非开源；适用原《EntisGLS4 ライブラリ使用許諾書》 | 专有 |

各运行时的原始 `LICENSE` 均保留在 `vendor/` 对应目录；Android 端针对运行时的本地补丁位于 `native/extra_hosts/`，其中 BGI 与 CMVS 的补丁同时推到对应仓库的 `aaii` 分支。

## Android 2.x：EGLS / WineDvlo 命名

- **EGLS**：Android 启动器（Jetpack Compose + Liquid Glass，包名 `jp.dvlo.gels`，见 `apps/android-compose/`）。
- **Win64x**：自研虚拟 Windows DLL 运行时与 Win64x API 实现层（旧称 DvloDLL）（`native/compatibility/sdk/legacy/win32_dll_runtime.*`、`native/runtime/cotopha_port/legacy_win32_modules.*`）。
- **Codes32**：自研 Windows 注册表（`native/compatibility/sdk/legacy/codes32.*`、`native/runtime/cotopha_port/codes32_exports.*`）。
- **WineDvlo**：Win64x + Codes32 的结合体，原生使用（`native/winedvlo/winedvlo.*`，编译进 `libmain.so`，启动时由 `apps/launcher/main.cpp` 调用 `study::winedvlo::Initialize`）。

### AaIi 1.0.0（构建号 1）

- **更名为 AaIi**：应用名 AaIi，包名 `com.aaii.launcher`（与旧包名 `jp.dvlo.gels` 是两个独立应用）；EGLS 运行时（EntisGLS 引擎）。
- **运行时自动识别**：运行时默认「自动」：目录里有 `cotopha.xml` / `entis-launcher.xml` / `.noa` / `.csx` 走 EGLS；有 `.ain` / `.ald` / `System*.ini` 等 AliceSoft 标记走 AliceSoft 运行环境（引擎再自动分为 System 1–3 / 3.5–3.9 / 4.x）；可在「引擎设置 → 运行时」手动指定。导入目录时也接受 AliceSoft 游戏目录。
- **AliceSoft 运行环境支持 SAF 目录（不复制游戏）**：系统文件夹选择器加入的目录都是 SAF 树。AliceSoft 游戏始终在原目录运行：授予「所有文件访问」（设置 → 存储与权限）后，把目录直接映射为原路径读取；未授权时启动会弹窗引导授权，不会把游戏复制到应用目录。引擎资源（System 4.x 着色器、字体、MIDI 数据）随应用打包在 `assets/`（来自 AliceHub 发行版）。
- **修复「编辑游戏」「移出游戏」**：长按菜单中的两个对话框此前没有被渲染，现已恢复。

### EGLS 1.0.0（构建号 1）

- **版本号统一为 1.0.0**（`versionName 1.0.0` / `versionCode 1`，设置页与 `EglsPrefs.VERSION` 同步）。
- **更新系统**：仓库根目录的 `update.json` 记录版本号、versionCode 与更新内容，并推送到 GitHub（`virginiauleec39/EGLS`）；应用启动时自动拉取并与本机 versionCode 比较，有新版本弹出更新内容对话框；「设置 → 更新 → 检查更新」可手动检查。
- **双运行时**：启动器现在同时内置两套运行时，按游戏在「引擎设置 → 运行时」中切换：
  - **EGLS**：SDL3 + EntisGLS 运行时（原逻辑不变）。
  - **AliceSoft 运行环境**：来自 AliceHub（GPL v2，`vendor/alicehub/`）的 SDL2 运行时与三个引擎 `libsystem3.so`（System 1–3）、`libxsystem35.so`（System 3.5–3.9）、`libxsystem4.so`（System 4.x），新增 `AliceSoftActivity`；引擎数据（`shaders/`、`fonts/`、`mda/`，来自 AliceHub 发行版 APK 的 `assets/`，放在 `vendor/alicehub/assets/`）随应用打包；引擎默认按游戏目录自动识别，也可在设置中强制指定；存档位于应用存储 `alicehub/saves/<id>`，自定义字体同时生效，启动日志写入「启动日志」。
- **SDL3 Java 引导换包名**：`org.libsdl.app` 让位给 AliceHub 的 SDL2 fork（`libSDL2.so` 的 JNI_OnLoad 硬编码该类名）；自建 SDL3 的 Java 层与 `SDL_android.c` 改为 `io.entisgls.sdl3`。

### EGLS 1.3.0（构建号 22）

- **修复点击文字空指针闪退（`SGLSpriteMessage::OnLButtonDown` → `SHeapMemory::Reallocate` 空指针）**：`HitTestLinkInfo` 没有点中链接时返回 NULL，若当前也没有焦点链接（`m_pFocusLink` 同样是 NULL），`if (m_pFocusLink == pHitLink)` 会误判为真，接着解引用 `pHitLink->m_status` 直接 SIGSEGV。现在 `OnLButtonDown` / `OnLButtonUp` 都先要求 `pHitLink != NULL`，点普通文字不再崩溃。
- **DvloDLL 更名 Win64x**：自研虚拟 Windows DLL 运行时及「Win32 API」统一改称 **Win64x** / **Win64x API**（日志标签、导出注册函数 `Win64xRegisterExports`、注释与文档同步更新；WineDvlo 仍是 Win64x + Codes32 的结合体）。
- **自定义字体**：EGLS「设置 → 字体 → 自定义字体」可从系统文件选择器导入 TTF / OTF / TTC / OTC（复制到应用私有目录并做文件头校验，上限 64 MB），启动游戏时以 `--user-font` 传入；原生侧把字体注册进引擎字体库，并对消息文字常用的字体名（`MsgFont`、`ＭＳ ゴシック`、`Default` 等及其 `@` 竖排变体）建立回退链——优先用户字体，缺失字形自动回落到原 CJK 字体，不会出现缺字方框。「移除自定义字体」恢复默认。

### EGLS 1.2.2（构建号 21）

- **修复 1.2.1 的启动 SIGSEGV（`SSystem::SHeapMemory::Reallocate` 空指针）**：1.2.1 的 Win64x「缺导出占位」把 `GetProcAddress(hModule, "ECS_PLUGIN_ENTRYPOINT")` 也当成缺失的 Win64x API，返回了一个脚本 ABI 的占位函数；插件加载器 `ECSEnvironment::AddModule` 把它当原生函数指针 `entryPoint()` 调用（ABI 不符），随后在引擎堆/字符串代码里空指针崩溃。现在 `GetProcAddress` 对 `ECS_*` 插件符号直接返回 NULL（不兜底、不记入 missing），占位解析器只给「脚本调用的 Win64x API」发放占位函数（排除 `*PLUGIN*`、`GetPluginEntry`、`@`修饰名、`ecs_*`/`esl_*`/`s3dscene*` 等引擎符号以及少数被原生 ABI 直接调用的 API）；`AddModule` 对虚拟 Win32 模块直接跳过插件入口点查询。
- **界面彻底去掉蓝色**：调色板改为纯中性灰阶（深色 `#0C0C0E`，浅色 `#F6F6F8`，上下底色相同；气泡改为纯白/浅灰），强调色、导航栏选中色、滑块填充、FAB 图标对比色、对话框遮罩、系统窗口背景色一并不再使用蓝色；仍然没有任何渐变。

### EGLS 1.2.1（构建号 20）

- **修复每次启动都失败/闪退**：Android 启动器（GameActivity）会给原生运行时传 `--log-file <files/logs/last-run.log>` 来写「启动日志」，但 `apps/launcher/main.cpp` 没有这个分支，参数被当成未知参数，原生进程以退出码 2 立刻结束——这就是 1.1.x/1.2.0 每次启动都失败的直接原因。现已识别 `--log-file` 并调用 `SetEngineLogFilePath`（设置 →「启动日志」从此真正有内容），且未知参数只记警告、不再终止进程。
- **Win64x 缺导出兜底**：脚本请求未实现的 Win64x 导出时不再抛「関数が見つかりません」终止，而是分到一个占位实现（日志 `Win64x 未实现 dll!name … 占位返回 0`），启动不再因此中断。
- **Codes32 自愈**：启动加载时若文件损坏/解析为空，自动备份为 `.reg.bad` 并重建默认值；每次启动补齐缺失的系统默认键值（不覆盖用户已有值）；自动注册后做读回校验并写入日志 `readback=ok/FAILED`、`defaults repaired=N`。

### EGLS 1.2.0（构建号 19）

- **Codes32 完善**：修正 advapi32 `Reg*` 导出全部参数下标（脚本全局原生函数的实参从 0 开始，上一版多写了 1，导致每次调用都返回 `ERROR_INVALID_PARAMETER`）；补全 `RegGetValue`、`RegDeleteTree`、`RegSetKeyValue`、`RegDeleteKeyValue`、`RegQueryValue`/`RegSetValue`、`RegCreateKey`、`RegEnumKey`、`RegDeleteKeyEx` 及 A/W 变体；`.reg` 导入支持逗号分隔的 `hex:`/`hex(2)`/`hex(7)`/`hex(4)`/`hex(b)` 数据；注册表存储会自动创建所在目录。同时修正 kernel32/user32 导出的参数下标（SetLastError/Sleep/MulDiv/lstrlenW/ShowCursor）。
- **启动自动注册表**：每次启动游戏前，`Codes32AutoRegister` 把路径类键值（Shell Folders、Environment、ProgramFilesDir、`HKLM\SOFTWARE\EGLS`）写成真实目录，并自动导入游戏目录里的 `*.reg` 文件。
- **手动注册表**：EGLS「设置 → Codes32 注册表 → 手动注册表」可浏览/搜索键、增删键值、改值（REG_SZ / REG_EXPAND_SZ / REG_DWORD / REG_QWORD / REG_BINARY）、粘贴导入 Windows `.reg` 合并、重置为默认，保存后下次启动生效。
- **删除渐变色**：背景改为纯色（保留上升气泡粒子）、进度条与 FAB 改为纯色强调色，界面不再使用任何渐变。

## 使用

开发版 **0.3.1（构建号 5）**：

- Android：`artifacts/entisgls-launcher-arm64-dev.apk`。从系统目录选择器添加游戏目录，
  持久保留该目录的读写授权，直接访问原目录，不复制整份资源。支持多个游戏目录。
  包名为 `io.entisgls.launcher`，沿用现有开发签名。
  它与旧包名 `io.studysteady.port` 属于两个独立应用，可以共存；旧应用的数据仍在旧应用中，
  不会自动迁移。新应用需重新选择游戏目录，旧包名应用中的存档需另行导出、迁移。
- macOS：`artifacts/entisgls-launcher/macos-x86_64/EntisGLSLauncher.zip` 或
  `artifacts/entisgls-launcher/macos-arm64/EntisGLSLauncher.zip`。
  解压打开 `EntisGLSLauncher.app`，在游戏列表中选择或添加目录。直接读取资源，不复制游戏。
  ZIP 使用本地 ad-hoc 签名，未进行 Developer ID 公证；最低 macOS 11.0。

识别顺序为显式配置、`entis-launcher.xml`、`cotopha.xml`、原游戏 EXE（含附带的内嵌 EXE）的 `IDR_COTOMI` 资源。没有可提取配置时，会验证 `script.noa` 中的 `script.csx`，尝试使用通用配置启动；归档顺序、字体及显示设置的推断范围见[启动配置说明](docs/launcher-configuration.md)。
EXE 只用于提取配置，不执行其中的 Windows 代码。多个候选不自动猜测。
只有命中已知完整脚本包指纹时，旧版 StudySteady 的 NOA-only 导入可使用独立启动模板；
加密 E-mote 资源仍需补充原版驱动 DLL 或在游戏设置中提供参数。

配置字段、路径、字体和存档规则见 [启动配置说明](docs/launcher-configuration.md)。
PSB 解密参数不按游戏内置：从用户设置、XML 或原版 E-mote DLL 获取，并使用实际 PSB 验证。
Android 可在游戏列表补充驱动文件；Mac 提供 PSB settings。自动缓存与手动设置均在应用数据目录，
不会写入原游戏文件。详情见 [PSB 参数发现与验证](docs/research/psb-key-discovery.md)。

存档统一使用当前游戏目录中的 `savedata`，即 `$(CURRENT)\savedata`，目录不存在时自动创建。
游戏目录必须可写；Android 通过所选目录的授权完成读写。已有 `savedata` 直接沿用，
不查找或迁移老版本应用内部的存档。
PSB 参数、缓存等启动器设置仍在应用数据目录，游戏 ID 不会因这次存档路径调整而改变。

## 兼容范围

这不是对全部 EntisGLS 游戏兼容的承诺。已接入的传统 CSX、NOA、ERI/MEI/MIO/BMF、
PSB/TJS/E-mote 路径仍受具体脚本版本、原生类和插件覆盖范围限制。
Sakura2/Loquaty 脚本入口、Windows DLL 插件及其他未适配接口不能直接运行。
配置不受支持时会报告原因；请提供其他游戏样本逐一验证。

macOS Intel 可执行本地运行验证；Apple Silicon 当前做交叉构建和包验证。
Android 的直接目录访问仍需真机复测。iOS 已通过设备包编译和包结构检查；游戏运行仍待验证。
Linux 桌面版（x86_64 / arm64）已停止后续开发；Windows 尚未验证。
SDL 负责窗口、输入、音频、路径与同步；渲染继续使用 SDK 的 OpenGL/GLES。

## 项目布局

- `EntisGLS/`、`vendor/`：原始 SDK 与第三方输入。
- `native/`：共享启动逻辑、`runtime/cotopha_port/` 移植代码、文件接口、平台适配及 E-mote 扩展。
- `apps/`：公共入口和 Android、iOS、macOS 应用外壳。
- `tests/`、`tools/`：按用途组织测试、诊断、构建及 SDK 生成工具。
- `docs/architecture/`、`docs/development/`、`docs/research/`：架构、开发说明与历史研究。

目录职责和依赖边界见 [源码布局](docs/architecture/source-layout.md)。
传统运行时诊断探针默认不编入发布应用；需要时启用 `ENTISGLS_BUILD_DIAGNOSTICS=ON`。

## 构建

GitHub Actions 的 `Build and release` 统一构建 Android ARM64、macOS Intel、Apple Silicon 和 iOS ARM64 未签名 IPA。
推送 `main` 后该工作流的构建和检查通过，会自动发布开发版 GitHub Release；
推送 `v*` 标签会发布对应版本。下载文件包含 APK、两种架构的 Mac ZIP、未签名 IPA、校验值和测试报告。
首次运行需配置持久的 Android 签名 Secrets；配置与触发规则见
[GitHub Actions 说明](docs/development/github-actions.md)。构建不需要提供游戏资源。

Actions 跨运行保留编译缓存和依赖下载缓存。编译缓存按平台、架构、Clang/Xcode/SDK 区分，
每次仍执行依赖校验、测试与打包；命中统计随 Actions 诊断报告提供。

iOS 为实验支持，设备包与其他平台一起自动构建和发布；发布工作流验证设备编译及未签名包结构。
模拟器构建、游戏库启动和 GLES 截图检查移至独立的 [iOS Simulator diagnostics](.github/workflows/ios-simulator.yml)，
仅通过 `workflow_dispatch` 手动触发，日志与截图保存在 Actions artifacts，不发布 Release，也不阻塞设备包发布。
安装到真机前需要在本地使用自己的 Apple 账号签名。
构建、文件导入和签名限制见 [iOS 说明](docs/development/ios-build.md)。

```sh
python3 tools/sdk/setup_android.py
python3 tools/sdk/setup_sdl3.py
python3 tools/sdk/setup_sdl_fonts.py --freetype-only
python3 tools/build/build_sdl_android.py
python3 tools/build/build_sdl_desktop.py --arch x86_64
python3 tools/build/build_sdl_desktop.py --arch arm64
```

固定依赖包括 SDL3 3.4.16 和 FreeType 2.14.3。默认 CMake 构建通用启动器：

```sh
cmake -S . -B build/launcher -DENTISGLS_LAUNCHER=ON -DCMAKE_BUILD_TYPE=Release
cmake --build build/launcher --target studysteady_sdl --parallel 6
```

内部目标名和 `STUDYSTEADY_SDL3` 宏暂保留用于旧工具链兼容；应用名称、配置与启动行为已通用化。
工具读取 `.android-tools/build-host.json`，可用 `ENTISGLS_CMAKE` 覆盖 CMake 路径。
`--freetype-only` 不读取游戏目录或要求兼容字库。Android 打包可用 `--without-bundled-fonts`。
历史 JNI 构建 `tools/build/build_android.py` 显式关闭通用启动器，旧 APK 和历史记录保留。

复查输入可运行 `python3 tools/ci/verify_sdl_inputs.py` 与
`python3 tools/sdk/setup_sdl_fonts.py --verify --freetype-only`。
测试与产物记录见 [通用启动器改造](docs/research/generic-launcher.md)，
早期过程见 [SDL3 迁移](docs/research/sdl3-migration.md)、[繁中修复](docs/research/sdl3-zhtw-fix.md)。

## 运行时一览（AaIi 1.0.0，Android）

| 运行时 | 来源 | 自动识别标记 | 说明 |
| --- | --- | --- | --- |
| EGLS | EntisGLS 引擎 + SDL3 | `cotopha.xml` / `entis-launcher.xml` / `.noa` / `.csx` / 仅 EXE | HUD、帧率限制、日志显示等设置 |
| AliceSoft | AliceHub（GPL v2）：`system3` / `xsystem35` / `xsystem4` | `.ain` / `.ald` / `system39.*` / `adisk.dat` 等 | 在游戏原目录运行，不复制 |
| YU-RIS | yuris-kernel v0.6.2：`libyu_host_android.so`（GPL-3.0-or-later） | `*.ypf` / `pac/*.ypf` / `ysbin` | 软渲染 / wgpu 双后端；引擎设置收录 yuris-kernel 的设置项（文本编码、存档压缩、视频解码、兼容模式、3D 缩放、字体锁定、缺字回退、状态浮层、版本名角标、调试日志、预取、快照延迟、双线性缩放、VM 归因、资产计时、tick 分段、CG 计时等） |
| SystemNNN | SystemNNN-Emberfall 0.9.1：`libsystemnnn.so` + 内置播放器（GPL-2.0-only） | `spt/sys.spt` | 引擎设置：全屏显示、帧率限制、阅读字号、EXE 解析器、调试模式 |

Linux 桌面版（x64 / arm64）已停止后续开发，不再随本仓库更新。
