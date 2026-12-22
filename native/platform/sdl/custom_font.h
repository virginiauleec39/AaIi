#pragma once
#include <string>
#include <vector>
#include "platform/sdl/opentype_font.h"

namespace study::platform::sdl {

/*
 * 自定义字体（EGLS 1.3）
 * ---------------------
 * 用户在「设置 → 自定义字体」里导入一个 TTF/OTF/TTC/OTC 字体，启动器把它复制到
 * 应用私有目录并通过 `--user-font <path>` 传给原生运行时。这里做两件事：
 *
 *  1. 用 RegisterOpenTypeFont 把字体按它真实的 family 注册进字体库；
 *  2. 把引擎里"按 Windows 字体名选字"的那些名字（ＭＳ ゴシック / Default /
 *     MsgFont 等）换成一个**回退链**：先问用户字体，用户字体没有这个字形
 *     （返回失败）时才回落到原来的字体。这样自定义字体只负责"换成我喜欢的样子"，
 *     缺字仍由原来的 CJK 字体兜底，不会出现方框或崩溃。
 *
 * 返回值只用于日志与启动日志展示；失败不会终止游戏（字体是外观层面的设置）。
 */
struct UserFontResult {
    bool loaded = false;
    std::wstring family;      // 字体文件里真实的 family（用于日志）
    int overriddenFaces = 0;  // 成功替换掉的字体名数量
    std::wstring error;       // 失败原因（UTF-16，便于直接写日志）
};

// path 支持 SDK 的 assets:// / storage:// 前缀，也支持普通绝对路径。
UserFontResult ApplyUserFont(const std::wstring& path, const OpenTypeFileOpener& opener = {});

} // namespace study::platform::sdl
