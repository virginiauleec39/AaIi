//! AaIi client (Rust): UI state, layout, glass draw commands and touch
//! hit-testing. The host only paints those commands to a Canvas and forwards
//! touches and launch requests.

use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_void};
use std::sync::Mutex;

#[derive(Clone, Debug)]
pub struct Game {
    pub id: String,
    pub name: String,
    pub engine: String,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Screen {
    Home,
    Detail,
    Settings,
    About,
}

pub struct Client {
    pub games: Vec<Game>,
    pub screen: Screen,
    pub selected: usize,
    pub width: f32,
    pub height: f32,
    pub scroll: f32,
    pub inset_bottom: f32,
    pub loading: bool,
    pub dark: bool,
}

impl Client {
    pub fn new() -> Self {
        Self { games: Vec::new(), screen: Screen::Home, selected: 0, width: 1080.0, height: 2400.0, scroll: 0.0, inset_bottom: 0.0, loading: true, dark: false }
    }

    fn esc(s: &str) -> String {
        s.replace('\\', "\\\\").replace('"', "\\\"").replace('\n', "\\n")
    }

    /// Glass card draw command: translucent fill, top highlight, inner shadow, outline.
    fn glass2(out: &mut String, dark: bool, x: f32, y: f32, w: f32, h: f32, r: f32) {
        out.push_str(&format!(
            "{{\"t\":\"glass\",\"x\":{x},\"y\":{y},\"w\":{w},\"h\":{h},\"r\":{r},\"dark\":{dark}}},"
        ));
    }
    fn text(out: &mut String, s: &str, x: f32, y: f32, size: f32, color: &str, bold: bool) {
        out.push_str(&format!(
            "{{\"t\":\"text\",\"s\":\"{}\",\"x\":{x},\"y\":{y},\"size\":{size},\"color\":\"{color}\",\"bold\":{bold}}},",
            Self::esc(s)
        ));
    }

    fn fg(&self) -> &'static str { if self.dark { "#ffffff" } else { "#14141c" } }
    fn sub(&self) -> &'static str { if self.dark { "#c8c8d8" } else { "#6a6a7c" } }
    fn accent(&self) -> &'static str { if self.dark { "#a8c8ff" } else { "#2f6bff" } }

