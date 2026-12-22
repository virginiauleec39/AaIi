// JNI host for OpenBGI (Cytlan/openbgi): the portable C99 Ethornell/BGI engine.
// Provides the host tables (clock, POSIX files rooted at the game directory,
// system CJK fonts, a headless window whose frames are handed to Android)
// and exposes a frame/audio/input API to OpenBgiActivity.kt.
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <dirent.h>
#include <fnmatch.h>
#include <sys/stat.h>
#include <unistd.h>
#include <algorithm>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <string>
#include <vector>
#include "openbgi.h"

#define TAG "AaIi-OpenBGI"

namespace {
// 诊断日志：既进 logcat，也进一个文本文件（应用里的“日志”面板读它）。引擎自己的
// fprintf(stderr, ...)（"openbgi: engine profile ..."、文件加载失败等）在 nativeOpen
// 里被 dup2 到同一个文件，所以只要往 stderr 写，两边就按发生顺序排在同一份日志里。
bool g_logReady = false;
FILE* g_logFile = nullptr;
int g_savedOut = -1;
int g_savedErr = -1;

// 把 stdout/stderr 还回原来的去处并关掉日志文件：这样退出游戏后删掉日志，
// 既不会再往已删除的 inode 里写，也不会一直占着磁盘空间。
void CloseLogFile() {
    if (!g_logReady && !g_logFile) return;
    fflush(stdout);
    fflush(stderr);
    if (g_savedOut >= 0) { dup2(g_savedOut, STDOUT_FILENO); close(g_savedOut); g_savedOut = -1; }
    if (g_savedErr >= 0) { dup2(g_savedErr, STDERR_FILENO); close(g_savedErr); g_savedErr = -1; }
    if (g_logFile) { fclose(g_logFile); g_logFile = nullptr; }
    g_logReady = false;
}
}

static void LogLine(const char* level, const char* fmt, ...) {
    char msg[2048];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(msg, sizeof msg, fmt, ap);
    va_end(ap);
    __android_log_print(!strcmp(level, "E") ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, TAG, "%s", msg);
    if (g_logReady) {
        // stderr 是无缓冲的，而且引擎也写它：行序就是真实顺序
        if (strcmp(level, "F") == 0) fprintf(stderr, "%s\n", msg);
        else fprintf(stderr, "[%s] %s\n", level, msg);
    }
}

#define LOGI(...) LogLine("I", __VA_ARGS__)
#define LOGE(...) LogLine("E", __VA_ARGS__)
#define LOGF(...) LogLine("F", __VA_ARGS__) // 文件访问细节：只进日志文件，不进 logcat（不吵）

