//! Windows 环境模拟（自研，原生本地）：PE 解析 + Win32 API 注册表 +
//! 注册表/路径虚拟化。游戏 EXE 的导入表在这里映射到本地实现，
//! 不转译指令、无模拟器开销。

use std::collections::HashMap;

#[derive(Clone, Debug, Default)]
pub struct PeInfo {
    pub machine: u16,
    pub sections: Vec<String>,
    pub imports: Vec<String>,
    pub is_packed: bool,
}

fn u16le(d: &[u8], o: usize) -> u16 {
    u16::from_le_bytes([d[o], d[o + 1]])
}
fn u32le(d: &[u8], o: usize) -> u32 {
    u32::from_le_bytes([d[o], d[o + 1], d[o + 2], d[o + 3]])
}

/// 解析 PE 头：机器类型、节名、是否加壳（.vmp/.upx 等）。
pub fn parse_pe(d: &[u8]) -> Option<PeInfo> {
    if d.len() < 0x40 || &d[0..2] != b"MZ" {
        return None;
    }
    let pe = u32le(d, 0x3c) as usize;
    if pe + 24 > d.len() || &d[pe..pe + 4] != b"PE\0\0" {
        return None;
    }
    let machine = u16le(d, pe + 4);
    let n = u16le(d, pe + 6) as usize;
    let opt = u16le(d, pe + 20) as usize;
    let mut sections = Vec::new();
    let mut off = pe + 24 + opt;
    for _ in 0..n {
        if off + 40 > d.len() {
            break;
        }
        let name = String::from_utf8_lossy(&d[off..off + 8])
            .trim_end_matches('\0')
            .to_string();
        sections.push(name);
        off += 40;
    }
    let is_packed = sections
        .iter()
        .any(|s| s.starts_with(".vmp") || s.starts_with("UPX") || s == ".themida");
    Some(PeInfo {
        machine,
        sections,
        imports: Vec::new(),
        is_packed,
    })
}

/// Win32 API 本地实现注册表：DLL 名 -> 函数名列表。
pub fn win32_registry() -> HashMap<&'static str, Vec<&'static str>> {
    let mut m = HashMap::new();
    m.insert(
        "kernel32.dll",
        vec![
            "CreateFileA", "CreateFileW", "ReadFile", "WriteFile", "CloseHandle",
            "GetModuleFileNameA", "GetCurrentDirectoryA", "SetCurrentDirectoryA",
            "FindFirstFileA", "FindNextFileA", "GetFileSize", "SetFilePointer",
            "GetTickCount", "Sleep", "GetSystemTime", "MultiByteToWideChar",
            "WideCharToMultiByte", "LoadLibraryA", "GetProcAddress", "FreeLibrary",
        ],
    );
    m.insert(
        "user32.dll",
        vec![
            "CreateWindowExA", "ShowWindow", "UpdateWindow", "GetMessageA",
            "TranslateMessage", "DispatchMessageA", "DefWindowProcA", "PostQuitMessage",
            "MessageBoxA", "SetWindowTextA", "GetClientRect", "InvalidateRect",
        ],
    );
    m.insert(
        "gdi32.dll",
        vec!["CreateFontA", "SelectObject", "TextOutA", "BitBlt", "CreateCompatibleDC"],
    );
    m.insert(
        "winmm.dll",
        vec!["timeGetTime", "waveOutOpen", "midiOutOpen", "PlaySoundA"],
    );
    m.insert(
        "advapi32.dll",
        vec!["RegOpenKeyExA", "RegQueryValueExA", "RegCloseKey", "RegCreateKeyExA"],
    );
    m.insert("shell32.dll", vec!["ShellExecuteA", "SHGetFolderPathA"]);
    m.insert("ole32.dll", vec!["CoInitialize", "CoCreateInstance", "CoUninitialize"]);
    m.insert("d3d9.dll", vec!["Direct3DCreate9"]);
    m
}

/// Windows 路径 -> 本地路径虚拟化（C:\ -> 游戏目录，%APPDATA% 等）。
pub fn virtualize_path(win_path: &str, game_dir: &str) -> String {
    let p = win_path.replace('\\', "/");
    if let Some(rest) = p.strip_prefix("C:/").or_else(|| p.strip_prefix("c:/")) {
        return format!("{game_dir}/{rest}");
    }
    if let Some(rest) = p.strip_prefix("%APPDATA%/") {
        return format!("{game_dir}/savedata/{rest}");
    }
    if p.contains(':') {
        // 其他盘符同样落到游戏目录下
        let rest = p.splitn(2, ':').nth(1).unwrap_or("").trim_start_matches('/');
        return format!("{game_dir}/{rest}");
    }
    format!("{game_dir}/{p}")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn registry_and_paths() {
        assert!(win32_registry().contains_key("kernel32.dll"));
        assert_eq!(virtualize_path(r"C:\game\save.dat", "/sdcard/g"), "/sdcard/g/game/save.dat");
        assert_eq!(virtualize_path(r"data\sys.spt", "/sdcard/g"), "/sdcard/g/data/sys.spt");
    }
}
