//! 文本替换：加载翻译表（原文=译文，每行一条），运行时替换显示文本。

use std::collections::HashMap;

pub struct Translator {
    map: HashMap<String, String>,
}

impl Translator {
    pub fn from_text(text: &str) -> Self {
        let mut map = HashMap::new();
        for line in text.lines() {
            if let Some((src, dst)) = line.split_once('=') {
                map.insert(src.trim().to_string(), dst.trim().to_string());
            }
        }
        Self { map }
    }

    pub fn translate(&self, s: &str) -> String {
        self.map.get(s).cloned().unwrap_or_else(|| s.to_string())
    }

    pub fn len(&self) -> usize {
        self.map.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replaces() {
        let t = Translator::from_text("こんにちは=你好\n");
        assert_eq!(t.translate("こんにちは"), "你好");
        assert_eq!(t.translate("未翻"), "未翻");
    }
}
