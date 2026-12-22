# EGLS 运行时（Android ARM64）

- `vendor/egls/android/arm64-v8a/libmain.so`：SDL3 + EntisGLS 启动入口（源码：`native/`、`apps/launcher/`）。
- `vendor/egls/android/arm64-v8a/libSDL3.so`：SDL3 3.4.16（zlib 许可，见 `vendor/sdl3/LICENSE.txt`）。
- `vendor/egls/android/arm64-v8a/libc++_shared.so`：NDK 27.2 的 libc++ 共享库。

EntisGLS SDK 本体采用《EntisGLS4 ライブラリ使用許諾書》，非开源，原始 SDK 位于 `EntisGLS/`。
