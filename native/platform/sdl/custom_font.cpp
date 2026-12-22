#include "platform/sdl/custom_font.h"
#include "platform/sdl/game_font_aliases.h"
#include "platform/log.h"
#include <sakuragl/sakuragl.h>
#include <sakuragl/sgl2d/sgl_font.h>
#include <memory>
#include <vector>

namespace study::platform::sdl {
namespace {
using namespace SakuraGL;

// 字体库是 SDK 的全局表，读它要拿 SDK 自己的锁（与 game_font_aliases.cpp 一致）。
struct StockLock {
    StockLock() { SSystem::QuickLock(); }
    ~StockLock() { SSystem::QuickUnlock(); }
};

class FontStockAccess : public SGLFont {
public:
    static SGLFontObject* Find(const wchar_t* name) {
        return m_pFontStock ? m_pFontStock->GetAs(name) : nullptr;
    }
};

/*
 * 回退链字体：先问用户导入的字体，字形存在就用它；不存在（GetMetrics 返回失败）
 * 再回落到替换前的字体。于是换成自定义字体后，自定义字体里没有的字符依然能靠
 * 原来的 CJK 字体显示，不会出现空方框。
 */
class UserFontFallback final : public SGLFontObject {
public:
    UserFontFallback(SGLFontObject* user, SGLFontObject* base, std::wstring userFamily)
        : user_(user), base_(base), userFamily_(std::move(userFamily)) {}

    SGLFontObject* NewFont(const SGLFontStyle& style) override {
        auto result = std::make_unique<UserFontFallback>(user_.GetReference(), base_.GetReference(), userFamily_);
        if (result->SetStyle(style) != sglErrSuccess) return nullptr;
        return result.release();
    }

    SGLError SetStyle(const SGLFontStyle& style) override {
        userFont_.reset();
        baseFont_.reset();
        // SDK 的 BMF 光栅化按 nSize 缩放，0 号字没有任何字形，直接判失败。
        if (style.nSize == 0) return sglErrInvalidParam;
        // 用户字体按它自己的 family 建实例（OpenTypeFont 要求 face == family）；
        // 原字体拿到的是调用方原本要的名字（别名/位图字体自己会处理）。
        SGLFontStyle userStyle(style);
        userStyle.pszFace = userFamily_.c_str();
        if (auto* user = user_.GetReference()) {
            std::unique_ptr<SGLFontObject> next(user->NewFont(userStyle));
            if (next && next->SetStyle(userStyle) == sglErrSuccess) userFont_ = std::move(next);
        }
        if (auto* base = base_.GetReference()) {
            std::unique_ptr<SGLFontObject> next(base->NewFont(style));
            if (next && next->SetStyle(style) == sglErrSuccess) baseFont_ = std::move(next);
        }
        // 两条链都建不起来才算失败（用户字体加载成功时至少有一条）。
        return (userFont_ || baseFont_) ? sglErrSuccess : sglErrFailed;
    }

    SGLError GetMetrics(uint8_t* rasterized, size_t bytes,
                        SGLFontMetrics& metrics, uint32_t character) override {
        if (userFont_) {
            SGLFontMetrics probe{};
            if (userFont_->GetMetrics(nullptr, 0, probe, character) == sglErrSuccess)
                return userFont_->GetMetrics(rasterized, bytes, metrics, character);
        }
        if (baseFont_) return baseFont_->GetMetrics(rasterized, bytes, metrics, character);
        return sglErrFailed;
    }

private:
    // SSmartReference 是 SDK 的非拥有、失效即空的引用：字体库重建时不会悬空。
    SSystem::SSmartReference<SGLFontObject> user_;
    SSystem::SSmartReference<SGLFontObject> base_;
    std::wstring userFamily_;
    std::unique_ptr<SGLFontObject> userFont_;
    std::unique_ptr<SGLFontObject> baseFont_;
};

// 需要被自定义字体接管的字体名：老 Cotopha 脚本按 Windows 字体名选字，
// 外加 MsgFont / Default（消息框与默认字体）。竖排 @ 变体一起处理。
const std::vector<std::wstring>& OverridableFaces() {
    static const auto faces = [] {
        std::vector<std::wstring> list;
        static const wchar_t* const names[] = {
            L"ＭＳ ゴシック", L"ＭＳ 明朝", L"ＭＳ Ｐゴシック", L"ＭＳ Ｐ明朝",
            L"ＭＳ ゴシック体", L"メイリオ", L"游ゴシック", L"游明朝", L"ＭＥＩＲＹＯ",
            L"MS Gothic", L"MS Mincho", L"MS PGothic", L"MS PMincho",
            L"Meiryo", L"Yu Gothic", L"Yu Mincho", L"Gothic", L"Mincho",
            L"Default", L"MsgFont",
        };
        for (const auto* name : names) {
            list.emplace_back(name);
            list.emplace_back(std::wstring(L"@") + name);
        }
        return list;
    }();
    return faces;
}

std::string Narrow(const std::wstring& text) {
    std::string out;
    for (const wchar_t ch : text) out += (ch > 0 && ch < 0x80) ? static_cast<char>(ch) : '?';
    return out;
}

} // namespace

UserFontResult ApplyUserFont(const std::wstring& path, const OpenTypeFileOpener& opener) {
    UserFontResult result;
    if (path.empty()) {
        result.error = L"字体路径为空";
        return result;
    }
    const auto registered = RegisterOpenTypeFont(path, {}, opener);
    if (!registered.loaded) {
        result.error = L"字体加载失败：" + std::wstring(registered.error.begin(), registered.error.end());
        LogPrint(LogPriority::Error, "Win64x", "自定义字体加载失败: %ls: %s",
                 path.c_str(), registered.error.c_str());
        return result;
    }
    result.loaded = true;
    result.family = registered.family;
    {
        StockLock lock;
        SGLFontObject* generator = FontStockAccess::Find(registered.registeredName.c_str());
        if (generator == nullptr) generator = FontStockAccess::Find(registered.family.c_str());
        if (generator == nullptr) {
            result.error = L"字体已注册但字体库里找不到它";
            LogPrint(LogPriority::Warn, "Win64x", "自定义字体已注册但字体库找不到: %ls", registered.family.c_str());
            return result;
        }
        for (const auto& face : OverridableFaces()) {
            SGLFontObject* existing = FontStockAccess::Find(face.c_str());
            if (existing == nullptr || existing == generator) continue;
            auto* replacement = new UserFontFallback(generator, existing, registered.family);
            SGLFont::RegisterStockFont(face.c_str(), replacement);
            ++result.overriddenFaces;
        }
    }
    LogPrint(LogPriority::Info, "Win64x",
             "自定义字体已生效: %ls (family=%ls, 接管 %d 个字体名，缺失字形回落到原字体)",
             path.c_str(), result.family.c_str(), result.overriddenFaces);
    return result;
}

} // namespace study::platform::sdl
