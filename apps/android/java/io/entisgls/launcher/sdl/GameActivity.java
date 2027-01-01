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
import org.libsdl.app.SDLActivity;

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
            // Touch decorView first so DecorView is installed. On Android 16,
            // getInsetsController() throws NullPointerException when mDecor is null
            // before setContentView.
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
            // EGLS: the EXE chosen on the launch screen (--config).
            // When the launch screen's "launch EXE" picked a .exe (for example a.exe to b.exe),
            // read the IDR_COTOMI launch config embedded in that EXE. With none chosen, the
            // native side auto-detects. A translation EXE is only a small loader with no
            // embedded config, and reading it directly fails with "file load failed"; in that
            // case read the config from the matching original EXE instead.
            String gameExe = getIntent().getStringExtra("game_exe");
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
