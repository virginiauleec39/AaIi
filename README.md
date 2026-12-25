# AaIi

Android 多引擎 Galgame 运行环境（ARM64）。点游戏直接进游戏，不显示运行时首页。

## 引擎

| 引擎 | 识别标记 |
| --- | --- |
| EntisGLS | `cotopha.xml` / `.noa` / `.csx` |
| AliceSoft | `.ain` / `.ald` |
| YU-RIS | `*.ypf` |
| SystemNNN | `spt/sys.spt` |
| Ethornell / BGI | `system.arc` |
| CMVS | `start.ps3` / `script.cpz` |
| Kirikiri Z (krkr2) | `*.xp3` / `startup.tjs`（自带运行时） |

## 功能

- 汉化自动识别：汉化 EXE（`_chs` / `_sc` 等，带版本号也行）、`init2/`、汉化数据文件自动加载
- 内置补丁系统：补丁放 AaIi-patch 仓库，启动自动下载，用户不用自己弄
- AI：导航栏中间，聊天启动游戏、获取 log，支持 Markdown，可添加 AI 供应商，工作区授权产出文件
- 存档导入 + WebDAV 同步
- 应用内更新（支持镜像）/ GitHub 更新
- 意见反馈：GitHub Issue；QQ 群 1057709529

## 构建

JDK 17 + Android SDK：

```sh
cd apps/android-compose
./gradlew :app:assembleRelease
```

推送 main / v* 标签自动构建发布 Release。配置 ANDROID_* 4 个 Secret 使用固定签名。

## 说明

AaIi 只提供本地运行环境，不包含任何游戏本体或汉化补丁。请只运行你合法拥有的游戏，支持正版。