namespace {
struct FileObj { FILE* fp = nullptr; std::string path; };
struct FindObj { std::vector<std::string> names; size_t next = 0; };

struct HostState {
    std::string gameDir;
    std::string userDir;
    std::string cwd;
    std::string fontPath;
    uint32_t now = 0;
    OpenBGI_t* engine = nullptr;
    std::vector<uint8_t> rgba;
    int width = 0, height = 0;
    bool newFrame = false;
    int scaling = OPENBGI_SCALE_BILINEAR;
    std::string lastMessage; // 最近一次引擎消息框的文本（诊断用：启动即结束/报错时展示给用户）
    std::string startInfo;   // 启动阶段的状态说明（OpenBGI_Start 的结果 / 选择器状态）
    // 触摸转鼠标：引擎的脚本是"一帧一步"执行的，同一帧内既移动指针又按下鼠标时，
    // 悬浮判定还没跑过一遍，按下会落在没有目标的画面上。所以按下/抬起都要排到后续帧：
    // 指针先送达（第 N 帧），按下在第 N+1 帧开头送达，抬起至少再隔一帧。
    uint32_t frameNo = 0;      // 已执行的帧数
    int downPending = 0;       // 1 = 已记录按下、尚未送达引擎
    uint32_t downAtFrame = 0;  // 排到哪一帧开头送达
    int downDelivered = 0;     // 1 = 按下已送达，等抬起
    uint32_t downFrame = 0;    // 按下送达时的帧号
    int upPending = 0;         // 1 = 抬起已记录、尚未送达
    int downX = 0, downY = 0, upX = 0, upY = 0;
};

std::string normalizeSlashes(std::string s) {
    for (char& c : s) if (c == '\\') c = '/';
    return s;
}

// Collapse duplicate slashes and "." / ".." components, keeping a leading '/'.
std::string collapsePath(const std::string& path) {
    bool abs = !path.empty() && path[0] == '/';
    std::vector<std::string> parts;
    size_t i = 0;
    while (i <= path.size()) {
        size_t j = path.find('/', i);
        if (j == std::string::npos) j = path.size();
        std::string seg = path.substr(i, j - i);
        if (seg.empty() || seg == ".") {
        } else if (seg == "..") { if (!parts.empty()) parts.pop_back(); }
        else parts.push_back(seg);
        i = j + 1;
    }
    std::string out = abs ? "/" : "";
    for (size_t k = 0; k < parts.size(); k++) { if (k) out += '/'; out += parts[k]; }
    if (out.empty()) out = abs ? "/" : ".";
    return out;
}

// Convert a game path ("C:\foo\bar.dat", "\foo", "foo") or a native path to a native path.
// 引擎会把当前目录设成游戏目录的 POSIX 绝对路径（setCurrentDir），所以：
//   - 以 '/' 开头且确实存在的路径是原生绝对路径，原样使用；
//   - 以 '/' 开头但不存在的是旧式“游戏根相对”路径（oo），落到游戏目录下；
//   - 其余相对路径相对当前目录（cwd 可能是绝对路径，也可能是游戏内的相对目录）。
std::string resolveGamePath(HostState* s, const char* path) {
    std::string p = normalizeSlashes(path ? path : "");
    // 任何 "<盘符>:" 前缀都当成卷名丢掉（C: / D: / ...）：Windows 上游戏常把注册表里的
    // 安装路径拼成 "D:\GAME\data01000.arc"，丢掉盘符后就是游戏根相对的 "\GAME\..."。
    if (p.size() >= 2 && p[1] == ':') p = p.substr(2);
    if (!p.empty() && p[0] == '/') {
        std::string abs = collapsePath(p);
        struct stat st{};
        if (stat(abs.c_str(), &st) == 0) return abs;
        std::string under = collapsePath(s->gameDir + "/" + p);
        if (stat(under.c_str(), &st) == 0) return under;
        // 绝对路径里带着别处的安装目录（"<盘符>:\SomeGame\file"）：从右往左丢掉前导段，
        // 看哪一段正好落在游戏目录里；都不行再按“游戏根相对”处理。
        size_t i = 0;
        while ((i = abs.find('/', i + 1)) != std::string::npos) {
            std::string tail = collapsePath(s->gameDir + "/" + abs.substr(i));
            if (stat(tail.c_str(), &st) == 0) {
                LOGF("resolve: %s -> %s (dropped leading %s)", path, tail.c_str(), abs.substr(0, i).c_str());
                return tail;
            }
        }
        return under;
    }
    std::string base;
    if (s->cwd.empty()) base = s->gameDir;
    else if (s->cwd[0] == '/') base = s->cwd;
    else base = collapsePath(s->gameDir + "/" + s->cwd);
    if (p.empty()) return collapsePath(base);
    return collapsePath(base + "/" + p);
}

void ctxCopy(char* out, size_t n, const std::string& v) {
    if (!out || !n) return;
    size_t len = std::min(v.size(), n - 1);
    memcpy(out, v.data(), len); out[len] = 0;
}

// ---- clocks ----
uint32_t ticksMs(void* user) { return reinterpret_cast<HostState*>(user)->now; }
int perfNs(void* user, int64_t* out) {
    auto* s = reinterpret_cast<HostState*>(user);
    if (out) *out = static_cast<int64_t>(s->now) * 1000000LL;
    return 1;
}
void localTime(void*, OpenBGI_DateTime_t* out) {
    time_t t = time(nullptr); struct tm tm{}; localtime_r(&t, &tm);
    if (!out) return; memset(out, 0, sizeof *out);
    out->year = tm.tm_year + 1900; out->month = tm.tm_mon + 1; out->dayOfWeek = tm.tm_wday;
    out->day = tm.tm_mday; out->hour = tm.tm_hour; out->minute = tm.tm_min; out->second = tm.tm_sec;
}
void textEncoding(void*, int) {}

// ---- files ----
void* fileOpen(void* user, const char* path, int mode) {
    auto* s = reinterpret_cast<HostState*>(user);
    std::string native = resolveGamePath(s, path);
    const char* m = mode == OPENBGI_OPEN_READ ? "rb" : mode == OPENBGI_OPEN_CREATE ? "wb" : "r+b";
    FILE* fp = fopen(native.c_str(), m);
    if (!fp && mode == OPENBGI_OPEN_WRITE) fp = fopen(native.c_str(), "wb");
    // 成功打开不再逐条写日志（伪档案会让它每帧刷屏，把启动信息和崩溃前的行挤掉），失败才记
    if (!fp) LOGF("open %s %s [%s] -> FAIL", path ? path : "", mode == OPENBGI_OPEN_READ ? "r" : "w",
                  native.c_str());
    if (!fp) return nullptr;
    auto* f = new FileObj(); f->fp = fp; f->path = native; return f;
}
void fileClose(void*, void* h) { auto* f = static_cast<FileObj*>(h); if (!f) return; if (f->fp) fclose(f->fp); delete f; }
uint32_t fileRead(void*, void* h, void* buf, uint32_t n) { auto* f = static_cast<FileObj*>(h); return f && f->fp ? (uint32_t)fread(buf, 1, n, f->fp) : 0; }
uint32_t fileWrite(void*, void* h, const void* buf, uint32_t n) { auto* f = static_cast<FileObj*>(h); return f && f->fp ? (uint32_t)fwrite(buf, 1, n, f->fp) : 0; }
int fileSeek(void*, void* h, uint64_t pos) { auto* f = static_cast<FileObj*>(h); return f && f->fp && fseeko(f->fp, (off_t)pos, SEEK_SET) == 0; }
uint64_t fileLength(void*, void* h) {
    auto* f = static_cast<FileObj*>(h); if (!f || !f->fp) return 0;
    struct stat st{}; if (fstat(fileno(f->fp), &st) == 0) return (uint64_t)st.st_size;
    return 0;
}
int fileGetTime(void*, void* h, uint32_t* lo, uint32_t* hi) {
    auto* f = static_cast<FileObj*>(h); if (!f) return 0; struct stat st{};
    if (stat(f->path.c_str(), &st) != 0) return 0;
    uint64_t ft = ((uint64_t)st.st_mtime + 11644473600ULL) * 10000000ULL;
    if (lo) *lo = (uint32_t)ft; if (hi) *hi = (uint32_t)(ft >> 32); return 1;
}
int fileSetTime(void*, void* f, uint32_t, uint32_t) { return f != nullptr; }
uint32_t fileAttrs(void* user, const char* path) {
    auto* s = reinterpret_cast<HostState*>(user); struct stat st{};
    std::string native = resolveGamePath(s, path);
    if (stat(native.c_str(), &st) != 0) { LOGF("attrs %s [%s] -> none", path ? path : "", native.c_str()); return 0xFFFFFFFFu; }
    if (S_ISDIR(st.st_mode)) return OPENBGI_ATTR_DIRECTORY;
    uint32_t a = OPENBGI_ATTR_ARCHIVE; if (access(resolveGamePath(s, path).c_str(), W_OK) != 0) a |= OPENBGI_ATTR_READONLY;
    return a;
}
int fileSetAttrs(void*, const char*, uint32_t) { return 1; }
int fileRemove(void* user, const char* path) { auto* s = reinterpret_cast<HostState*>(user); return ::unlink(resolveGamePath(s, path).c_str()) == 0; }
int fileMove(void* user, const char* from, const char* to) { auto* s = reinterpret_cast<HostState*>(user); return ::rename(resolveGamePath(s, from).c_str(), resolveGamePath(s, to).c_str()) == 0; }
int fileCopy(void* user, const char* from, const char* to, int failIfExists) {
    auto* s = reinterpret_cast<HostState*>(user); std::string a = resolveGamePath(s, from), b = resolveGamePath(s, to);
    if (failIfExists && access(b.c_str(), F_OK) == 0) return 0;
    FILE* in = fopen(a.c_str(), "rb"); if (!in) return 0;
    FILE* out = fopen(b.c_str(), "wb"); if (!out) { fclose(in); return 0; }
    char buf[65536]; size_t n; int ok = 1;
    while ((n = fread(buf, 1, sizeof buf, in)) > 0) if (fwrite(buf, 1, n, out) != n) { ok = 0; break; }
    fclose(in); fclose(out); return ok;
}
int fileMakeDir(void* user, const char* path) { auto* s = reinterpret_cast<HostState*>(user); return ::mkdir(resolveGamePath(s, path).c_str(), 0755) == 0; }
int fileRemoveDir(void* user, const char* path) { auto* s = reinterpret_cast<HostState*>(user); return ::rmdir(resolveGamePath(s, path).c_str()) == 0; }
void* fileFindFirst(void* user, const char* pattern, OpenBGI_FindData_t* out) {
    auto* s = reinterpret_cast<HostState*>(user);
    std::string pat = normalizeSlashes(pattern ? pattern : "");
    if (pat.size() >= 2 && pat[1] == ':') pat = pat.substr(2);
    size_t slash = pat.find_last_of('/');
    std::string dirPart = slash == std::string::npos ? "" : pat.substr(0, slash);
    std::string base = slash == std::string::npos ? pat : pat.substr(slash + 1);
    std::string dir = resolveGamePath(s, dirPart.empty() ? "." : dirPart.c_str());
    DIR* d = opendir(dir.c_str()); if (!d) return nullptr;
    auto* f = new FindObj();
    while (struct dirent* e = readdir(d)) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        if (fnmatch(base.c_str(), e->d_name, FNM_CASEFOLD) == 0) f->names.emplace_back(e->d_name);
    }
    closedir(d); std::sort(f->names.begin(), f->names.end());
    LOGF("findFirst %s [%s] -> %zu", pattern ? pattern : "", dir.c_str(), f->names.size());
    if (f->names.empty()) { delete f; return nullptr; }
    auto fill = [&](const std::string& name) {
        ctxCopy(out->name, sizeof out->name, name);
        std::string np = dir + "/" + name; struct stat st{};
        out->attrs = (stat(np.c_str(), &st) == 0 && S_ISDIR(st.st_mode)) ? OPENBGI_ATTR_DIRECTORY : OPENBGI_ATTR_ARCHIVE;
    };
    fill(f->names[0]); f->next = 1; return f;
}
int fileFindNext(void*, void* h, OpenBGI_FindData_t* out) {
    auto* f = static_cast<FindObj*>(h); if (!f || f->next >= f->names.size()) return 0;
    ctxCopy(out->name, sizeof out->name, f->names[f->next++]); out->attrs = OPENBGI_ATTR_ARCHIVE; return 1;
}
void fileFindClose(void*, void* h) { delete static_cast<FindObj*>(h); }
int fileSetCurrentDir(void* user, const char* dir) {
    auto* s = reinterpret_cast<HostState*>(user);
    std::string d = normalizeSlashes(dir ? dir : "");
    if (d.size() >= 2 && d[1] == ':') d = d.substr(2);
    if (d.empty() || d == ".") d.clear();
    else if (d[0] != '/') d = collapsePath(s->gameDir + "/" + d);
    else d = collapsePath(d);
    s->cwd = d;
    return 1;
}
void fileExeDir(void* user, char* buf, size_t n) { auto* s = reinterpret_cast<HostState*>(user); std::string d = s->gameDir; if (d.empty() || d.back() != '/') d += '/'; ctxCopy(buf, n, d); }
uint32_t fileDriveType(void*, const char* root) { return root && (root[0] == 'D' || root[0] == 'd') ? OPENBGI_DRIVE_CDROM : OPENBGI_DRIVE_FIXED; }
uint32_t fileLogicalDrives(void*, char* buf, uint32_t n) { const char* v = "C:\\"; if (buf && n > 5) memcpy(buf, v, 5); return 4; }
int fileVolumeReady(void*, const char*) { return 1; }
int fileMediaPresent(void*, char) { return 1; }
int fileSpecialFolder(void* user, int, char* buf, size_t n) { auto* s = reinterpret_cast<HostState*>(user); ctxCopy(buf, n, s->userDir); return 1; }
int fileWindowsDir(void* user, char* buf, size_t n) { auto* s = reinterpret_cast<HostState*>(user); ctxCopy(buf, n, s->userDir); return 1; }

