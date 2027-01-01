package org.yuris.kernel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shell-side presenter for the kernel DIALOG queue. This is the reference
 * implementation and can be replaced as a whole.
 *
 * <p>The kernel only owns the facts: {@link NativeHost#nativePendingDialogs()}
 * returns {@code {"protocol":1,"dialogs":[...]}} as JSON (empty string means
 * none), and {@link NativeHost#nativeAnswerDialog(long, int, String)} answers.
 * Any Android shell can draw the same JSON itself (Compose, in-game canvas,
 * system dialogs) as long as it follows three rules:
 *
 * <ul>
 *   <li>{@code buttons} are 1-based semantic roles (ok/cancel/yes/no); the
 *       shell localizes the label. The answer sends back the index
 *       (1..N), not the role name.</li>
 *   <li>When {@code input=true} the text must be returned too. A failed
 *       encoding returns ERR and the shell should keep the input box open so
 *       the user can edit it.</li>
 *   <li>Show one dialog at a time (the official MessageBox is modal). Queue
 *       the rest.</li>
 * </ul>
 *
 * <p>This implementation uses the platform {@link AlertDialog} with an
 * explicit dialog theme. {@code MainActivity} uses
 * {@code Theme.Black.NoTitleBar.Fullscreen}, so AppCompat Builder cannot be
 * used directly (a missing AppCompat theme crashes), and no Material
 * dependency is pulled in.
 */
final class DialogPresenter {
    static final String TAG = "yu-dialog";
    /** JSON contract version. An unknown version is logged and skipped, fields are not guessed. */
    private static final int PROTOCOL = 1;

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Current snapshot, in JSON order. */
    private final Map<Long, Spec> pending = new LinkedHashMap<>();
    /** Queue of dialogs not shown yet; the current dialog is not in it. */
    private final ArrayDeque<Spec> order = new ArrayDeque<>();
    /** Ids already answered successfully: don't show them again while the snapshot catches up. */
    private final Set<Long> answered = new HashSet<>();
    private Spec current;
    private AlertDialog dialog;
    private boolean destroyed;
    /** One-shot callback fired when the queue empties (the failure screen waits on it before returning). */
    private Runnable allDismissed;
    private boolean allDismissedFired;
    /**
     * Whether at least one dialog has been seen yet.
     *
     * <p>The failure path installs the "all confirmed" callback right after
     * {@code publish()}. If the callback fired on {@code pending.isEmpty()}
     * alone, it would fire before the first snapshot arrives (or when the JSON
     * is empty), finishing the Activity early. The user would see the error
     * dialog flash and land back on the config page.
     */
    private boolean sawPending;

    DialogPresenter(Activity activity) {
        this.activity = activity;
    }

    /**
     * Registers the "all dialogs confirmed" callback. Registering again
     * replaces the old one, and it fires immediately if the queue is already
     * empty.
     *
     * <p>The render thread also calls this (start and tick failure paths), so
     * it hops to the UI thread to stay in the same message queue order as
     * {@link #publish(String)}.
     */
    void setAllDismissedListener(Runnable callback) {
        main.post(() -> {
            allDismissed = callback;
            allDismissedFired = false;
            maybeNotifyAllDismissed();
        });
    }

    private void maybeNotifyAllDismissed() {
        if (destroyed || allDismissed == null || allDismissedFired || !sawPending) {
            return;
        }
        if (current != null || !pending.isEmpty() || !order.isEmpty()) {
            return;
        }
        allDismissedFired = true;
        Runnable callback = allDismissed;
        allDismissed = null;
        main.post(callback);
    }

    /**
     * Publishes the latest snapshot. Called on the render thread; the work is
     * posted to the UI thread.
     *
     * @param json JSON from the kernel; an empty string means no pending dialogs.
     */
    void publish(String json) {
        final String snapshot = json == null ? "" : json;
        main.post(() -> apply(snapshot));
    }

    /** Activity destroyed: close the current dialog and drop the queue. Safe from any thread. */
    void dismissAll() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissNow();
        } else {
            main.post(this::dismissNow);
        }
    }

    private void dismissNow() {
        destroyed = true;
        dismissCurrent();
        pending.clear();
        order.clear();
        answered.clear();
    }

    // UI thread

    private void apply(String json) {
        if (destroyed || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        Map<Long, Spec> next = new LinkedHashMap<>();
        if (!json.isEmpty()) {
            try {
                JSONObject root = new JSONObject(json);
                int protocol = root.optInt("protocol", 0);
                if (protocol != PROTOCOL) {
                    Log.w(TAG, "未知 DIALOG 协议 " + protocol + "，忽略本次快照");
                    return;
                }
                JSONArray dialogs = root.optJSONArray("dialogs");
                if (dialogs != null) {
                    for (int i = 0; i < dialogs.length(); i++) {
                        JSONObject obj = dialogs.optJSONObject(i);
                        if (obj == null) {
                            continue;
                        }
                        Spec spec = Spec.from(obj);
                        if (spec == null || answered.contains(spec.id)) {
                            continue;
                        }
                        next.put(spec.id, spec);
                    }
                }
            } catch (JSONException error) {
                // The generator always emits valid JSON. A parse failure means
                // the contract implementation has a bug: log it, but never let
                // it leave game input locked forever.
                Log.e(TAG, "DIALOG JSON 解析失败: " + error + " json=" + json);
                return;
            }
        }

        pending.clear();
        pending.putAll(next);
        if (!next.isEmpty()) {
            sawPending = true;
            // A new failure or script dialog arrived: re-arm the "all cleared"
            // callback that may have fired before.
            allDismissedFired = false;
        }
        // Forget answered ids once they leave the snapshot. DIALOG ids only
        // increase, but there is no reason to accumulate them in a long session.
        answered.retainAll(next.keySet());

        // The current dialog left the snapshot (answered, game over, session
        // rebuilt): close it.
        if (current != null && !pending.containsKey(current.id)) {
            dismissCurrent();
        }
        rebuildOrder();
        if (current == null) {
            showNext();
        }
        maybeNotifyAllDismissed();
    }

    private void rebuildOrder() {
        order.clear();
        for (Spec spec : pending.values()) {
            if (current == null || spec.id != current.id) {
                order.add(spec);
            }
        }
    }

    private void showNext() {
        if (destroyed || current != null) {
            return;
        }
        while (!order.isEmpty()) {
            Spec spec = order.poll();
            if (spec == null || answered.contains(spec.id) || !pending.containsKey(spec.id)) {
                continue;
            }
            show(spec);
            return;
        }
        maybeNotifyAllDismissed();
    }

    private void show(Spec spec) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        // The app itself is dark (config and game screens), so the dialog uses
        // the dark DeviceDefault theme rather than a bright popup over a dark
        // UI. It stays a platform dialog: no Material theme dependency
        // (MainActivity uses a non-AppCompat theme).
        AlertDialog.Builder builder = new AlertDialog.Builder(
                activity, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        if (!spec.caption.isEmpty()) {
            builder.setTitle(spec.caption);
        }
        if (!spec.text.isEmpty()) {
            builder.setMessage(spec.text);
        }
        int icon = iconRes(spec.icon);
        if (icon != 0) {
            builder.setIcon(icon);
        }

        // Buttons must be created through the builder first: AlertDialog only
        // creates a button when its label is set. The real click handler is
        // installed after show so an ERR can keep the dialog open.
        if (spec.roles.length >= 1) {
            builder.setPositiveButton(label(spec.roles[0]), null);
        }
        if (spec.roles.length >= 2) {
            builder.setNegativeButton(label(spec.roles[1]), null);
        }
        if (spec.roles.length >= 3) {
            builder.setNeutralButton(label(spec.roles[2]), null);
        }

        EditText inputBox = null;
        if (spec.input) {
            inputBox = new EditText(activity);
            inputBox.setSingleLine(true);
            inputBox.setInputType(InputType.TYPE_CLASS_TEXT);
            if (spec.inputLimit > 0) {
                inputBox.setFilters(new InputFilter[] {
                        new InputFilter.LengthFilter(spec.inputLimit)
                });
            }
            inputBox.setText(spec.defaultInput);
            inputBox.setSelection(inputBox.getText().length());
            inputBox.setSelectAllOnFocus(true);
            inputBox.setImeOptions(EditorInfo.IME_ACTION_DONE);
            FrameLayout container = new FrameLayout(activity);
            int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
            container.setPadding(pad, 0, pad, 0);
            container.addView(inputBox, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            builder.setView(container);
        }
        final EditText input = inputBox;

        final AlertDialog created = builder.create();
        created.setCanceledOnTouchOutside(false);
        // Official semantics: Esc/Back only cancels a combination that has a
        // Cancel role. MB_OK and MB_YESNO ignore cancellation (button order
        // table in `yu_rt/src/dialog.rs`).
        final int cancelIndex = cancelIndex(spec.roles);
        created.setCancelable(cancelIndex != 0);
        created.setOnCancelListener((DialogInterface ignored) -> {
            if (cancelIndex == 0) {
                return;
            }
            boolean accepted = answer(spec, cancelIndex, input);
            // Dialog.cancel() dismisses after this callback returns. On success
            // answer() has already cleaned up. On failure (ERR) the state must
            // be cleared and the dialog shown again here, otherwise the
            // snapshot is unchanged, the shell publishes nothing new, and the
            // game stays stuck in dialog input suppression.
            if (!accepted) {
                dismissCurrent();
                main.post(() -> {
                    if (!destroyed && current == null && pending.containsKey(spec.id)) {
                        show(spec);
                    }
                });
            } else if (current != null && current.id == spec.id) {
                // answer() returned early because this is no longer the current
                // dialog, or a similar edge case: clear the stale state.
                dismissCurrent();
            }
        });
        if (input != null) {
            // Must be set before show so the soft keyboard appears with the dialog.
            created.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        created.setOnShowListener((DialogInterface ignored) -> {
            bindButtons(created, spec, input);
            if (input != null) {
                input.requestFocus();
                input.setOnEditorActionListener((view, actionId, event) -> {
                    boolean done = actionId == EditorInfo.IME_ACTION_DONE
                            || (event != null
                                && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                && event.getAction() == KeyEvent.ACTION_DOWN);
                    if (done) {
                        answer(spec, 1, input);
                        return true;
                    }
                    return false;
                });
            } else if (spec.defaultButton >= 1
                    && spec.defaultButton <= spec.roles.length) {
                Button defaultButton = created.getButton(whichButton(spec.defaultButton));
                if (defaultButton != null) {
                    defaultButton.requestFocus();
                }
            }
        });
        // Hardware keyboard: Enter triggers the default button at the dialog
        // level too. A focused button does not fire twice because Dialog's
        // OnKeyListener only sees keys the View did not consume.
        created.setOnKeyListener((DialogInterface ignored, int keyCode, KeyEvent event) -> {
            if (input == null
                    && keyCode == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN
                    && spec.defaultButton >= 1
                    && spec.defaultButton <= spec.roles.length) {
                Button defaultButton = created.getButton(whichButton(spec.defaultButton));
                if (defaultButton != null) {
                    defaultButton.performClick();
                    return true;
                }
            }
            return false;
        });
        // Register before show: if accessibility or a hardware keyboard answers
        // right after bindButtons() in the OnShowListener, answer() must
        // already see current.
        current = spec;
        dialog = created;
        try {
            created.show();
        } catch (RuntimeException error) {
            // The window token can go stale while the Activity is finishing
            // (BadTokenException). Don't let it crash the UI thread. Retry in
            // half a second if the Activity is still alive; when it is
            // finishing, onDestroy sets destroyed and the retry gives up.
            current = null;
            dialog = null;
            Log.w(TAG, "DIALOG#" + spec.id + " 无法呈现: " + error);
            if (!destroyed && !activity.isFinishing() && !activity.isDestroyed()) {
                main.postDelayed(() -> {
                    if (!destroyed && current == null && pending.containsKey(spec.id)) {
                        show(spec);
                    }
                }, 500);
            }
            return;
        }
        Log.i(TAG, "DIALOG#" + spec.id + " 呈现 buttons=" + TextUtils.join(",", spec.roles)
                + " input=" + spec.input + " caption=" + spec.caption);
    }

    private void bindButtons(AlertDialog created, Spec spec, EditText input) {
        int count = Math.min(spec.roles.length, 3);
        for (int index = 1; index <= count; index++) {
            Button button = created.getButton(whichButton(index));
            if (button == null) {
                continue;
            }
            final int answerIndex = index;
            button.setOnClickListener(view -> answer(spec, answerIndex, input));
        }
    }

    /**
     * Answers and closes. Returns {@code false} on {@code ERR:} (input not
     * representable in CP932, button index out of range, stale snapshot).
     *
     * <p>A normal button click does not dismiss the dialog automatically, so
     * keeping it open on ERR is enough. A Back-key cancel is dismissed by the
     * platform after the callback, so the cancel path decides whether to show
     * the dialog again.
     *
     * @return {@code true} if accepted or nothing to do; {@code false} if the kernel rejected it
     */
    private boolean answer(Spec spec, int button, EditText input) {
        if (current == null || current.id != spec.id || answered.contains(spec.id)) {
            return true;
        }
        String text = input == null ? null : input.getText().toString();
        String result;
        try {
            result = NativeHost.nativeAnswerDialog(spec.id, button, text);
        } catch (Throwable error) {
            Log.e(TAG, "nativeAnswerDialog 调用失败", error);
            return false;
        }
        if (result != null && result.startsWith("ERR")) {
            Log.w(TAG, "DIALOG#" + spec.id + " 回答被拒: " + result);
            Toast.makeText(activity, result, Toast.LENGTH_LONG).show();
            return false;
        }
        if (result == null || result.isEmpty()) {
            // Only happens when JNI string allocation fails; the answer itself
            // may already be queued, so treat it as success.
            Log.w(TAG, "DIALOG#" + spec.id + " nativeAnswerDialog 返回空串");
        }
        answered.add(spec.id);
        pending.remove(spec.id);
        dismissCurrent();
        Log.i(TAG, "DIALOG#" + spec.id + " answered button=" + button);
        // Post the next show to the next UI loop turn, so a new window is not
        // created inside the dismiss callback.
        main.post(this::showNext);
        return true;
    }

    private void dismissCurrent() {
        current = null;
        AlertDialog closing = dialog;
        dialog = null;
        if (closing != null) {
            try {
                closing.dismiss();
            } catch (IllegalArgumentException ignored) {
                // The window token can go stale after the Activity is destroyed; nothing left to do.
            }
        }
    }

    // Mapping tables

    /** 1-based index to AlertDialog button slot. */
    private static int whichButton(int index) {
        switch (index) {
            case 1:
                return DialogInterface.BUTTON_POSITIVE;
            case 2:
                return DialogInterface.BUTTON_NEGATIVE;
            case 3:
                return DialogInterface.BUTTON_NEUTRAL;
            default:
                return DialogInterface.BUTTON_POSITIVE;
        }
    }

    /**
     * Button label. This is the shell's choice: the official MessageBox uses
     * these labels on Japanese Windows, and desktop egui matches them. To use
     * the system language or Chinese, only this method changes.
     */
    private static String label(String role) {
        switch (role) {
            case "ok":
                return "OK";
            case "cancel":
                return "キャンセル";
            case "yes":
                return "はい";
            case "no":
                return "いいえ";
            default:
                return role;
        }
    }

    /** Only an explicit cancel role responds to Back (`yes_no` does not). */
    private static int cancelIndex(String[] roles) {
        for (int i = 0; i < roles.length; i++) {
            if ("cancel".equals(roles[i])) {
                return i + 1;
            }
        }
        return 0;
    }

    private static int iconRes(String icon) {
        switch (icon) {
            case "information":
                return android.R.drawable.ic_dialog_info;
            case "question":
                return android.R.drawable.ic_menu_help;
            case "warning":
            case "error":
                return android.R.drawable.ic_dialog_alert;
            default:
                return 0;
        }
    }

    // Data

    /** One pending DIALOG: a read-only copy of the JSON fields. */
    private static final class Spec {
        final long id;
        final String caption;
        final String text;
        final String[] roles;
        final int defaultButton;
        final String icon;
        final boolean input;
        final int inputLimit;
        final String defaultInput;

        Spec(long id, String caption, String text, String[] roles, int defaultButton,
                String icon, boolean input, int inputLimit, String defaultInput) {
            this.id = id;
            this.caption = caption;
            this.text = text;
            this.roles = roles;
            this.defaultButton = defaultButton;
            this.icon = icon;
            this.input = input;
            this.inputLimit = inputLimit;
            this.defaultInput = defaultInput;
        }

        static Spec from(JSONObject obj) {
            long id = obj.optLong("id", -1);
            if (id < 0) {
                return null;
            }
            JSONArray buttons = obj.optJSONArray("buttons");
            List<String> roles = new ArrayList<>();
            if (buttons != null) {
                for (int i = 0; i < buttons.length(); i++) {
                    String role = buttons.optString(i, "");
                    if (!role.isEmpty()) {
                        roles.add(role);
                    }
                }
            }
            if (roles.isEmpty()) {
                roles.add("ok");
            }
            return new Spec(
                    id,
                    obj.optString("caption", ""),
                    obj.optString("text", ""),
                    roles.toArray(new String[0]),
                    obj.optInt("default_button", 0),
                    obj.optString("icon", "none"),
                    obj.optBoolean("input", false),
                    obj.optInt("input_limit", 0),
                    obj.optString("default_input", ""));
        }
    }
}
