package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.view.Window;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** TV-side editor for user remote shortcuts. The button is learned from this TV's real remote. */
final class KeyMappingDialog extends TvDialog implements RemoteKeyCapture.Listener {
    private static final long CAPTURE_TIMEOUT_MS = 60_000L;
    private final Activity host;
    /** Opens a system page through the host, which keeps itself and this dialog alive behind it. */
    private final Predicate<Intent> openPage;
    private Dialog childDialog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout mappings;
    private Button serviceButton;
    private Button globalSettingsKey;
    private Button add;
    private Button modelChoice;
    private Dialog captureDialog;
    private Runnable captureTimeout;
    private int capturedKey;
    private int capturedScan;
    private HomeKeyLocalAdb.Task setupTask;

    KeyMappingDialog(Activity host, Predicate<Intent> openPage) {
        super(host);
        this.host = host;
        this.openPage = openPage;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.configure(this, Math.min(dp(620), getResources().getDisplayMetrics().widthPixels - dp(48)), -2, .58f);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        render();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(host) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(
                        getResources().getDisplayMetrics().heightPixels - dp(48), View.MeasureSpec.AT_MOST));
            }
        };
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setBackground(QuickSettingsGlass.dialogSurface(dp(26), Math.max(1, dp(1))));
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(26), dp(24), dp(26), dp(24));
        root.setClipChildren(false);
        root.setClipToPadding(false);
        scroll.addView(root);

        TextView title = text(getString(R.string.key_mapping_title), 25, 0xFFF2F5FA);
        root.addView(title);
        addStep(root, R.string.key_mapping_step_one, R.string.key_mapping_choose_model);
        modelChoice = button("");
        modelChoice.setOnClickListener(v -> chooseModel());
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(-1, dp(50));
        modelParams.topMargin = dp(10);
        root.addView(modelChoice, modelParams);

        addStep(root, R.string.key_mapping_step_two, R.string.key_mapping_service_step);
        serviceButton = button(R.string.key_mapping_enable_service);
        serviceButton.setOnClickListener(v -> enableKeys());
        LinearLayout.LayoutParams serviceParams = new LinearLayout.LayoutParams(-1, dp(50));
        serviceParams.topMargin = dp(10);
        root.addView(serviceButton, serviceParams);

        globalSettingsKey = button("");
        globalSettingsKey.setMinHeight(dp(50));
        globalSettingsKey.setOnClickListener(v -> {
            SettingsKey.setInterceptInOtherApps(host, !SettingsKey.interceptInOtherApps(host));
            refreshStatus();
        });
        root.addView(globalSettingsKey, gap(0, 10));
        TextView settingsKeyHint = text(getString(R.string.settings_key_global_service), 14, 0xffc4d5e6);
        root.addView(settingsKeyHint, gap(0, 6));

        addStep(root, R.string.key_mapping_step_three, R.string.key_mapping_add);
        add = button(R.string.key_mapping_add);
        add.setOnClickListener(v -> beginCapture());
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(-1, dp(50));
        addParams.topMargin = dp(10);
        root.addView(add, addParams);
        mappings = new LinearLayout(host);
        mappings.setOrientation(LinearLayout.VERTICAL);
        mappings.setClipChildren(false);
        mappings.setClipToPadding(false);
        root.addView(mappings, gap(0, 10));
        setContentView(scroll);
        modelChoice.requestFocus();
        refreshStatus();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) refreshStatus();
    }

    void refreshStatus() {
        if (serviceButton != null) {
            boolean connected = keysConnected();
            serviceButton.setText(connected ? R.string.key_mapping_service_enabled : R.string.key_mapping_enable_auto);
            globalSettingsKey.setText(getString(R.string.settings_key_global_state,
                    getString(SettingsKey.interceptInOtherApps(host) ? R.string.on : R.string.off)));
            add.setText(connected ? R.string.key_mapping_add : R.string.key_mapping_service_first);
            add.setEnabled(connected);
            add.setAlpha(connected ? 1f : .55f);
        }
    }

    private boolean keysConnected() { return HomeKeyService.isRunning() || InputKeyService.isRunning(); }

    private void openAccessibility() { openPage.test(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }

    private void enableKeys() {
        refreshStatus();
        if (keysConnected()) {
            Toast.makeText(host, R.string.key_mapping_service_enabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (setupTask != null) return;
        Dialog progress = GlassInfoDialog.createWaiting(host, R.drawable.ic_settings, R.string.key_mapping_service_step,
                getString(R.string.watchdog_local_waiting), R.string.watchdog_back);
        childDialog = progress;
        progress.setOnDismissListener(ignored -> {
            if (childDialog == progress) {
                childDialog = null;
                if (setupTask != null) { setupTask.cancel(); setupTask = null; }
            }
            if (isShowing()) serviceButton.requestFocus();
        });
        progress.show();
        setupTask = HomeKeyLocalAdb.startForMapping(host, result -> {
            setupTask = null;
            if (childDialog != progress) return;
            childDialog = null;
            progress.dismiss();
            if (!isShowing() || host.isFinishing()) return;
            refreshStatus();
            if (result == HomeKeyLocalAdb.Result.CONNECTED) {
                Toast.makeText(host, R.string.watchdog_local_connected, Toast.LENGTH_SHORT).show();
                serviceButton.requestFocus();
                return;
            }
            int message = result == HomeKeyLocalAdb.Result.UNAVAILABLE ? R.string.watchdog_local_unavailable
                    : result == HomeKeyLocalAdb.Result.UNBOUND ? R.string.watchdog_local_unbound : R.string.watchdog_local_failed;
            showChild(GlassInfoDialog.create(host, R.drawable.ic_settings, R.string.key_mapping_service_step,
                    getString(message), R.string.watchdog_go_authorize, this::openAccessibility, android.R.string.cancel, null));
        });
    }

    private void render() {
        modelChoice.setText(RemoteKeyMappings.selectedModel(host));
        mappings.removeAllViews();
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
        mappings.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        if (entries.isEmpty()) {
            return;
        }
        for (RemoteKeyMappings.Entry entry : entries) {
            String label = appLabel(entry.packageName);
            Button row = button(getString(R.string.key_mapping_button_to_app, entry.button(), label));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(64));
            params.bottomMargin = dp(10);
            mappings.addView(row, params);
            row.setOnClickListener(v -> edit(entry));
        }
    }

    private void chooseModel() {
        String detected = RemoteKeyMappings.detectedModel();
        String[] options = {getString(R.string.key_mapping_detected, detected),
                getString(R.string.key_mapping_tcl_c655), getString(R.string.key_mapping_custom)};
        showChild(GlassOptionsDialog.create(host, getString(R.string.key_mapping_choose_model), options, which -> {
            if (which == 2) {
                EditText input = new EditText(host);
                input.setSingleLine(true);
                input.setTextColor(0xfff5f7fa);
                input.setHintTextColor(0xffaebac7);
                input.setPadding(dp(14), dp(10), dp(14), dp(10));
                input.setBackground(shape(0x223e5264, 0x556b8096));
                input.setHint(R.string.key_mapping_custom_hint);
                Dialog editor = GlassInfoDialog.create(host, R.drawable.ic_settings, R.string.key_mapping_custom,
                        getString(R.string.key_mapping_custom_hint), android.R.string.ok,
                        () -> selectModel(input.getText().toString()), android.R.string.cancel, null, input);
                showChild(editor);
                input.requestFocus();
            } else selectModel(which == 0 ? detected : "TCL C655");
        }));
    }

    private void selectModel(String model) {
        if (!RemoteKeyMappings.selectModel(host, model)) {
            Toast.makeText(host, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        render();
        modelChoice.requestFocus();
    }

    private String appLabel(String pkg) {
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
            return getPackageManager().getApplicationLabel(info).toString();
        } catch (PackageManager.NameNotFoundException missing) {
            return pkg;
        }
    }

    private void beginCapture() {
        if (!keysConnected()) {
            refreshStatus();
            Toast.makeText(host, R.string.key_mapping_service_first, Toast.LENGTH_SHORT).show();
            serviceButton.requestFocus();
            return;
        }
        if (RemoteKeyMappings.read(host).size() >= 16) {
            Toast.makeText(host, R.string.key_mapping_limit, Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog capture = GlassInfoDialog.create(host, R.drawable.ic_settings, R.string.key_mapping_capture_title,
                getString(R.string.key_mapping_capture_hint), android.R.string.cancel, null, 0, null);
        captureDialog = capture;
        capture.setOnDismissListener(dialog -> { if (captureDialog == capture) stopCapture(); });
        capture.setOnKeyListener((dialog, key, event) -> RemoteKeyCapture.handle(event));
        capture.show();
        RemoteKeyCapture.arm(this);
        captureTimeout = () -> {
            if (captureDialog != null && captureDialog.isShowing()) {
                captureDialog.dismiss();
                Toast.makeText(host, R.string.key_mapping_capture_timeout, Toast.LENGTH_LONG).show();
            }
        };
        handler.postDelayed(captureTimeout, CAPTURE_TIMEOUT_MS);
    }

    private void stopCapture() {
        RemoteKeyCapture.cancel(this);
        if (captureTimeout != null) handler.removeCallbacks(captureTimeout);
        captureTimeout = null;
        captureDialog = null;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return RemoteKeyCapture.handle(event) || super.dispatchKeyEvent(event);
    }

    @Override public void captured(int keyCode, int scanCode) {
        if (host.isFinishing() || host.isDestroyed() || captureDialog == null || !isShowing()) return;
        capturedKey = keyCode;
        capturedScan = scanCode;
        captureDialog.dismiss();
        stopCapture();
        chooseApp();
    }

    private void chooseApp() {
        Map<String, String> apps = OpenOnStart.launchableApps(host);
        if (apps.isEmpty()) {
            Toast.makeText(host, R.string.key_mapping_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> packages = new ArrayList<>(apps.keySet());
        String[] labels = new String[packages.size()];
        for (int i = 0; i < packages.size(); i++) labels[i] = apps.get(packages.get(i));
        showChild(GlassOptionsDialog.create(host, getString(R.string.key_mapping_choose_app), labels,
                which -> save(capturedKey, capturedScan, packages.get(which), labels[which])));
    }

    private void save(int key, int scan, String pkg, String label) {
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
        entries.removeIf(entry -> (scan > 0 && entry.scanCode == scan)
                || (scan == 0 && entry.scanCode == 0 && entry.keyCode == key));
        entries.add(new RemoteKeyMappings.Entry(key, scan, pkg));
        if (!RemoteKeyMappings.save(host, entries)) {
            Toast.makeText(host, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(host, getString(R.string.key_mapping_saved, label), Toast.LENGTH_SHORT).show();
        render();
    }

    private void edit(RemoteKeyMappings.Entry entry) {
        showChild(GlassOptionsDialog.create(host,
                getString(R.string.key_mapping_button_to_app, entry.button(), appLabel(entry.packageName)),
                new String[]{getString(R.string.key_mapping_change), getString(R.string.key_mapping_delete)}, which -> {
                    if (which == 0) {
                        capturedKey = entry.keyCode;
                        capturedScan = entry.scanCode;
                        chooseApp();
                    } else {
                        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
                        entries.removeIf(existing -> existing.scanCode == entry.scanCode && existing.keyCode == entry.keyCode);
                        if (RemoteKeyMappings.save(host, entries)) {
                            Toast.makeText(host, R.string.key_mapping_removed, Toast.LENGTH_SHORT).show();
                            render();
                        } else Toast.makeText(host, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
                    }
                }));
    }

    private void showChild(Dialog dialog) {
        if (childDialog != null) childDialog.dismiss();
        View previous = getCurrentFocus();
        childDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (childDialog == dialog) childDialog = null;
            if (isShowing() && childDialog == null && previous != null) previous.requestFocus();
        });
        dialog.show();
    }

    private void addStep(LinearLayout root, int number, int label) {
        LinearLayout heading = new LinearLayout(host);
        heading.setOrientation(LinearLayout.HORIZONTAL);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(getString(number), 13, 0xff9fcefa);
        badge.setTypeface(UiFont.get(host, R.string.font_medium));
        badge.setPadding(dp(9), dp(5), dp(9), dp(5));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0x244c9de8);
        pill.setCornerRadius(dp(9));
        badge.setBackground(pill);
        heading.addView(badge, new LinearLayout.LayoutParams(-2, -2));
        TextView title = text(getString(label), 16, 0xffedf2f7);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        titleParams.setMarginStart(dp(10));
        heading.addView(title, titleParams);
        root.addView(heading, gap(0, 20));
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(host);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setTypeface(UiFont.get(host, R.string.font_regular));
        return view;
    }

    private Button button(int text) { return button(getString(text)); }

    private Button button(String text) {
        Button button = new Button(host);
        button.setText(text);
        button.setTextSize(17);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(24), 0, dp(24), 0);
        button.setTextColor(0xFFF5F7FA);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(0xF7FFFFFF, 0));
        states.addState(new int[]{}, shape(0x223e5264, 0x445f7487));
        button.setBackground(states);
        button.setOnFocusChangeListener((view, focused) ->
                button.setTextColor(focused ? 0xFF121418 : 0xFFF5F7FA));
        return button;
    }

    private GradientDrawable shape(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(16));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams gap(int left, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.leftMargin = dp(left);
        params.topMargin = dp(top);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void pauseCapture() {
        if (captureDialog != null) captureDialog.dismiss();
        stopCapture();
    }

    @Override public void dismiss() {
        pauseCapture();
        if (setupTask != null) { setupTask.cancel(); setupTask = null; }
        if (childDialog != null) childDialog.dismiss();
        handler.removeCallbacksAndMessages(null);
        super.dismiss();
    }
    private android.content.res.Resources getResources() { return host.getResources(); }
    private String getString(int resource, Object... args) { return host.getString(resource, args); }
    private PackageManager getPackageManager() { return host.getPackageManager(); }
    private String getPackageName() { return host.getPackageName(); }
}