void* nativeOpen(void*, const char* path, int mode) {
    FILE* fp = fopen(path ? path : "", mode == OPENBGI_OPEN_READ ? "rb" : "wb");
    if (!fp) return nullptr;
    auto* f = new FileObj(); f->fp = fp; f->path = path ? path : ""; return f;
}
int nativeStat(void*, const char* path, OpenBGI_NativeStat_t* out) {
    struct stat st{}; if (!path || stat(path, &st) != 0) return OPENBGI_NATIVE_NONE;
    if (out) { out->size = S_ISREG(st.st_mode) ? (uint64_t)st.st_size : 0; out->mtime = (int64_t)st.st_mtime * 1000; }
    return S_ISDIR(st.st_mode) ? OPENBGI_NATIVE_DIR : OPENBGI_NATIVE_FILE;
}
int nativeMkdir(void*, const char* path) {
    if (!path) return 0; if (::mkdir(path, 0755) == 0 || errno == EEXIST) return 1; return 0;
}
int nativeRemove(void*, const char* path) { return path && ::unlink(path) == 0; }
typedef void (*ListFn)(void*, const char*, int);
int nativeList(void*, const char* dir, ListFn fn, void* ctx) {
    DIR* d = opendir(dir ? dir : "."); if (!d) return -1;
    int count = 0;
    while (struct dirent* e = readdir(d)) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        std::string full = std::string(dir ? dir : ".") + "/" + e->d_name; struct stat st{};
        int isDir = stat(full.c_str(), &st) == 0 && S_ISDIR(st.st_mode) ? 1 : 0;
        if (fn) fn(ctx, e->d_name, isDir);
        ++count;
    }
    closedir(d); return count;
}
void nativeAbsolute(void*, const char* path, char* out, size_t n) {
    char tmp[4096]; if (path && realpath(path, tmp)) { ctxCopy(out, n, tmp); return; }
    ctxCopy(out, n, path ? path : "");
}
void toUtf8(void*, const char* native, char* out, size_t n) { ctxCopy(out, n, native ? native : ""); }
void fromUtf8(void*, const char* utf8, char* out, size_t n) { ctxCopy(out, n, utf8 ? utf8 : ""); }
void filesGameDir(void* user, char* buf, size_t n) { fileExeDir(user, buf, n); }
int setGameDir(void* user, const char* dir) { auto* s = reinterpret_cast<HostState*>(user); struct stat st{}; if (!dir || stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) return 0; s->gameDir = normalizeSlashes(dir); while (s->gameDir.size() > 1 && s->gameDir.back() == '/') s->gameDir.pop_back(); return 1; }
void userDataDir(void* user, char* buf, size_t n) { auto* s = reinterpret_cast<HostState*>(user); std::string d = s->userDir; if (!d.empty() && d.back() != '/') d += '/'; ctxCopy(buf, n, d); }
void binaryDir(void* user, char* buf, size_t n) { fileExeDir(user, buf, n); }
int nativeWritable(void*, const char* path) { return path && access(path, W_OK) == 0; }

