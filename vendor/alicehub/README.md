# AliceHub runtime (AliceSoft environment)

Binaries under `libs/arm64-v8a/` come from the official AliceHub release
`ed4bf1d` (`AliceHub-ed4bf1d-arm64-v8a.apk`), copied verbatim:

- `libSDL2.so` (SDL 2.30.9 fork with `nativeSetenv`)
- `libsystem3.so` (System 1–3)
- `libxsystem35.so` (System 3.5–3.9)
- `libxsystem4.so` (System 4.x)

The SDL2 Java bootstrap in `apps/android/java/org/libsdl/app/` is copied from
`project/app/src/main/java/org/libsdl/app/` of the same AliceHub source tree.
EGLS's own SDL3 bootstrap was moved to `io.entisgls.sdl3` so both SDL versions
can live in one APK.

Upstream: https://github.com/TomorrowX6/AliceHub (GPL v2, see `LICENSE`).
