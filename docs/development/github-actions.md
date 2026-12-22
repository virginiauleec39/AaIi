# GitHub Actions 自动构建与 Release

工作流：`.github/workflows/build-release.yml`（`Build and Release`）。

- 触发：推送到 `main`、推送 `v*` 标签、手动 `workflow_dispatch`。
- 内容：Ubuntu + JDK 17 + Android SDK（`platforms;android-37.2`、`build-tools;37.0.0`），
  在 `apps/android-compose/` 执行 `./gradlew :app:assembleRelease`。
- 签名：配置仓库 Secret `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEY_ALIAS`、
  `ANDROID_STORE_PASSWORD`、`ANDROID_KEY_PASSWORD` 时使用持久签名；未配置时自动生成临时签名。
- 发布：构建成功后自动创建/更新 GitHub Release，附带 `AaIi-<version>.apk` 与 `.sha256`。

本地构建：

```sh
cd apps/android-compose
./gradlew :app:assembleRelease
```