const OpenBGI_Files_t kFiles = [] {
    OpenBGI_Files_t f{};
    f.size = sizeof f;
    f.open = fileOpen; f.close = fileClose; f.read = fileRead; f.write = fileWrite; f.seek = fileSeek;
    f.length = fileLength; f.getTime = fileGetTime; f.setTime = fileSetTime; f.attrs = fileAttrs; f.setAttrs = fileSetAttrs;
    f.remove = fileRemove; f.move = fileMove; f.copy = fileCopy; f.makeDir = fileMakeDir; f.removeDir = fileRemoveDir;
    f.findFirst = fileFindFirst; f.findNext = fileFindNext; f.findClose = fileFindClose;
    f.setCurrentDir = fileSetCurrentDir; f.exeDir = fileExeDir; f.driveType = fileDriveType;
    f.logicalDrives = fileLogicalDrives; f.volumeReady = fileVolumeReady; f.mediaPresent = fileMediaPresent;
    f.specialFolder = fileSpecialFolder; f.windowsDir = fileWindowsDir;
    f.nativeSep = '/'; f.nativeSjis = 0;
    f.nativeOpen = nativeOpen; f.nativeStat = nativeStat; f.nativeMkdir = nativeMkdir; f.nativeRemove = nativeRemove;
    f.nativeList = nativeList; f.nativeAbsolute = nativeAbsolute; f.toUtf8 = toUtf8; f.fromUtf8 = fromUtf8;
    f.gameDir = filesGameDir; f.setGameDir = setGameDir; f.userDataDir = userDataDir; f.binaryDir = binaryDir;
    f.nativeWritable = nativeWritable;
    return f;
}();