    pub fn render(&self) -> String {
        let (w, h) = (self.width, self.height);
        let mut out = String::from("[");
        out.push_str(&format!("{{\"t\":\"bg\",\"w\":{w},\"h\":{h},\"dark\":{}}},", self.dark));
        match self.screen {
            Screen::Home => {
                Self::text(&mut out, "AaIi", 48.0, 130.0, 72.0, self.fg(), true);
                Self::text(&mut out, "多引擎 Galgame 运行环境", 48.0, 185.0, 34.0, self.sub(), false);
                if self.loading {
                    Self::glass2(&mut out, self.dark, 48.0, 260.0, w - 96.0, 220.0, 36.0);
                    Self::text(&mut out, "正在加载游戏库…", 84.0, 370.0, 44.0, self.fg(), true);
                } else if self.games.is_empty() {
                    Self::glass2(&mut out, self.dark, 48.0, 260.0, w - 96.0, 220.0, 36.0);
                    Self::text(&mut out, "还没有游戏", 84.0, 350.0, 44.0, self.fg(), true);
                    Self::text(&mut out, "点右下角 + 添加游戏文件夹", 84.0, 410.0, 34.0, self.sub(), false);
                }
                for (i, game) in self.games.iter().enumerate() {
                    let y = 260.0 + i as f32 * 210.0 - self.scroll;
                    if y + 180.0 < 220.0 || y > h - 200.0 {
                        continue;
                    }
                    Self::glass2(&mut out, self.dark, 48.0, y, w - 96.0, 180.0, 36.0);
                    Self::text(&mut out, &game.name, 84.0, y + 78.0, 44.0, self.fg(), true);
                    Self::text(&mut out, &game.engine, 84.0, y + 132.0, 32.0, self.accent(), false);
                }
                Self::glass2(&mut out, self.dark, w - 190.0, h - 360.0 - self.inset_bottom, 130.0, 130.0, 65.0);
                Self::text(&mut out, "+", w - 152.0, h - 268.0 - self.inset_bottom, 72.0, self.fg(), true);
            }
            Screen::Detail => {
                if let Some(game) = self.games.get(self.selected) {
                    Self::text(&mut out, "‹ 返回", 48.0, 130.0, 40.0, self.accent(), false);
                    Self::glass2(&mut out, self.dark, 48.0, 200.0, w - 96.0, 420.0, 40.0);
                    Self::text(&mut out, &game.name, 84.0, 330.0, 56.0, self.fg(), true);
                    Self::text(&mut out, &game.engine, 84.0, 400.0, 36.0, self.accent(), false);
                    Self::glass2(&mut out, self.dark, 48.0, 680.0, w - 96.0, 130.0, 65.0);
                    Self::text(&mut out, "▶  启动游戏", w / 2.0 - 130.0, 762.0, 46.0, self.fg(), true);
                }
            }
            Screen::Settings => {
                Self::text(&mut out, "设置", 48.0, 160.0, 64.0, self.fg(), true);
                let items = ["WebDAV 存档同步", "关于 AaIi"];
                for (i, item) in items.iter().enumerate() {
                    let y = 230.0 + i as f32 * 170.0;
                    Self::glass2(&mut out, self.dark, 48.0, y, w - 96.0, 140.0, 36.0);
                    Self::text(&mut out, item, 84.0, y + 88.0, 42.0, self.fg(), false);
                }
            }
            Screen::About => {
                Self::text(&mut out, "‹ 返回", 48.0, 130.0, 40.0, self.accent(), false);
                Self::glass2(&mut out, self.dark, 48.0, 200.0, w - 96.0, 500.0, 40.0);
                Self::text(&mut out, "AaIi 1.0.4", 84.0, 320.0, 56.0, self.fg(), true);
                Self::text(&mut out, "多引擎 Galgame 运行环境", 84.0, 390.0, 36.0, self.sub(), false);
                Self::text(&mut out, "检查更新 / 免责声明 / 用户群组", 84.0, 470.0, 34.0, self.accent(), false);
            }
        }
        // Bottom glass bar on every screen, offset above the system navigation bar.
        Self::glass2(&mut out, self.dark, 48.0, h - 170.0 - self.inset_bottom, w - 96.0, 120.0, 60.0);
        let home_color = if self.screen == Screen::Home || self.screen == Screen::Detail { self.fg() } else { self.sub() };
        let settings_color = if self.screen == Screen::Settings || self.screen == Screen::About { self.fg() } else { self.sub() };
        Self::text(&mut out, "游戏", w * 0.22, h - 92.0 - self.inset_bottom, 38.0, home_color, true);
        Self::text(&mut out, "设置", w * 0.62, h - 92.0 - self.inset_bottom, 38.0, settings_color, true);
        if out.ends_with(',') {
            out.pop();
        }
        out.push(']');
        out
    }

