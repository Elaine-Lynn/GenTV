package com.gentv.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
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

/** TV-side editor for user remote shortcuts. The button is learned from this TV's real remote. */
public final class KeyMappingActivity extends Activity implements RemoteKeyCapture.Listener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout mappings;
    private TextView serviceStatus;
    private Button add;
    private Button modelChoice;
    private AlertDialog captureDialog;
    private Runnable captureTimeout;
    private int capturedKey;
    private int capturedScan;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        render();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundResource(R.drawable.gentv_settings_background);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(72), dp(40), dp(72), dp(40));
        scroll.addView(root);

        TextView brand = text("GenTV", 18, 0xFF78B9F0);
        root.addView(brand);
        TextView title = text(getString(R.string.key_mapping_title), 30, 0xFFF2F5FA);
        root.addView(title, gap(0, 10));
        root.addView(text(getString(R.string.key_mapping_model, RemoteKeyMappings.detectedModel()),
                17, 0xFFD4E7F7), gap(0, 16));
        root.addView(text(getString(R.string.key_mapping_intro), 15, 0xFFACBED1), gap(0, 9));
        modelChoice = button("");
        modelChoice.setOnClickListener(v -> chooseModel());
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(dp(520), dp(58));
        modelParams.topMargin = dp(20);
        root.addView(modelChoice, modelParams);
        root.addView(text(getString(R.string.key_mapping_profile_note),
                13, 0xFF91A5BC), gap(0, 8));

        serviceStatus = text("", 14, 0xFF96CDE5);
        root.addView(serviceStatus, gap(0, 28));
        Button service = button(R.string.key_mapping_enable_service);
        service.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (ActivityNotFoundException | SecurityException unavailable) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(service, new LinearLayout.LayoutParams(dp(310), dp(56)));

        mappings = new LinearLayout(this);
        mappings.setOrientation(LinearLayout.VERTICAL);
        root.addView(mappings, gap(0, 28));

        add = button(R.string.key_mapping_add);
        add.setOnClickListener(v -> beginCapture());
        root.addView(add, new LinearLayout.LayoutParams(dp(310), dp(60)));
        root.addView(text(getString(R.string.key_mapping_hint), 13, 0xFF91A5BC), gap(0, 20));
        setContentView(scroll);
        add.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        if (serviceStatus != null) {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean active = enabled != null && (enabled.contains(getPackageName() + "/.HomeKeyService")
                    || enabled.contains(getPackageName() + "/.InputKeyService")
                    || enabled.contains(getPackageName() + "/com.gentv.tv.HomeKeyService")
                    || enabled.contains(getPackageName() + "/com.gentv.tv.InputKeyService"));
            serviceStatus.setText(active ? R.string.key_mapping_service_on : R.string.key_mapping_service_off);
        }
    }

    private void render() {
        modelChoice.setText(getString(R.string.key_mapping_profile,
                RemoteKeyMappings.selectedModel(this)));
        mappings.removeAllViews();
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(this);
        if (entries.isEmpty()) {
            mappings.addView(text(getString(R.string.key_mapping_empty), 16, 0xFFB6C4D2));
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
        new AlertDialog.Builder(this).setTitle(R.string.key_mapping_choose_model)
                .setItems(options, (dialog, which) -> {
                    if (which == 2) {
                        EditText input = new EditText(this);
                        input.setSingleLine(true);
                        input.setHint(R.string.key_mapping_custom_hint);
                        new AlertDialog.Builder(this).setTitle(R.string.key_mapping_custom)
                                .setView(input).setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(android.R.string.ok, (editDialog, button) ->
                                        selectModel(input.getText().toString())).show();
                    } else selectModel(which == 0 ? detected : "TCL C655");
                }).show();
    }

    private void selectModel(String model) {
        if (!RemoteKeyMappings.selectModel(this, model)) {
            Toast.makeText(this, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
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
        if (RemoteKeyMappings.read(this).size() >= 16) {
            Toast.makeText(this, R.string.key_mapping_limit, Toast.LENGTH_SHORT).show();
            return;
        }
        captureDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.key_mapping_capture_title)
                .setMessage(R.string.key_mapping_capture_hint)
                .setNegativeButton(android.R.string.cancel, null).create();
        captureDialog.setOnDismissListener(dialog -> stopCapture());
        captureDialog.setOnKeyListener((dialog, key, event) -> RemoteKeyCapture.handle(event));
        captureDialog.show();
        RemoteKeyCapture.arm(this);
        captureTimeout = () -> {
            if (captureDialog != null && captureDialog.isShowing()) {
                captureDialog.dismiss();
                Toast.makeText(this, R.string.key_mapping_capture_timeout, Toast.LENGTH_LONG).show();
            }
        };
        handler.postDelayed(captureTimeout, 15_000);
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
        if (isFinishing() || isDestroyed() || captureDialog == null) return;
        capturedKey = keyCode;
        capturedScan = scanCode;
        captureDialog.dismiss();
        chooseApp();
    }

    private void chooseApp() {
        Map<String, String> apps = OpenOnStart.launchableApps(this);
        if (apps.isEmpty()) {
            Toast.makeText(this, R.string.key_mapping_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> packages = new ArrayList<>(apps.keySet());
        String[] labels = new String[packages.size()];
        for (int i = 0; i < packages.size(); i++) labels[i] = apps.get(packages.get(i));
        new AlertDialog.Builder(this).setTitle(R.string.key_mapping_choose_app)
                .setItems(labels, (dialog, which) -> save(capturedKey, capturedScan,
                        packages.get(which), labels[which]))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void save(int key, int scan, String pkg, String label) {
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(this);
        entries.removeIf(entry -> (scan > 0 && entry.scanCode == scan)
                || (scan == 0 && entry.scanCode == 0 && entry.keyCode == key));
        entries.add(new RemoteKeyMappings.Entry(key, scan, pkg));
        if (!RemoteKeyMappings.save(this, entries)) {
            Toast.makeText(this, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, getString(R.string.key_mapping_saved, label), Toast.LENGTH_SHORT).show();
        render();
    }

    private void edit(RemoteKeyMappings.Entry entry) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.key_mapping_button_to_app, entry.button(),
                        appLabel(entry.packageName)))
                .setItems(new String[]{getString(R.string.key_mapping_change),
                        getString(R.string.key_mapping_delete)}, (dialog, which) -> {
                    if (which == 0) {
                        capturedKey = entry.keyCode;
                        capturedScan = entry.scanCode;
                        chooseApp();
                    } else {
                        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(this);
                        entries.removeIf(existing -> existing.scanCode == entry.scanCode
                                && existing.keyCode == entry.keyCode);
                        if (RemoteKeyMappings.save(this, entries)) {
                            Toast.makeText(this, R.string.key_mapping_removed, Toast.LENGTH_SHORT).show();
                            render();
                        } else Toast.makeText(this, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private Button button(int text) { return button(getString(text)); }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(17);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(24), 0, dp(24), 0);
        button.setTextColor(0xFFF5F7FA);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(0xF7FFFFFF, 0));
        states.addState(new int[]{}, shape(0xFF26384C, 0xFF49617B));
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

    @Override protected void onDestroy() {
        if (captureDialog != null) captureDialog.dismiss();
        stopCapture();
        super.onDestroy();
    }
}
