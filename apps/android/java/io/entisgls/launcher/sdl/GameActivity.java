package io.entisgls.launcher.sdl;

import android.media.AudioManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import io.entisgls.sdl3.SDLActivity;

/** SDL owns rendering, input, audio and lifecycle; this class supplies paths and orientation policy. */
public final class GameActivity extends SDLActivity {
    private DocumentTreeAccess documentTreeAccess;
    /** Called by native code after SDL has obtained getArguments(). */
    public DocumentTreeAccess getDocumentTreeAccess() { return documentTreeAccess; }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        applyImmersiveFullscreen();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Immersive mode is dropped whenever the system takes focus (incoming
        // call, notification shade, rotation), so restore it on every regaining.
        if (hasFocus) applyImmersiveFullscreen();
    }

    /** Hide the status/navigation bars and let the game surface fill the screen. */
    private void applyImmersiveFullscreen() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // 先取 decorView 触发 DecorView 安装，避免 Android 16 在 setContentView
            // 之前调用 getInsetsController() 时因 mDecor 为空抛出 NullPointerException。
            android.view.View decor = getWindow().getDecorView();
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller == null) controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
            return;
        }
        getWindow().getDecorView().setSystemUiVisibility(
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override protected String[] getLibraries() {
        return new String[] { "c++_shared", "SDL3", "main" };
    }

    @Override public void setOrientationBis(int width, int height, boolean resizable, String hint) {
        // SDL maps these two-sided hints to USER_LANDSCAPE/USER_PORTRAIT, which
        // respect the system rotation lock. A game's content aspect instead
        // chooses the axis; the sensor can still select either side of it.
        if (width > 1 && height > 1 && "LandscapeLeft LandscapeRight".equals(hint))
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        else if (width > 1 && height > 1 && "Portrait PortraitUpsideDown".equals(hint))
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        else super.setOrientationBis(width, height, resizable, hint);
    }

    @Override protected void main() {
        try { super.main(); }
        catch (IllegalStateException error) {
            // A provider can disappear between the launcher's readiness check
            // and this SDL thread. Let SDL return to the library gracefully.
            android.util.Log.e("EntisGLS", "Cannot start selected game", error);
            runOnUiThread(() -> Toast.makeText(getApplicationContext(),
                "无法启动游戏：" + error.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    @Override protected String[] getArguments() {
        try {
            File local = ResourceStore.localRoot(this);
            ResourceStore.Game game = ResourceStore.game(this, getIntent().getStringExtra("game_id"));
            final boolean traceFileIo = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && getIntent().getBooleanExtra("trace_file_io", false);
            documentTreeAccess = game.tree == null ? null : new DocumentTreeAccess(this, game.tree, traceFileIo);
            ArrayList<String> arguments = new ArrayList<>(Arrays.asList(
                "--game-dir", game.directory.getAbsolutePath(),
                "--storage-dir", ResourceStore.storageRoot(this).getAbsolutePath(),
                "--local-dir", local.getAbsolutePath()));
            // --- EGLS: per-game Windows registry file -----------------------
            // The self-developed registry (advapi32.dll exports) persists each
            // game's key/value tree as a plain-text .reg file in app storage.
            File registryDirectory = new File(local, "registry");
            if (!registryDirectory.isDirectory() && !registryDirectory.mkdirs())
                android.util.Log.w("EGLS", "Cannot create registry directory " + registryDirectory);
            arguments.add("--registry-file");
            arguments.add(new File(registryDirectory, game.id + ".reg").getAbsolutePath());
            // --- EGLS: 启动页选择的 EXE（--config）----------------------------
            // 启动页「启动 EXE」选了某个 .exe（例如从 a.exe 切到 b.exe）时，
            // 直接读取这个 EXE 内嵌的 IDR_COTOMI 启动配置；不选则由原生自动识别。
            String gameExe = getIntent().getStringExtra("game_exe");
            // 汉化配套补丁（euphoria_sc.pack / .dll）：汉化 EXE 只是小加载器、
            // 没有内嵌启动配置时，直接读它会报「文件加载失败」。这种情况改读
            // 原版 EXE 的配置，再用 --patch-archive 把汉化包注入为最高优先级
            // 资源，汉化覆盖原版，而不是上赶着启动原版。
            String patch = getIntent().getStringExtra("game_patch");
            String patchOriginal = getIntent().getStringExtra("game_patch_original");
            boolean hasPatchPack = patch != null && (patch.contains(".pack") || patch.contains(".noa"));
            String configExe = gameExe;
            if (hasPatchPack && patchOriginal != null && !patchOriginal.isEmpty()) {
                configExe = patchOriginal;
            }
            if (configExe != null && !configExe.isEmpty() && !configExe.contains("/")
                    && !configExe.contains("\\") && !configExe.contains("..")) {
                arguments.add("--config");
                arguments.add(new File(game.directory, configExe).getAbsolutePath());
            }
            if (patch != null) {
                for (String companion : patch.split(",")) {
                    String name = companion.trim();
                    String lower = name.toLowerCase(java.util.Locale.ROOT);
                    if ((lower.endsWith(".pack") || lower.endsWith(".noa"))
                            && !name.contains("/") && !name.contains("..")) {
                        arguments.add("--patch-archive");
                        arguments.add(name);
                    }
                }
            }
            // --- EGLS: engine settings from the settings page -----------------
            // Renderer, HUD, frame limiter and log overlay are owned by the
            // native runtime; the launcher only stores them in "egls_engine".
            // (No virtual mouse / touchpad arguments any more: touch input goes
            // straight to the engine and physical keyboards, mice and gamepads
            // are handled natively by SDL.)
            // 渲染器切换已从界面删除：原生侧固定走 OpenGL ES 通道，
            // 因此这里不再传 --renderer（传了也只会被当成默认值）。
            // 引擎设置按游戏独立存放（egls_engine_<id>），互不影响。
            android.content.SharedPreferences engine =
                getSharedPreferences("egls_engine_" + game.id, MODE_PRIVATE);
            arguments.add("--hud");
            arguments.add(engine.getBoolean("hud", false) ? "1" : "0");
            // 帧数限制：开关关闭时传 0（不限帧），开启时传用户选的上限。
            int fpsLimit = Math.max(1, Math.min(240, engine.getInt("fps_limit", 60)));
            arguments.add("--fps-limit");
            arguments.add(Integer.toString(engine.getBoolean("fps_enabled", true) ? fpsLimit : 0));
            arguments.add("--log-overlay");
            arguments.add(engine.getBoolean("log_overlay", false) ? "1" : "0");
            // 启动日志：原生侧把每行日志镜像到 files/logs/last-run.log，
            // 设置 →「启动日志」直接读它，启动失败时不用再装别的工具。
            File logDirectory = new File(local, "logs");
            if (!logDirectory.isDirectory() && !logDirectory.mkdirs())
                android.util.Log.w("EGLS", "Cannot create log directory " + logDirectory);
            arguments.add("--log-file");
            arguments.add(new File(logDirectory, "last-run.log").getAbsolutePath());
            // --- EGLS: 自定义字体 --------------------------------------------
            // Win64x 原生运行时把用户导入的字体注册为字体回退链：优先用户
            // 字体，缺失字形再回落到原来的 CJK 字体（--user-font，可重复）。
            // 这里直接读 CustomFont 保存的偏好（"egls_font"），避免依赖 Kotlin。
            String userFontPath = getSharedPreferences("egls_font", MODE_PRIVATE)
                .getString("path", null);
            if (userFontPath != null) {
                File userFont = new File(userFontPath);
                if (userFont.isFile()) {
                    arguments.add("--user-font");
                    arguments.add(userFont.getAbsolutePath());
                }
            }
            String psbKey = PsbKeySettings.read(this, game.id);
            if (psbKey != null) {
                arguments.add("--psb-key");
                arguments.add(psbKey);
            }
            if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                if (traceFileIo) arguments.add("--trace-file-io");
                String probe = getIntent().getStringExtra("probe");
                if (Arrays.asList("self-test", "window-probe", "emote-probe", "image-export-probe", "opening-probe").contains(probe))
                    arguments.add("--" + probe);
                int exitAfter = getIntent().getIntExtra("exit_after", 0);
                if (exitAfter > 0 && exitAfter <= 300) {
                    arguments.add("--exit-after"); arguments.add(Integer.toString(exitAfter));
                }
                if (getIntent().hasExtra("capture_after")) {
                    int captureAfter = getIntent().getIntExtra("capture_after", -1);
                    if (captureAfter >= 0 && captureAfter <= 300) {
                        arguments.add("--capture-frame"); arguments.add(new File(local, "sdl-frame.png").getAbsolutePath());
                        arguments.add("--capture-after"); arguments.add(Integer.toString(captureAfter));
                    }
                }
            }
            return arguments.toArray(new String[0]);
        } catch (IOException error) {
            // The launcher checks these paths before starting SDL. A storage
            // disappearance must be reported rather than using another root.
            throw new IllegalStateException(error.getMessage(), error);
        }
    }
}