// ---- fonts ----
int fontFind(void* user, const char* family, int serif, int, int, OpenBGI_FontFile_t* out) {
    auto* s = reinterpret_cast<HostState*>(user);
    std::vector<std::string> candidates;
    if (!s->fontPath.empty()) candidates.push_back(s->fontPath);
    if (serif) candidates.push_back("/system/fonts/NotoSerifCJK-Regular.ttc");
    candidates.push_back("/system/fonts/NotoSansCJK-Regular.ttc");
    candidates.push_back("/system/fonts/NotoSansCJKsc-Regular.otf");
    candidates.push_back("/system/fonts/NotoSansSC-Regular.otf");
    candidates.push_back("/system/fonts/DroidSansFallbackFull.ttf");
    candidates.push_back("/system/fonts/NotoSansJP-Regular.otf");
    for (auto& c : candidates) {
        if (access(c.c_str(), R_OK) == 0) {
            ctxCopy(out->path, sizeof out->path, c); out->data = nullptr; out->size = 0; out->index = 0;
            return OPENBGI_FONT_FOUND;
        }
    }
    (void)family; return 0;
}
int fontFindChar(void* user, uint32_t cp, int serif, int bold, OpenBGI_FontFile_t* out) {
    return fontFind(user, "", serif, bold, 0, out);
}
const OpenBGI_FontFiles_t kFonts = [] {
    OpenBGI_FontFiles_t f{}; f.size = sizeof f; f.find = fontFind; f.findChar = fontFindChar; return f;
}();

// ---- headless window ----
int winCreate(void*, const char*, int, int, int, int) { return 1; }
void winDestroy(void*) {}
void winShow(void*, int) {}
void winSetTitle(void*, const char*) {}
void winMove(void*, int, int) {}
void winGetRect(void*, int* x, int* y, int* w, int* h) { if (x) *x = 0; if (y) *y = 0; if (w) *w = 1280; if (h) *h = 720; }
int winMinimized(void*) { return 0; }
void winMinimize(void*) {}
void winScreenSize(void*, int* w, int* h) { if (w) *w = 1280; if (h) *h = 720; }
void winFrame(void*, int* fw, int* fh, int* top) { if (fw) *fw = 0; if (fh) *fh = 0; if (top) *top = 0; }
int winSetMode(void*, int, int, int) { return 1; }
void winRestoreMode(void*) {}
void winSetFullscreen(void*, int, int) {}
void winSetWindowed(void*, int, int, int, int) {}
void winSetPicture(void*, int, int) {}
void winCursorShape(void*, int) {}
void winCursorShow(void*, int) {}
void winImeStatus(void*, int) {}
void winDragAccept(void*, int) {}
void winSetResizable(void*, int) {}
void winSetScaling(void* user, int rule) { reinterpret_cast<HostState*>(user)->scaling = rule; }
void winSetIcon(void*, const OpenBGI_Icon*, int) {}
int winDpi(void*) { return 96; }
void winSetAspect(void*, int, int) {}

const OpenBGI_Window_t kWindow = [] {
    OpenBGI_Window_t w{}; w.size = sizeof w;
    w.create = winCreate; w.destroy = winDestroy; w.show = winShow; w.setTitle = winSetTitle;
    w.move = winMove; w.getRect = winGetRect; w.minimized = winMinimized; w.minimize = winMinimize;
    w.screenSize = winScreenSize; w.frame = winFrame; w.setMode = winSetMode; w.restoreMode = winRestoreMode;
    w.setFullscreen = winSetFullscreen; w.setWindowed = winSetWindowed; w.setPicture = winSetPicture;
    w.cursorShape = winCursorShape; w.cursorShow = winCursorShow; w.imeStatus = winImeStatus;
    w.dragAccept = winDragAccept; w.setResizable = winSetResizable; w.setScaling = winSetScaling;
    w.setIcon = winSetIcon; w.dpi = winDpi; w.setAspect = winSetAspect;
    return w;
}();

