package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.gentv.tv.CompactSettingsSheet.StepState;

/** TV-side editor for user remote shortcuts. The button is learned from this TV's real remote. */
final class KeyMappingDialog extends TvDialog implements RemoteKeyCapture.Listener {
    static final int WIDTH_DP = 585;
    static final int SERVICE_ROW_DP = 54;
    static final int ADD_BUTTON_DP = 42;
    private static final int ROW_DP = 40;
    private static final int STEP_GAP_DP = 13;
    private static final int ROW_GAP_DP = 6;
    private static final long CAPTURE_TIMEOUT_MS = 60_000L;
    private final Activity host;
    /** Opens a system page through the host, which keeps itself and this dialog alive behind it. */
    private final Predicate<Intent> openPage;
    private Dialog childDialog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable connectionListener = this::refreshStatus;
    private CompactSettingsSheet sheet;
    private CompactSettingsSheet.Step profileStep, serviceStep, mappingStep;
    private boolean hasModelProfile;
    private int mappingCount;
    private CompactSettingsSheet.Link modelChoice, serviceButton;
    private LinearLayout mappings;
    private LinearLayout globalSettingsKey;
    private GuardToggleButton globalSwitch;
    private Button add;
    private Dialog captureDialog;
    private Runnable captureTimeout;
    private int capturedKey;
    private int capturedScan;
    private HomeKeyLocalAdb.Task setupTask;

    KeyMappingDialog(Activity host, Predicate<Intent> openPage) {
        super(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false);
        this.host = host;
        this.openPage = openPage;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        buildUi();
        render();
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.enter(sheet);
        HomeKeyService.addConnectionListener(connectionListener);
        refreshStatus();
    }

    @Override protected void onStop() {
        HomeKeyService.removeConnectionListener(connectionListener);
        super.onStop();
    }

    private void buildUi() {
        sheet = new CompactSettingsSheet(host);
        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(sheet.title(R.string.key_mapping_title), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView hint = sheet.text(getString(R.string.key_mapping_steps_hint), 11, CompactSettingsSheet.MUTED,
                R.string.font_regular);
        hint.setGravity(Gravity.END);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(0, -2, 1f);
        hintParams.setMarginStart(dp(8));
        header.addView(hint, hintParams);
        sheet.add(header, 0);

        profileStep = sheet.addStep(1, R.string.key_mapping_choose_model, true, 18);
        modelChoice = sheet.new Link(R.string.key_mapping_profile_label, 0, ROW_DP);
        modelChoice.row.setOnClickListener(v -> chooseModel());
        profileStep.add(modelChoice.row, 3);

        serviceStep = sheet.addStep(2, R.string.key_mapping_service_step, true, STEP_GAP_DP);
        serviceButton = sheet.new Link(R.string.key_mapping_access_service, R.string.settings_key_global_service, SERVICE_ROW_DP);
        serviceButton.row.setOnClickListener(v -> enableKeys());
        serviceStep.add(serviceButton.row, 3);

        globalSettingsKey = sheet.row(ROW_DP);
        TextView intercept = sheet.rowText(getString(R.string.settings_key_global_label), 15,
                QuickSettingsGlass.LIGHT, R.string.font_medium);
        globalSettingsKey.addView(intercept, new LinearLayout.LayoutParams(0, -2, 1f));
        globalSwitch = new GuardToggleButton(host);
        globalSwitch.setFocusable(false);
        globalSwitch.setClickable(false);
        globalSwitch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        globalSwitch.followRowFocus(globalSettingsKey);
        sheet.addTrailing(globalSettingsKey, globalSwitch);
        globalSettingsKey.setOnClickListener(v -> {
            SettingsKey.setInterceptInOtherApps(host, !SettingsKey.interceptInOtherApps(host));
            refreshStatus();
        });
        serviceStep.add(globalSettingsKey, ROW_GAP_DP);
        mappingStep = sheet.addStep(3, R.string.key_mapping_rules, false, STEP_GAP_DP);
        mappings = new LinearLayout(host);
        mappings.setOrientation(LinearLayout.VERTICAL);
        mappings.setClipChildren(false);
        mappings.setClipToPadding(false);
        mappingStep.add(mappings, 0);
        add = addButton();
        add.setOnClickListener(v -> beginCapture());
        mappingStep.add(add, 8);
        sheet.attachTo(this, WIDTH_DP);
        modelChoice.row.requestFocus();
        refreshStatus();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) refreshStatus();
    }

