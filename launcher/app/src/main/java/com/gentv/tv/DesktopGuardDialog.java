package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Predicate;

/** Guard settings stay over the Control Center, including after a system permission page returns. */
final class DesktopGuardDialog extends TvDialog {
    private final Activity host;
    private final Predicate<Intent> openPage;
    private TextView summary, home, conflict, revival;
    private LinearLayout toggle;
    private GuardToggleButton toggleButton;
    private boolean updatingToggle;
    private View lastRow;
    private Dialog setupHelp;
    private HomeKeyLocalAdb.Task setupTask;
    private HomeGuardConflict.Candidate conflictCandidate;
    private DesktopGuardState.Step pendingSetupStep;
    private boolean windowFocused, openingHome, openReported;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Boolean lastRepairPermission;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (!isShowing() || !windowFocused) return;
            boolean granted = DesktopGuard.securePermission(host);
            if (lastRepairPermission != null && granted && !lastRepairPermission) DesktopGuard.requestRecovery(host);
            lastRepairPermission = granted;
            refresh();
            ui.postDelayed(this, 750);
        }
    };

    DesktopGuardDialog(Activity host, Predicate<Intent> openPage) {
        super(host);
        this.host = host;
        this.openPage = openPage;
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        ScrollView scroll = new ScrollView(host) {
            @Override protected void onMeasure(int width, int height) {
                int limit = host.getResources().getDisplayMetrics().heightPixels - dp(48);
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST));
            }
        };
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(false);
        scroll.setBackground(QuickSettingsGlass.dialogSurface(dp(26), Math.max(1, dp(1))));
        LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(25), dp(22), dp(25), dp(22));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        scroll.addView(panel);

        panel.addView(label(R.string.watchdog_title, 25));
        summary = label(R.string.watchdog_description, 15);
        summary.setPadding(0, dp(9), 0, dp(20));
        panel.addView(summary);
        home = row(panel, this::openHomeSetup);
        toggle = toggleRow(panel);
        conflict = row(panel, this::resolveHomeConflict);
        revival = row(panel, this::guideSetup);
        home.setNextFocusUpId(home.getId());
        revival.setNextFocusDownId(revival.getId());
        setContentView(scroll);
        DialogMotion.configure(this, Math.min(dp(620), host.getResources().getDisplayMetrics().widthPixels - dp(48)),
                ViewGroup.LayoutParams.WRAP_CONTENT, .58f);
        setOnShowListener(ignored -> {
            refresh();
            home.requestFocus();
        });
    }

    void refresh() {
        boolean enabled = DesktopGuard.enabled(host);
        boolean recoverySupported = Build.VERSION.SDK_INT >= 18;
        DesktopGuardState.Step step = nextStep();
        boolean legacySetup = !recoverySupported && step == DesktopGuardState.Step.ACCESSIBILITY;
        DesktopGuardState.Status state = DesktopGuardState.status(enabled, DesktopGuard.homeKeyEnabled(host),
                HomeKeyService.isRunning(), DesktopGuard.securePermission(host), recoverySupported,
                DesktopGuard.revivalEnabled(host), listenerConnected());
        boolean needUsage = state == DesktopGuardState.Status.READY
                && Build.VERSION.SDK_INT >= 21 && !DesktopGuardUsageProbe.allowed(host);
        int statusMessage = R.string.watchdog_description;
        switch (state) {
            case NEED_SERVICE: statusMessage = recoverySupported
                    ? R.string.watchdog_needs_access : R.string.watchdog_legacy_needs_access; break;
            case STARTING: statusMessage = R.string.watchdog_starting; break;
            case BASIC: statusMessage = recoverySupported ? R.string.watchdog_basic : R.string.watchdog_legacy_basic; break;
            case NEED_RECOVERY: statusMessage = R.string.watchdog_need_recovery; break;
            case CONNECTING: statusMessage = R.string.watchdog_connecting; break;
            case READY: statusMessage = needUsage ? R.string.watchdog_need_usage : R.string.watchdog_complete; break;
            case OFF: break;
        }
        String statusText = text(statusMessage);
        if (legacySetup) statusText += "\n" + text(R.string.watchdog_legacy_recovery);
        setLabel(summary, statusText);
        summary.setTextColor(state == DesktopGuardState.Status.OFF ? 0xffb6c4d0
                : state == DesktopGuardState.Status.READY || state == DesktopGuardState.Status.BASIC
                || state == DesktopGuardState.Status.NEED_RECOVERY || state == DesktopGuardState.Status.CONNECTING
                ? 0xff72e0ad : 0xffffce7a);
        updatingToggle = true;
        if (toggleButton.isChecked() != enabled) toggleButton.setChecked(enabled);
        updatingToggle = false;
        boolean defaultHome = isDefaultHome();
        setLabel(home, text(R.string.quick_default_home) + " · " + text(defaultHome ? R.string.watchdog_ready : R.string.watchdog_setup));
        int recoveryState = !enabled ? R.string.watchdog_guard_off
                : step == DesktopGuardState.Step.CONNECTION ? R.string.watchdog_connection_pending
                : step == DesktopGuardState.Step.NONE ? R.string.watchdog_ready : R.string.watchdog_setup;
        setLabel(revival, recoverySupported ? text(R.string.watchdog_revival) + " · " + text(recoveryState)
                : text(legacySetup ? R.string.watchdog_legacy_accessibility : R.string.watchdog_legacy_recovery));
        java.util.List<HomeGuardConflict.Candidate> conflicts = HomeGuardConflict.find(host);
        if (!openReported) {
            openReported = true;
            ProductEvents.send(host, "desktop_guard", "action", "dialog_open",
                    "status", DesktopGuardState.statusKey(state, needUsage),
                    "default_home", defaultHome ? 1 : 0,
                    "conflicts", HomeGuardConflict.distinctPackageCount(conflicts));
        }
        conflictCandidate = enabled && !conflicts.isEmpty() ? conflicts.get(0) : null;
        boolean hasConflict = conflictCandidate != null;
        conflict.setVisibility(hasConflict ? View.VISIBLE : View.GONE);
        conflict.setFocusable(hasConflict);
        conflict.setEnabled(hasConflict);
        if (hasConflict) setLabel(conflict, host.getString(R.string.watchdog_conflict_row, conflictCandidate.appName)
                + (conflicts.size() > 1 ? " (" + conflicts.size() + ")" : ""));
        boolean canSetup = (enabled && recoverySupported) || legacySetup;
        if (!canSetup && revival.hasFocus()) toggle.requestFocus();
        revival.setEnabled(canSetup);
        revival.setFocusable(canSetup);
        revival.setAlpha(canSetup ? 1f : .55f);
        toggle.setNextFocusDownId(hasConflict ? conflict.getId() : canSetup ? revival.getId() : toggle.getId());
        conflict.setNextFocusDownId(canSetup ? revival.getId() : conflict.getId());
        revival.setNextFocusUpId(hasConflict ? conflict.getId() : toggle.getId());
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        windowFocused = focused;
        ui.removeCallbacks(update);
        if (focused && summary != null) {
            DesktopGuard.requestRecovery(host);
            ui.post(update);
        }
    }

    private boolean listenerConnected() { return Build.VERSION.SDK_INT >= 18 && GuardRevival.connected(); }
    private DesktopGuardState.Step nextStep() {
        DesktopGuardState.Step step = DesktopGuardState.nextStep(DesktopGuard.enabled(host), HomeKeyService.isRunning(),
                DesktopGuard.securePermission(host), Build.VERSION.SDK_INT >= 18, DesktopGuard.revivalEnabled(host), listenerConnected());
        return step == DesktopGuardState.Step.NONE && DesktopGuard.enabled(host) && Build.VERSION.SDK_INT >= 21
                && !DesktopGuardUsageProbe.allowed(host) ? DesktopGuardState.Step.USAGE : step;
    }

    /** Permission steps are secondary sheets; the main settings retain exactly three rows. */
    private void guideSetup() {
        if (!isShowing() || host.isFinishing() || setupHelp != null || !DesktopGuard.enabled(host)) return;
        DesktopGuard.requestRecovery(host);
        DesktopGuardState.Step step = nextStep();
        if (Build.VERSION.SDK_INT < 18) {
            if (step == DesktopGuardState.Step.ACCESSIBILITY) {
                openSetupPage(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), DesktopGuardState.Step.ACCESSIBILITY);
            }
            refresh();
            return;
        }
        if (step == DesktopGuardState.Step.ACCESSIBILITY || step == DesktopGuardState.Step.REPAIR) {
            beginLocalAdb(step);
            return;
        }
        if (step == DesktopGuardState.Step.NONE || step == DesktopGuardState.Step.CONNECTION) {
            refresh();
            android.widget.Toast.makeText(host, step == DesktopGuardState.Step.NONE
                    ? R.string.watchdog_complete : R.string.watchdog_connecting, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        int message = step == DesktopGuardState.Step.USAGE ? R.string.watchdog_guide_usage : R.string.watchdog_guide_listener;
        Dialog sheet = GlassInfoDialog.create(host, R.drawable.ic_qs_home, R.string.watchdog_guide_title, text(message),
                R.string.watchdog_go_authorize,
                () -> {
                    setupHelp = null;
                    openSetupPage(new Intent(step == DesktopGuardState.Step.USAGE
                            ? SystemSettings.USAGE_ACCESS : SystemSettings.NOTIFICATION_ACCESS), step);
                }, android.R.string.cancel, null);
        setupHelp = sheet;
        sheet.setOnDismissListener(ignored -> {
            if (setupHelp == sheet) setupHelp = null;
            if (isShowing() && setupHelp == null) revival.requestFocus();
        });
        sheet.show();
    }

    private void beginLocalAdb(DesktopGuardState.Step step) {
        final android.content.Context app = host.getApplicationContext();
        final String stepKey = DesktopGuardState.stepKey(step);
        final boolean[] settled = {false};
        ProductEvents.send(app, "desktop_guard", "action", "setup", "step", stepKey, "result", "start");
        Dialog progress = GlassInfoDialog.createWaiting(host, R.drawable.ic_qs_home, R.string.watchdog_local_title,
                text(R.string.watchdog_local_waiting), R.string.watchdog_back);
        setupHelp = progress;
        progress.setOnDismissListener(ignored -> {
            if (setupHelp == progress) {
                setupHelp = null;
                if (setupTask != null) { setupTask.cancel(); setupTask = null; }
                if (!settled[0]) {
                    settled[0] = true;
                    ProductEvents.send(app, "desktop_guard", "action", "setup", "step", stepKey, "result", "cancelled");
                }
            }
            if (isShowing()) revival.requestFocus();
        });
        progress.show();
        setupTask = HomeKeyLocalAdb.start(host, result -> {
            setupTask = null;
            if (!settled[0]) {
                settled[0] = true;
                ProductEvents.send(app, "desktop_guard", "action", "setup",
                        "step", stepKey, "result", DesktopGuardState.adbResultKey(result));
            }
            if (setupHelp != progress) return;
            setupHelp = null;
            progress.dismiss();
            if (!isShowing() || host.isFinishing()) return;
            refresh();
            if (result == HomeKeyLocalAdb.Result.CONNECTED) {
                android.widget.Toast.makeText(host, R.string.watchdog_local_connected, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            int message = result == HomeKeyLocalAdb.Result.UNAVAILABLE ? R.string.watchdog_local_unavailable
                    : result == HomeKeyLocalAdb.Result.UNBOUND ? R.string.watchdog_local_unbound : R.string.watchdog_local_failed;
            boolean needsRepair = HomeKeyService.isRunning() && !DesktopGuard.securePermission(host);
            String body = text(message);
            if (needsRepair) body += "\n\n" + text(R.string.watchdog_guide_repair) + "\n\nadb shell pm grant "
                    + host.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS";
            Dialog fallback = GlassInfoDialog.create(host, R.drawable.ic_qs_home, R.string.watchdog_local_title,
                    body, needsRepair ? R.string.watchdog_check_again : R.string.watchdog_go_authorize,
                    () -> {
                        setupHelp = null;
                        if (needsRepair) guideSetup();
                        else openSetupPage(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                DesktopGuardState.Step.ACCESSIBILITY);
                    },
                    android.R.string.cancel, null);
            setupHelp = fallback;
            fallback.setOnDismissListener(ignored -> { if (setupHelp == fallback) setupHelp = null; });
            fallback.show();
        });
    }

    private void openSetupPage(Intent intent, DesktopGuardState.Step step) {
        String stepKey = DesktopGuardState.stepKey(step);
        ProductEvents.send(host, "desktop_guard", "action", "setup", "step", stepKey, "result", "start");
        if (openPage.test(intent)) {
            pendingSetupStep = step;
        } else {
            pendingSetupStep = null;
            ProductEvents.send(host, "desktop_guard", "action", "setup", "step", stepKey, "result", "unavailable");
        }
    }

    private boolean isSetupStepGranted(DesktopGuardState.Step step) {
        if (step == DesktopGuardState.Step.NOTIFICATION) return DesktopGuard.revivalEnabled(host);
        if (step == DesktopGuardState.Step.USAGE) {
            return Build.VERSION.SDK_INT >= 21 && DesktopGuardUsageProbe.allowed(host);
        }
        if (step == DesktopGuardState.Step.ACCESSIBILITY) {
            return DesktopGuard.homeKeyEnabled(host) || HomeKeyService.isRunning();
        }
        return false;
    }

    private void resolveHomeConflict() {
        HomeGuardConflict.Candidate candidate = conflictCandidate;
        if (candidate == null || setupHelp != null || !DesktopGuard.enabled(host)) return;
        String message = host.getString(R.string.watchdog_conflict_explain,
                candidate.appName, candidate.serviceName)
                + (candidate.securePermission ? "\n\n" + text(R.string.watchdog_conflict_secure) : "");
        Dialog confirm = GlassInfoDialog.create(host, R.drawable.ic_qs_home,
                R.string.watchdog_conflict_title, message, R.string.watchdog_conflict_disable,
                () -> {
                    setupHelp = null;
                    beginConflictResolution(candidate);
                }, android.R.string.cancel, null);
        setupHelp = confirm;
        confirm.setOnDismissListener(ignored -> { if (setupHelp == confirm) setupHelp = null; });
        confirm.show();
    }

    private void beginConflictResolution(HomeGuardConflict.Candidate candidate) {
        final android.content.Context app = host.getApplicationContext();
        ProductEvents.send(app, "desktop_guard", "action", "conflict", "result", "start");
        Dialog progress = GlassInfoDialog.createWaiting(host, R.drawable.ic_qs_home,
                R.string.watchdog_conflict_title, text(R.string.watchdog_conflict_waiting), R.string.watchdog_back);
        progress.setCancelable(false);
        setupHelp = progress;
        progress.show();
        HomeGuardConflict.disable(host, candidate, result -> {
            ProductEvents.send(app, "desktop_guard", "action", "conflict",
                    "result", DesktopGuardState.conflictResultKey(result));
            if (setupHelp == progress) {
                setupHelp = null;
                progress.dismiss();
            }
            if (!isShowing() || host.isFinishing()) return;
            refresh();
            if (result == HomeGuardConflict.Result.DONE || result == HomeGuardConflict.Result.ALREADY_OFF) {
                android.widget.Toast.makeText(host, R.string.watchdog_conflict_done,
                        android.widget.Toast.LENGTH_LONG).show();
            } else {
                Dialog error = GlassInfoDialog.create(host, R.drawable.ic_qs_home,
                        R.string.watchdog_conflict_title, text(result == HomeGuardConflict.Result.UNAVAILABLE
                                ? R.string.watchdog_conflict_no_adb : R.string.watchdog_conflict_failed),
                        android.R.string.ok, null, 0, null);
                setupHelp = error;
                error.setOnDismissListener(ignored -> { if (setupHelp == error) setupHelp = null; });
                error.show();
            }
        });
    }

    private void openHomeSetup() {
        // Check the resolver again on click; the visible status can lag a system Home change.
        if (isDefaultHome()) {
            refresh();
            android.widget.Toast.makeText(host, R.string.home_already_default, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        openingHome = openPage.test(new Intent(host, HomeSettingsActivity.class));
    }

    void onPageReturned() {
        DesktopGuard.requestRecovery(host);
        DesktopGuardState.Step completed = pendingSetupStep;
        pendingSetupStep = null;
        if (completed != null) {
            ProductEvents.send(host, "desktop_guard", "action", "setup",
                    "step", DesktopGuardState.stepKey(completed),
                    "result", isSetupStepGranted(completed) ? "ok" : "not_granted");
        }
        refresh();
        boolean fromHome = openingHome;
        openingHome = false;
        // Home selection and guard permissions are separate actions. Returning from Home settings
        // must not start a local ADB connection or open unrelated authorization sheets.
        if (fromHome) home.requestFocus();
        else if (revival.isEnabled()) revival.requestFocus();
    }

    @Override public void dismiss() {
        ui.removeCallbacksAndMessages(null);
        if (setupTask != null) { setupTask.cancel(); setupTask = null; }
        if (setupHelp != null) setupHelp.dismiss();
        super.dismiss();
    }

    private boolean isDefaultHome() {
        return HomeSettingsActivity.isDefaultHome(host);
    }

    private static void setLabel(TextView view, CharSequence value) {
        if (!android.text.TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private String text(int resource) { return host.getString(resource); }
    private TextView label(int text, int size) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(Color.WHITE);
        view.setTypeface(UiFont.get(host, R.string.font_regular));
        return view;
    }

    private TextView row(LinearLayout parent, Runnable click) {
        TextView view = label(R.string.watchdog_setup, 17);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(18), dp(12), dp(18), dp(12));
        view.setMinHeight(dp(48));
        view.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}},
                new int[]{0xff111418, Color.WHITE}));
        view.setOnClickListener(v -> click.run());
        addRow(parent, view);
        return view;
    }

    private LinearLayout toggleRow(LinearLayout parent) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(10), dp(18), dp(10));
        row.setMinimumHeight(dp(48));
        TextView title = label(R.string.watchdog_toggle, 17);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        toggleButton = new GuardToggleButton(host);
        toggleButton.setContentDescription(text(R.string.watchdog_toggle));
        toggleButton.setFocusable(false);
        toggleButton.setFocusableInTouchMode(false);
        row.addView(toggleButton, new LinearLayout.LayoutParams(-2, -2));
        toggleButton.setOnCheckedChangeListener((button, checked) -> {
            if (updatingToggle) return;
            DesktopGuard.setEnabled(host, checked);
            ProductEvents.send(host, "desktop_guard", "action", checked ? "enable" : "disable");
            refresh();
        });
        row.setOnClickListener(v -> toggleButton.setChecked(!toggleButton.isChecked()));
        row.setOnFocusChangeListener((v, focused) -> title.setTextColor(focused ? 0xff111418 : Color.WHITE));
        addRow(parent, row);
        return row;
    }

    private void addRow(LinearLayout parent, View view) {
        view.setId(View.generateViewId());
        view.setBackgroundResource(R.drawable.watchdog_row);
        view.setFocusable(true);
        view.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(view);
        view.setNextFocusLeftId(view.getId());
        view.setNextFocusRightId(view.getId());
        if (lastRow != null) {
            lastRow.setNextFocusDownId(view.getId());
            view.setNextFocusUpId(lastRow.getId());
        }
        lastRow = view;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        parent.addView(view, params);
    }

    private int dp(int value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }
}
