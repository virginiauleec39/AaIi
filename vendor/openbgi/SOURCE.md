# Ethornell / BGI 运行时来源

- 上游源码：https://github.com/virginiauleec39/openbgi （fork 自 Cytlan/openbgi，GPL-2.0，见 LICENSE）
- Android 修复分支：`aaii`（逐字符串文本编码嗅探 Shift-JIS/GBK/UTF-8 等）
- 本地改动副本：`native/extra_hosts/openbgi/openbgi_jni.cpp`（构建时链接本目录 `android/arm64-v8a/libopenbgi_host.so`）
