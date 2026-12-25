//! 汉化文件自动识别（自研）。

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    Simplified,
    Traditional,
    Generic,
}

#[derive(Clone, Debug)]
pub struct PatchInfo {
    pub file: String,
    pub kind: Kind,
    pub version: Vec<u32>,
    pub encoding: &'static str,
}

const MARKERS: &[(&str, Kind)] = &[
    ("chs", Kind::Simplified),
    ("cht", Kind::Traditional),
    ("gbk", Kind::Simplified),
    ("gb2312", Kind::Simplified),
    ("big5", Kind::Traditional),
    ("zhs", Kind::Simplified),
    ("zht", Kind::Traditional),
    ("zh-cn", Kind::Simplified),
    ("zh-tw", Kind::Traditional),
    ("chinese", Kind::Generic),
    ("汉化", Kind::Generic),
    ("简体", Kind::Simplified),
    ("简中", Kind::Simplified),
    ("繁体", Kind::Traditional),
    ("繁中", Kind::Traditional),
    ("中文", Kind::Generic),
];

const PATCH_EXTS: &[&str] = &[
    ".exe", ".ain", ".pack", ".noa", ".arc", ".ypf", ".dat", ".cpz", ".ald", ".fxf", ".xtx",
    ".xp3", ".dll",
];

const PATCH_DIRS: &[&str] = &[
    "init2", "patch", "patches", "chs", "cht", "cn", "zh", "zh-cn", "zh-tw", "汉化", "汉化补丁",
    "中文补丁", "简体", "繁体",
];

fn version_after(s: &str) -> Vec<u32> {
    let mut out = Vec::new();
    let mut cur = String::new();
    for c in s.chars() {
        if c.is_ascii_digit() {
            cur.push(c);
        } else if !cur.is_empty() {
            out.push(cur.parse().unwrap_or(0));
            cur.clear();
            if c != '.' && c != '_' && c != '-' {
                break;
            }
        }
    }
    if !cur.is_empty() {
        out.push(cur.parse().unwrap_or(0));
    }
    out
}

/// 分析单个文件名是否为汉化文件。
pub fn analyze(name: &str) -> Option<PatchInfo> {
    let lower = name.to_lowercase();
    let stem = lower.rsplit('/').next().unwrap_or(&lower);
    if !PATCH_EXTS.iter().any(|e| stem.ends_with(e)) {
        return None;
    }
    for (marker, kind) in MARKERS {
        if let Some(pos) = stem.find(marker) {
            let rest = &stem[pos + marker.len()..];
            return Some(PatchInfo {
                file: name.to_string(),
                kind: *kind,
                version: version_after(rest),
                encoding: match kind {
                    Kind::Traditional => "big5",
                    _ => "gbk",
                },
            });
        }
    }
    // 短标记 sc/tc/cn/zh 需分隔符，避免 scene.exe 误判
    for (marker, kind) in [
        ("_sc", Kind::Simplified),
        ("-sc", Kind::Simplified),
        ("_tc", Kind::Traditional),
        ("_cn", Kind::Simplified),
        ("_zh", Kind::Generic),
    ] {
        if stem.contains(marker) {
            return Some(PatchInfo {
                file: name.to_string(),
                kind,
                version: vec![],
                encoding: match kind {
                    Kind::Traditional => "big5",
                    _ => "gbk",
                },
            });
        }
    }
    None
}

/// 扫描游戏目录文件列表，返回全部汉化文件/目录（init2/*.fxf 等）。
pub fn scan(names: &[String]) -> Vec<PatchInfo> {
    let mut out = Vec::new();
    for name in names {
        if let Some(info) = analyze(name) {
            out.push(info);
            continue;
        }
        let lower = name.to_lowercase();
        let dir = lower.split('/').next().unwrap_or("");
        if PATCH_DIRS.contains(&dir) && name.contains('/') {
            if !out.iter().any(|p: &PatchInfo| p.file == format!("{dir}/")) {
                out.push(PatchInfo {
                    file: format!("{dir}/"),
                    kind: Kind::Generic,
                    version: vec![],
                    encoding: "gbk",
                });
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_chs_version() {
        let p = analyze("SaDisticBlooD_chs.0110.exe").unwrap();
        assert_eq!(p.kind, Kind::Simplified);
        assert_eq!(p.version, vec![110]);
        assert!(analyze("euphoria_sc.exe").is_some());
        assert!(analyze("scene.exe").is_none());
        let s = scan(&["init2/config.fxf".into(), "game.exe".into()]);
        assert_eq!(s.len(), 1);
        assert_eq!(s[0].file, "init2/");
    }
}
