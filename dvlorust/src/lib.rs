//! DvloRust：自研 Rust 汉化识别 + Windows 环境模拟层。
//! 原生本地运行，不走模拟器转译，无额外卡顿。
//! - 汉化识别：chs/cht/sc/tc/汉化 等标记 + 版本号，数据文件与目录
//! - Windows 模拟：PE 解析、Win32 API 注册表、注册表/文件系统虚拟化

pub mod patch;
pub mod winenv;

use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_void};

type JNIEnv = *mut c_void;
type JObject = *mut c_void;
type JString = *mut c_void;

unsafe fn jstring(env: JNIEnv, s: &str) -> JString {
    let table = *(env as *const *const usize);
    let f: extern "C" fn(JNIEnv, *const c_char) -> JString =
        std::mem::transmute(*table.add(167));
    let c = CString::new(s).unwrap();
    f(env, c.as_ptr())
}

/// JNI：扫描文件名列表（换行分隔），返回汉化文件（逗号分隔）。
#[no_mangle]
pub extern "C" fn Java_io_entisgls_launcher_sdl_DvloRust_nativeScan(
    env: JNIEnv,
    _this: JObject,
    input: JString,
) -> JString {
    unsafe {
        let table = *(env as *const *const usize);
        let get: extern "C" fn(JNIEnv, JString, *mut u8) -> *const c_char =
            std::mem::transmute(*table.add(169));
        let release: extern "C" fn(JNIEnv, JString, *const c_char) =
            std::mem::transmute(*table.add(170));
        let ptr = get(env, input, std::ptr::null_mut());
        let text = if ptr.is_null() {
            String::new()
        } else {
            CStr::from_ptr(ptr).to_string_lossy().into_owned()
        };
        if !ptr.is_null() {
            release(env, input, ptr);
        }
        let names: Vec<String> = text.lines().map(|s| s.to_string()).collect();
        let found = patch::scan(&names);
        let out = found
            .iter()
            .map(|p| p.file.clone())
            .collect::<Vec<_>>()
            .join(",");
        jstring(env, &out)
    }
}
pub mod replace;
