# CMVS / CVNS 运行时来源

- 上游源码：https://github.com/virginiauleec39/cmvs-rs （fork 自 Shizuku-in/cmvs-rs，MIT OR Apache-2.0，见 LICENSE-MIT / LICENSE-APACHE）
- Android 修复分支：`aaii`（FUSE/ENOSYS 下存档目录锁降级为 no-op 并回退到私有存档目录）
- 本地改动副本：`native/extra_hosts/cmvs/cmvs_jni.cpp`（构建时链接本目录 `android/arm64-v8a/libcmvs_host.so`）