    void refreshStatus() {
        if (serviceButton != null) {
            boolean connected = keysConnected();
            CompactSettingsSheet.Tone tone = connected ? CompactSettingsSheet.Tone.GREEN : CompactSettingsSheet.Tone.AMBER;
            serviceStep.setState(serviceStepState(connected));
            serviceStep.setStatus(getString(connected ? R.string.key_mapping_status_on : R.string.key_mapping_status_off), tone);
            mappingStep.setState(mappingStepState(hasModelProfile, connected, mappingCount));
            serviceButton.setValue(getString(connected ? R.string.settings_status_enabled : R.string.key_mapping_status_setup), tone);
            boolean intercept = SettingsKey.interceptInOtherApps(host);
            globalSwitch.setChecked(intercept);
            globalSettingsKey.setContentDescription(getString(R.string.settings_key_global_state,
                    getString(intercept ? R.string.on : R.string.off)));
            add.setContentDescription(getString(connected ? R.string.key_mapping_add : R.string.key_mapping_service_first));
            add.setEnabled(connected);
            if (!connected && add.hasFocus()) serviceButton.row.requestFocus();
            add.setFocusable(connected);
            add.setAlpha(connected ? 1f : .55f);
            linkRows();
        }
    }

    static StepState profileStepState(boolean hasProfile) {
        return hasProfile ? StepState.COMPLETE : StepState.PENDING;
    }

    static StepState serviceStepState(boolean connected) {
        return connected ? StepState.COMPLETE : StepState.CURRENT;
    }