    /// Returns an action: none/add/settings/about/back/launch:<id>/open:<index>
    pub fn touch(&mut self, x: f32, y: f32) -> String {
        let (w, h) = (self.width, self.height);
        // The bar works on every screen: left half opens the library, right half settings.
        if y > h - 180.0 - self.inset_bottom && y < h - self.inset_bottom {
            self.screen = if x > w * 0.5 { Screen::Settings } else { Screen::Home };
            return "none".into();
        }
        match self.screen {
            Screen::Home => {
                if x > w - 220.0 && y > h - 390.0 - self.inset_bottom && y < h - 200.0 - self.inset_bottom {
                    return "add".into();
                }
                if y > h - 180.0 - self.inset_bottom && y < h - self.inset_bottom {
                    if x > w * 0.5 {
                        self.screen = Screen::Settings;
                        return "none".into();
                    }
                    return "none".into();
                }
                for i in 0..self.games.len() {
                    let top = 260.0 + i as f32 * 210.0 - self.scroll;
                    if y >= top && y <= top + 180.0 && x >= 48.0 && x <= w - 48.0 {
                        self.selected = i;
                        self.screen = Screen::Detail;
                        return format!("open:{i}");
                    }
                }
                "none".into()
            }
            Screen::Detail => {
                if y < 170.0 {
                    self.screen = Screen::Home;
                    return "back".into();
                }
                if y >= 680.0 && y <= 810.0 {
                    if let Some(game) = self.games.get(self.selected) {
                        return format!("launch:{}", game.id);
                    }
                }
                "none".into()
            }
            Screen::Settings => {
                for i in 0..2 {
                    let top = 230.0 + i as f32 * 170.0;
                    if y >= top && y <= top + 140.0 {
                        return match i {
                            0 => "webdav".into(),
                            _ => {
                                self.screen = Screen::About;
                                "about".into()
                            }
                        };
                    }
                }
                "none".into()
            }
            Screen::About => {
                if y < 170.0 {
                    self.screen = Screen::Settings;
                    return "back".into();
                }
                "none".into()
            }
        }
    }
}

impl Client {
    /// System back: subpages go up one level, the home screen returns false (host exits).
    pub fn back(&mut self) -> bool {
        match self.screen {
            Screen::Home => false,
            Screen::Detail | Screen::Settings => {
                self.screen = Screen::Home;
                true
            }
            Screen::About => {
                self.screen = Screen::Settings;
                true
            }
        }
    }
}

static CLIENT: Mutex<Option<Client>> = Mutex::new(None);

fn with_client<R>(f: impl FnOnce(&mut Client) -> R) -> R {
    let mut guard = CLIENT.lock().unwrap();
    f(guard.get_or_insert_with(Client::new))
}

// JNI through a hand-built function table, same approach as the old host.
type JNIEnv = *mut c_void;
type JObject = *mut c_void;
type JString = *mut c_void;

unsafe fn jni_table(env: JNIEnv) -> *const *const c_void {
    *(env as *const *const *const c_void)
}
unsafe fn get_string(env: JNIEnv, s: JString) -> String {
    if s.is_null() {
        return String::new();
    }
    let table = jni_table(env);
    let get: unsafe extern "C" fn(JNIEnv, JString, *mut u8) -> *const c_char =
        std::mem::transmute(*table.add(169));
    let release: unsafe extern "C" fn(JNIEnv, JString, *const c_char) =
        std::mem::transmute(*table.add(170));
    let ptr = get(env, s, std::ptr::null_mut());
    if ptr.is_null() {
        return String::new();
    }
    let value = CStr::from_ptr(ptr).to_string_lossy().into_owned();
    release(env, s, ptr);
    value
}
unsafe fn new_string(env: JNIEnv, value: &str) -> JString {
    let table = jni_table(env);
    let new: unsafe extern "C" fn(JNIEnv, *const c_char) -> JString =
        std::mem::transmute(*table.add(167));
    match CString::new(value) {
        Ok(c) => new(env, c.as_ptr()),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "C" fn Java_io_entisgls_launcher_sdl_RustClient_nativeSetGames(
    env: JNIEnv,
    _this: JObject,
    data: JString,
) {
    // One line per game: id\tname\tengine
    let text = unsafe { get_string(env, data) };
    with_client(|client| {
        client.loading = false;
        client.games = text
            .lines()
            .filter_map(|line| {
                let mut parts = line.split('\t');
                Some(Game {
                    id: parts.next()?.to_string(),
                    name: parts.next()?.to_string(),
                    engine: parts.next().unwrap_or("").to_string(),
                })
            })
            .collect();
    });
}

#[no_mangle]
pub extern "C" fn Java_io_entisgls_launcher_sdl_RustClient_nativeRender(
    env: JNIEnv,
    _this: JObject,
    width: i32,
    height: i32,
    inset_bottom: i32,
) -> JString {
    let json = with_client(|client| {
        client.width = width as f32;
        client.height = height as f32;
        client.inset_bottom = inset_bottom as f32;
        client.render()
    });
    unsafe { new_string(env, &json) }
}

#[no_mangle]
pub extern "C" fn Java_io_entisgls_launcher_sdl_RustClient_nativeTouch(
    env: JNIEnv,
    _this: JObject,
    x: f32,
    y: f32,
) -> JString {
    let action = with_client(|client| client.touch(x, y));
    unsafe { new_string(env, &action) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn client_render_and_touch() {
        let mut client = Client::new();
        client.games = vec![Game { id: "1".into(), name: "euphoria".into(), engine: "EGLS".into() }];
        assert!(client.render().contains("euphoria"));
        assert_eq!(client.touch(200.0, 300.0), "open:0");
        assert_eq!(client.touch(500.0, 730.0), "launch:1");
    }
}

#[no_mangle]
pub extern "C" fn Java_io_entisgls_launcher_sdl_RustClient_nativeBack(
    _env: JNIEnv,
    _this: JObject,
) -> u8 {
    with_client(|client| client.back()) as u8
}