void answerRequests(HostState* s) {
    if (!s->engine) return;
    OpenBGI_Request_t q{}; q.size = sizeof q;
    while (OpenBGI_NextRequest(s->engine, &q)) {
        int answer = 0;
        if (q.kind == OPENBGI_ASK_MESSAGE) {
            uint32_t buttons = q.u.message.flags & 0xf;
            int second = (q.u.message.flags & OPENBGI_MB_DEFBUTTON2) != 0;
            if (buttons == OPENBGI_MB_YESNO) answer = second ? OPENBGI_IDNO : OPENBGI_IDYES;
            else if (buttons == OPENBGI_MB_RETRYCANCEL || (buttons == OPENBGI_MB_OKCANCEL && second)) answer = OPENBGI_IDCANCEL;
            else answer = OPENBGI_IDOK;
            LOGI("message box: %s", q.u.message.text ? q.u.message.text : "");
            if (q.u.message.text && q.u.message.text[0]) s->lastMessage = q.u.message.text;
        } else if (q.kind == OPENBGI_ASK_GAME_CHOOSER) {
            // 游戏目录里没有顶层 system.arc / ipl._bp 时，引擎会弹出“选择游戏”界面让我们给目录。
            // Android 上直接把它指到当前游戏目录：引擎会自己探测目录里有没有可启动的引导程序。
            OpenBGI_GameChooser_t* l = q.u.chooser.chooser;
            if (l && l->onDirectory) {
                snprintf(l->dir, sizeof l->dir, "%s", s->gameDir.c_str());
                l->onDirectory(s->engine, l);
                LOGI("game chooser probe: launchable=%d status=%s profile=%s", l->launchable, l->status, l->profile);
                if (l->launchable) answer = 1; // 启动
                // 没找到引导程序时再看一层子目录：有些游戏被解压成“外层文件夹/内层游戏目录”的结构。
                if (!l->launchable) {
                    if (DIR* d = opendir(s->gameDir.c_str())) {
                        std::vector<std::string> subs;
                        while (struct dirent* e = readdir(d)) {
                            if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
                            std::string full = s->gameDir + "/" + e->d_name;
                            struct stat st{};
                            if (stat(full.c_str(), &st) == 0 && S_ISDIR(st.st_mode)) subs.emplace_back(full);
                        }
                        closedir(d);
                        std::sort(subs.begin(), subs.end());
                        for (const auto& sub : subs) {
                            if (sub.size() >= sizeof l->dir) continue;
                            snprintf(l->dir, sizeof l->dir, "%s", sub.c_str());
                            l->onDirectory(s->engine, l);
                            LOGI("game chooser subdir %s: launchable=%d status=%s profile=%s", sub.c_str(), l->launchable, l->status, l->profile);
                            if (l->launchable) { answer = 1; break; }
                        }
                    }
                }
                if (!l->launchable) {
                    if (l->status[0]) s->startInfo = l->status;
                    answer = 0;
                }
            } else {
                answer = 0;
            }
        } else if (q.kind == OPENBGI_ASK_PROFILE) {
            if (q.u.profile.surname) snprintf(q.u.profile.surname, 0x100, "Player");
            if (q.u.profile.givenName) snprintf(q.u.profile.givenName, 0x100, "");
            if (q.u.profile.nickname) snprintf(q.u.profile.nickname, 0x100, "Player");
            if (q.u.profile.pronoun) snprintf(q.u.profile.pronoun, 0x100, "they");
            answer = 1;
        } else {
            answer = 0;
        }
        OpenBGI_Answer(s->engine, q.id, answer);
    }
}

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeOpen(JNIEnv* env, jclass,
        jstring game_dir, jstring user_dir, jstring font_path, jstring cmd_line, jstring log_path) {
    auto* s = new HostState();
    s->gameDir = jstr(env, game_dir);
    while (s->gameDir.size() > 1 && s->gameDir.back() == '/') s->gameDir.pop_back();
    s->userDir = jstr(env, user_dir);
    s->fontPath = jstr(env, font_path);
    std::string cmd = jstr(env, cmd_line);
    struct stat st{};
    if (stat(s->gameDir.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) { delete s; return 0; }

    // 日志文件：stderr/stdout 都指过去，引擎与宿主写在同一份里（应用里的“日志”按钮看它）
    std::string logPath = jstr(env, log_path);
    CloseLogFile(); // 万一上一局没有正常收尾
    if (!logPath.empty()) {
        FILE* lf = fopen(logPath.c_str(), "w");
        if (lf) {
            fflush(stdout);
            fflush(stderr);
            g_savedOut = dup(STDOUT_FILENO);
            g_savedErr = dup(STDERR_FILENO);
            setvbuf(lf, nullptr, _IOLBF, 0);
            dup2(fileno(lf), STDOUT_FILENO);
            dup2(fileno(lf), STDERR_FILENO);
            g_logFile = lf;
            g_logReady = true;
        }
    }
    LOGI("OpenBGI host start: game=%s user=%s cmd=%s", s->gameDir.c_str(), s->userDir.c_str(), cmd.c_str());
    { // 游戏目录清单：一眼能看出 data01000.arc / system.arc / sysprg.arc 到底在不在、多大
        if (DIR* d = opendir(s->gameDir.c_str())) {
            std::vector<std::string> lines;
            while (struct dirent* e = readdir(d)) {
                if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
                std::string full = s->gameDir + "/" + e->d_name;
                struct stat es{};
                char buf[1600];
                if (stat(full.c_str(), &es) == 0 && S_ISDIR(es.st_mode))
                    snprintf(buf, sizeof buf, "  dir  %s", e->d_name);
                else
                    snprintf(buf, sizeof buf, "  %10lld  %s", (long long)es.st_size, e->d_name);
                lines.emplace_back(buf);
            }
            closedir(d);
            std::sort(lines.begin(), lines.end());
            LOGI("game dir listing (%zu entries):", lines.size());
            for (const auto& l : lines) LOGF("%s", l.c_str());
        } else {
            LOGE("game dir not listable: %s", s->gameDir.c_str());
        }
    }

    OpenBGI_Host_t host{}; host.size = sizeof host; host.api = OPENBGI_API_VERSION;
    host.user = s;
    host.ticksMs = ticksMs; host.perfNs = perfNs; host.localTime = localTime;
    host.textEncoding = textEncoding;
    host.files = &kFiles; host.fontFiles = &kFonts; host.window = &kWindow;
    // 让引擎把游戏内对话框/文本输入直接画进画面（触摸可点），
    // 只有无画面时的启动/错误消息框才由 answerRequests 处理。
    host.caps = 0;
    s->engine = OpenBGI_New(&host);
    if (!s->engine) { LOGE("OpenBGI_New failed"); delete s; return 0; }
    int rc = OpenBGI_Start(s->engine, cmd.c_str());
    LOGI("OpenBGI_Start rc=%d game=%s cmd=%s", rc, s->gameDir.c_str(), cmd.c_str());
    // 引擎把"窗口是否处于激活状态"当成是否接受鼠标/键盘输入、时钟是否走的前提
    // （多数游戏的脚本每帧都查 "80 0F"）。这里的窗口由宿主托管且一定在前台，
    // 所以启动成功后立刻报告获得焦点；之后随 Activity 的前后台/焦点变化同步。
    if (rc == OPENBGI_RUNNING) OpenBGI_Focus(s->engine, 1);
    if (rc != OPENBGI_RUNNING && s->startInfo.empty())
        s->startInfo = "OpenBGI_Start rc=" + std::to_string(rc);
    return reinterpret_cast<jlong>(s);
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeTick(JNIEnv* env, jclass, jlong ptr,
        jobject bitmap, jint delta_ms) {
    auto* s = reinterpret_cast<HostState*>(ptr);
    if (!s || !s->engine) return -1;
    s->now += (uint32_t)(delta_ms < 0 ? 0 : delta_ms);
    answerRequests(s);
    // 触摸排队的鼠标事件：指针已经先送到，按下在一帧后送达，抬起再隔一帧
    if (s->downPending && !s->downDelivered && s->frameNo >= s->downAtFrame) {
        OpenBGI_Button(s->engine, 0, 1, s->downX, s->downY, 0);
        s->downPending = 0;
        s->downDelivered = 1;
        s->downFrame = s->frameNo;
    }
    if (s->upPending && s->downDelivered && s->frameNo > s->downFrame) {
        OpenBGI_Button(s->engine, 0, 0, s->upX, s->upY, 0);
        s->upPending = 0;
        s->downDelivered = 0;
    }
    OpenBGI_Frame_t f{}; f.size = sizeof f;
    int rc = OpenBGI_RunFrame(s->engine, &f);
    s->frameNo++;
    if (rc != OPENBGI_RUNNING) {
        LOGI("OpenBGI_RunFrame ended rc=%d lastMessage=%s", rc, s->lastMessage.c_str());
        return 2;
    }
    OpenBGI_PumpEvents(s->engine);
    answerRequests(s);
    bool published = false;
    if (f.pixels && f.width > 0 && f.height > 0 && (f.bpp == 32 || f.bpp == 16) &&
        (f.changes != 0 || f.presented)) {
        size_t npix = (size_t)f.width * f.height;
        if (s->width != f.width || s->height != f.height) {
            s->rgba.resize(npix * 4); s->width = f.width; s->height = f.height; s->newFrame = true;
        }
        const uint8_t* src = f.pixels;
        uint8_t* dst = s->rgba.data();
        if (f.bpp == 32) {
            for (size_t i = 0; i < npix; ++i) {
                dst[i * 4 + 0] = src[i * 4 + 2]; dst[i * 4 + 1] = src[i * 4 + 1];
                dst[i * 4 + 2] = src[i * 4 + 0]; dst[i * 4 + 3] = 0xFF;
            }
        } else {
            const uint16_t* p16 = reinterpret_cast<const uint16_t*>(src);
            for (size_t i = 0; i < npix; ++i) {
                uint16_t v = p16[i];
                dst[i * 4 + 0] = (uint8_t)(((v >> 10) & 31) * 255 / 31);
                dst[i * 4 + 1] = (uint8_t)(((v >> 5) & 31) * 255 / 31);
                dst[i * 4 + 2] = (uint8_t)((v & 31) * 255 / 31); dst[i * 4 + 3] = 0xFF;
            }
        }
        published = true;
        if (bitmap) {
            AndroidBitmapInfo info{};
            if (AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
                info.width == (uint32_t)f.width && info.height == (uint32_t)f.height &&
                info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
                void* px = nullptr;
                if (AndroidBitmap_lockPixels(env, bitmap, &px) == ANDROID_BITMAP_RESULT_SUCCESS) {
                    for (int y = 0; y < f.height; ++y)
                        memcpy((uint8_t*)px + y * info.stride, dst + (size_t)y * f.width * 4, (size_t)f.width * 4);
                    AndroidBitmap_unlockPixels(env, bitmap);
                    s->newFrame = false;
                }
            }
        }
    }
    if (bitmap && s->newFrame && !s->rgba.empty() && s->width > 0 && s->height > 0) {
        AndroidBitmapInfo info{};
        if (AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.width == (uint32_t)s->width && info.height == (uint32_t)s->height &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
            void* px = nullptr;
            if (AndroidBitmap_lockPixels(env, bitmap, &px) == ANDROID_BITMAP_RESULT_SUCCESS) {
                for (int y = 0; y < s->height; ++y)
                    memcpy((uint8_t*)px + y * info.stride, s->rgba.data() + (size_t)y * s->width * 4, (size_t)s->width * 4);
                AndroidBitmap_unlockPixels(env, bitmap);
                s->newFrame = false;
                published = true;
            }
        }
    }
    return published || f.textInput ? 1 : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeWidth(JNIEnv*, jclass, jlong ptr) {
    auto* s = reinterpret_cast<HostState*>(ptr); return s ? s->width : 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeHeight(JNIEnv*, jclass, jlong ptr) {
    auto* s = reinterpret_cast<HostState*>(ptr); return s ? s->height : 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeKey(JNIEnv*, jclass, jlong ptr, jint vk, jboolean down) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_Key(s->engine, vk, down ? 1 : 0, 0); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativePointer(JNIEnv*, jclass, jlong ptr, jint x, jint y) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_Pointer(s->engine, x, y); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeButton(JNIEnv*, jclass, jlong ptr, jint button, jboolean down, jint x, jint y) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    if (down) {
        // 指针先到位；按下排到下一帧，让引擎的脚本先跑一遍"指针在这一格"的悬浮判定
        OpenBGI_Pointer(s->engine, x, y);
        s->downX = x; s->downY = y;
        s->upPending = 0;
        if (s->downDelivered) { // 上一次按下还没抬起：先补抬起，避免状态粘连
            OpenBGI_Button(s->engine, button, 0, x, y, 0);
            s->downDelivered = 0;
        }
        s->downPending = 1;
        s->downAtFrame = s->frameNo + 1;
    } else {
        s->upX = x; s->upY = y;
        s->upPending = 1;
        if (s->downPending && !s->downDelivered) {
            // 极快的点按：按下都还没送达，抬手后直接按顺序补齐
        }
    }
    // 鼠标按键状态一次只跟踪左键，其余交给引擎的键状态
    (void)button;
    return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeFocus(JNIEnv*, jclass, jlong ptr, jboolean active) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_Focus(s->engine, active ? 1 : 0); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeWheel(JNIEnv*, jclass, jlong ptr, jint delta) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_Wheel(s->engine, delta); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeText(JNIEnv* env, jclass, jlong ptr, jstring text) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    std::string t = jstr(env, text); OpenBGI_Text(s->engine, t.c_str()); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeAudioRead(JNIEnv* env, jclass, jlong ptr, jobject buffer, jint frames) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine || !buffer) return 0;
    void* addr = env->GetDirectBufferAddress(buffer);
    if (!addr) return 0;
    return OpenBGI_AudioRead(s->engine, static_cast<int16_t*>(addr), frames);
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeSetAudioLead(JNIEnv*, jclass, jlong ptr, jint ms) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_SetAudioLead(s->engine, ms); return 0;
}
extern "C" JNIEXPORT jint JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeRunAudio(JNIEnv*, jclass, jlong ptr) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s || !s->engine) return -1;
    OpenBGI_RunAudio(s->engine); return 0;
}
extern "C" JNIEXPORT void JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeDestroy(JNIEnv*, jclass, jlong ptr) {
    auto* s = reinterpret_cast<HostState*>(ptr); if (!s) return;
    if (s->engine) { OpenBGI_Stop(s->engine); answerRequests(s); OpenBGI_Delete(s->engine); s->engine = nullptr; }
    delete s;
    CloseLogFile();
}

// 引擎的最近消息（消息框文本 / 启动状态），给界面在“游戏已结束”时显示原因。
// 引擎消息是 Shift-JIS，这里只保留 ASCII 可见字符，非 ASCII 替换成 '?'。
extern "C" JNIEXPORT jstring JNICALL
Java_io_entisgls_launcher_sdl_OpenBgiHost_nativeLastMessage(JNIEnv* env, jclass, jlong ptr) {
    auto* s = reinterpret_cast<HostState*>(ptr);
    if (!s) return nullptr;
    std::string msg = s->lastMessage.empty() ? s->startInfo : s->lastMessage;
    if (msg.empty()) return nullptr;
    std::string safe;
    safe.reserve(msg.size());
    for (unsigned char c : msg) safe.push_back(c >= 0x20 && c < 0x7f ? (char)c : (c == '\n' || c == '\r' || c == '\t') ? ' ' : '?');
    return env->NewStringUTF(safe.c_str());
}