    static StepState mappingStepState(boolean hasProfile, boolean connected, int count) {
        if (count > 0) return StepState.COMPLETE;
        return hasProfile && connected ? StepState.CURRENT : StepState.PENDING;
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
        Dialog progress = GlassInfoDialog.createWaiting(host, R.string.key_mapping_service_step,
                getString(R.string.watchdog_local_waiting), R.string.watchdog_back);
        childDialog = progress;
        progress.setOnDismissListener(ignored -> {
            if (childDialog == progress) {
                childDialog = null;
                if (setupTask != null) { setupTask.cancel(); setupTask = null; }
            }
            if (isShowing()) serviceButton.row.requestFocus();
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
                serviceButton.row.requestFocus();
                return;
            }
            int message = result == HomeKeyLocalAdb.Result.UNAVAILABLE ? R.string.watchdog_local_unavailable
                    : result == HomeKeyLocalAdb.Result.UNBOUND ? R.string.watchdog_local_unbound : R.string.watchdog_local_failed;
            showChild(GlassInfoDialog.create(host, R.string.key_mapping_service_step,
                    getString(message), R.string.watchdog_go_authorize, this::openAccessibility, android.R.string.cancel, null));
        });
    }

    private List<RemoteKeyMappings.Entry> render() {
        String model = RemoteKeyMappings.selectedModel(host);
        hasModelProfile = !TextUtils.isEmpty(model);
        String switchModel = getString(R.string.key_mapping_switch_model);
        modelChoice.setTitle(hasModelProfile ? model : getString(R.string.key_mapping_profile_label));
        modelChoice.setValue(switchModel, CompactSettingsSheet.Tone.NEUTRAL);
        if (hasModelProfile) {
            modelChoice.row.setContentDescription(getString(R.string.settings_detail_with_title,
                    getString(R.string.key_mapping_profile, model), switchModel));
        }
        profileStep.setState(profileStepState(hasModelProfile));
        profileStep.setStatus(hasModelProfile ? getString(R.string.key_mapping_profile_ready) : null,
                CompactSettingsSheet.Tone.GREEN);
        mappings.removeAllViews();
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
        mappingCount = entries.size();
        mappingStep.setState(mappingStepState(hasModelProfile, keysConnected(), mappingCount));
        mappingStep.setStatus(getString(R.string.key_mapping_count, mappingCount), CompactSettingsSheet.Tone.NEUTRAL);
        mappings.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
        for (RemoteKeyMappings.Entry entry : entries) {
            String label = appLabel(entry.packageName);
            LinearLayout row = mappingRow(entry, label);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(ROW_GAP_DP);
            mappings.addView(row, params);
            row.setOnClickListener(v -> edit(entry));
        }
        linkRows();
        return entries;
    }

    private void renderAfterChange(int key, int scan, int previousIndex) {
        List<RemoteKeyMappings.Entry> entries = render();
        int index = rowAfterChange(entries, key, scan, previousIndex);
        View target = index >= 0 ? mappings.getChildAt(index) : add.isEnabled() ? add : serviceButton.row;
        target.requestFocus();
    }

    static int rowAfterChange(List<RemoteKeyMappings.Entry> entries, int key, int scan, int previousIndex) {
        int matching = RemoteKeyMappings.indexOf(entries, key, scan);
        if (matching >= 0) return matching;
        return Math.min(Math.max(0, previousIndex), entries.size() - 1);
    }

    private void chooseModel() {
        String detected = RemoteKeyMappings.detectedModel();
        String[] options = {getString(R.string.key_mapping_detected, detected),
                getString(R.string.key_mapping_tcl_c655), getString(R.string.key_mapping_custom)};
        String current = RemoteKeyMappings.selectedModel(host);
        int checked = detected.equals(current) ? 0 : "TCL C655".equals(current) ? 1 : 2;
        showChild(GlassOptionsDialog.create(host, getString(R.string.key_mapping_choose_model), options, checked, which -> {
            if (which == 2) {
                EditText input = new EditText(host);
                input.setSingleLine(true);
                input.setTextColor(0xfff5f7fa);
                input.setHintTextColor(0xffaebac7);
                input.setPadding(dp(14), 0, dp(14), 0);
                input.setMinHeight(QuickSettingsGlass.size(getContext(), R.dimen.glass_button_height));
                QuickSettingsGlass.input(input);
                input.setHint(R.string.key_mapping_custom_hint);
                Dialog editor = GlassInfoDialog.create(host, R.string.key_mapping_custom,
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
        modelChoice.row.requestFocus();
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
            serviceButton.row.requestFocus();
            return;
        }
        if (RemoteKeyMappings.read(host).size() >= 16) {
            Toast.makeText(host, R.string.key_mapping_limit, Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog capture = GlassInfoDialog.create(host, R.string.key_mapping_capture_title,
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
        int key = capturedKey, scan = capturedScan;
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
        int previous = RemoteKeyMappings.indexOf(entries, key, scan);
        String mapped = previous < 0 ? null : entries.get(previous).packageName;
        LaunchableAppCatalog catalog = LaunchableAppCatalog.get(host);
        List<String> packages = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        GlassOptionsDialog.Options options = new GlassOptionsDialog.Options(host, getString(R.string.key_mapping_choose_app),
                which -> save(key, scan, packages.get(which), labels.get(which)));
        Map<String, String> cached = catalog.cached(host);
        if (cached != null) {
            if (cached.isEmpty()) {
                noApps();
                return;
            }
            updateAppChoices(options, cached, mapped, packages, labels);
        }
        Runnable stop = catalog.observe(host, apps -> {
            if (!isShowing() || childDialog != options.dialog || !options.dialog.isShowing()
                    || host.isFinishing() || host.isDestroyed()) return;
            if (apps == null) {
                if (packages.isEmpty()) options.dialog.dismiss();
                Toast.makeText(host, R.string.cloud_failed, Toast.LENGTH_SHORT).show();
            } else if (apps == cached) {
                return;
            } else if (apps.isEmpty()) {
                options.dialog.dismiss();
                noApps();
            } else {
                updateAppChoices(options, apps, mapped, packages, labels);
            }
        });
        try {
            showChild(options.dialog, stop);
        } catch (RuntimeException | Error failure) {
            stop.run();
            throw failure;
        }
    }

    private void noApps() {
        Toast.makeText(host, R.string.key_mapping_no_apps, Toast.LENGTH_SHORT).show();
    }

    private static void updateAppChoices(GlassOptionsDialog.Options options, Map<String, String> apps,
                                         String mapped, List<String> packages, List<String> labels) {
        int position = options.selectedPosition();
        String focused = position >= 0 && position < packages.size() ? packages.get(position) : null;
        packages.clear();
        packages.addAll(apps.keySet());
        labels.clear();
        labels.addAll(apps.values());
        int checked = packages.indexOf(mapped);
        int next = packages.indexOf(focused);
        options.update(labels.toArray(new String[0]), checked, next >= 0 ? next : checked);
    }

    private void save(int key, int scan, String pkg, String label) {
        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
        int previousIndex = RemoteKeyMappings.indexOf(entries, key, scan);
        entries.removeIf(entry -> (scan > 0 && entry.scanCode == scan)
                || (scan == 0 && entry.scanCode == 0 && entry.keyCode == key));
        entries.add(new RemoteKeyMappings.Entry(key, scan, pkg));
        if (!RemoteKeyMappings.save(host, entries)) {
            Toast.makeText(host, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(host, getString(R.string.key_mapping_saved, label), Toast.LENGTH_SHORT).show();
        if (previousIndex >= 0) renderAfterChange(key, scan, previousIndex);
        else render();
    }

    private void edit(RemoteKeyMappings.Entry entry) {
        showChild(GlassOptionsDialog.actions(host,
                getString(R.string.key_mapping_button_to_app, entry.button(), appLabel(entry.packageName)),
                new String[]{getString(R.string.key_mapping_change), getString(R.string.key_mapping_delete)}, 1, which -> {
                    if (which == 0) {
                        capturedKey = entry.keyCode;
                        capturedScan = entry.scanCode;
                        chooseApp();
                    } else {
                        List<RemoteKeyMappings.Entry> entries = RemoteKeyMappings.read(host);
                        int previousIndex = RemoteKeyMappings.indexOf(entries, entry.keyCode, entry.scanCode);
                        entries.removeIf(existing -> existing.scanCode == entry.scanCode && existing.keyCode == entry.keyCode);
                        if (RemoteKeyMappings.save(host, entries)) {
                            Toast.makeText(host, R.string.key_mapping_removed, Toast.LENGTH_SHORT).show();
                            renderAfterChange(entry.keyCode, entry.scanCode, previousIndex);
                        } else Toast.makeText(host, R.string.key_mapping_save_failed, Toast.LENGTH_SHORT).show();
                    }
                }));
    }

    private void showChild(Dialog dialog) {
        showChild(dialog, () -> { });
    }

    private void showChild(Dialog dialog, Runnable onDismiss) {
        if (childDialog != null) childDialog.dismiss();
        View previous = getCurrentFocus();
        childDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            onDismiss.run();
            if (childDialog != dialog) return;
            childDialog = null;
            if (isShowing() && previous != null && previous.getWindowToken() != null) previous.requestFocus();
        });
        dialog.show();
    }

    private LinearLayout mappingRow(RemoteKeyMappings.Entry entry, String label) {
        LinearLayout row = sheet.row(ROW_DP);
        String key = entry.keyCode == KeyEvent.KEYCODE_HOME ? getString(R.string.home_key_name)
                : entry.keyCode == KeyEvent.KEYCODE_SETTINGS ? getString(R.string.settings_key_name) : entry.button();
        TextView keycap = sheet.rowText(key, 12, QuickSettingsGlass.LIGHT, R.string.font_medium);
        keycap.setGravity(Gravity.CENTER);
        keycap.setPadding(dp(10), dp(4), dp(10), dp(4));
        keycap.setMaxWidth(dp(160));
        keycap.setMaxLines(1);
        keycap.setEllipsize(TextUtils.TruncateAt.END);
        StateListDrawable capSurface = new StateListDrawable();
        capSurface.addState(new int[]{android.R.attr.state_focused}, sheet.surface(7, 0x15121418, 0x32121418));
        capSurface.addState(new int[0], sheet.surface(7, 0x19FFFFFF, 0x35FFFFFF));
        keycap.setBackground(capSurface);
        row.addView(keycap, new LinearLayout.LayoutParams(-2, -2));
        sheet.addMappingArrow(row);
        TextView target = sheet.rowText(label, 15, QuickSettingsGlass.LIGHT, R.string.font_medium);
        target.setMaxLines(1);
        target.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMarginStart(dp(10));
        row.addView(target, params);
        sheet.addChevron(row);
        row.setContentDescription(getString(R.string.key_mapping_button_to_app, entry.button(), label));
        return row;
    }

    private Button addButton() {
        Button button = new Button(host);
        button.setId(View.generateViewId());
        button.setText(getString(R.string.key_mapping_add_action, getString(R.string.key_mapping_add)));
        button.setTextSize(14.5f);
        button.setTypeface(UiFont.get(host, R.string.font_medium));
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(ADD_BUTTON_DP));
        button.setMinimumHeight(0);
        button.setPadding(dp(16), dp(4), dp(16), dp(4));
        button.setNextFocusLeftId(button.getId());
        button.setNextFocusRightId(button.getId());
        QuickSettingsGlass.action(button, false, true);
        StateListDrawable pill = new StateListDrawable();
        pill.addState(new int[]{-android.R.attr.state_enabled}, sheet.surface(99, 0x0AFFFFFF, 0));
        pill.addState(new int[]{android.R.attr.state_focused}, sheet.surface(99, QuickSettingsGlass.LIGHT, 0));
        pill.addState(new int[]{android.R.attr.state_pressed}, sheet.surface(99, 0xFFE6EFFB, 0));
        pill.addState(new int[0], sheet.surface(99, 0x26FFFFFF, 0x22FFFFFF));
        button.setBackground(pill);
        return button;
    }

    private void linkRows() {
        List<View> rows = new ArrayList<>();
        rows.add(modelChoice.row);
        rows.add(serviceButton.row);
        rows.add(globalSettingsKey);
        for (int i = 0; i < mappings.getChildCount(); i++) rows.add(mappings.getChildAt(i));
        if (add.isEnabled()) rows.add(add);
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setNextFocusUpId(rows.get(Math.max(0, i - 1)).getId());
            rows.get(i).setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void pauseCapture() {
        if (captureDialog != null) captureDialog.dismiss();
        stopCapture();
    }

    @Override public void dismiss() {
        HomeKeyService.removeConnectionListener(connectionListener);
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
