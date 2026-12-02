package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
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
final class DesktopGuardDialog extends Dialog {
    private final Activity host;
    private final Predicate<Intent> openPage;
    private TextView summary, home, revival;
    private LinearLayout toggle;
    private GuardToggleButton toggleButton;
    private boolean updatingToggle;
    private View lastRow;
    private Dialog setupHelp;
    private HomeKeyLocalAdb.Task setupTask;
    private boolean attemptedLocalAdb;
    private boolean windowFocused, openingHome;
    private DesktopGuardState.Step pendingStep = DesktopGuardState.Step.NONE;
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
        home = row(panel, () -> openingHome = openPage.test(new Intent(host, HomeSettingsActivity.class)));
        toggle = toggleRow(panel);
        revival = row(panel, () -> guideSetup(true));
        home.setNextFocusUpId(home.getId());
        revival.setNextFocusDownId(revival.getId());
        TextView note = label(R.string.watchdog_limitations, 13);
        note.setTextColor(0xffb6c4d0);
        note.setPadding(0, dp(16), 0, 0);
        panel.addView(note);
        setContentView(scroll);
        setOnShowListener(ignored -> {
            Window window = getWindow();
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(.58f);
                window.setLayout(Math.min(dp(620), host.getResources().getDisplayMetrics().widthPixels - dp(48)),
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            refresh();
            home.requestFocus();
        });
    }

    void refresh() {
        boolean enabled = DesktopGuard.enabled(host);
        DesktopGuardState.Status state = DesktopGuardState.status(enabled, DesktopGuard.homeKeyEnabled(host),
                HomeKeyService.isRunning(), DesktopGuard.securePermission(host), Build.VERSION.SDK_INT >= 18,
                DesktopGuard.revivalEnabled(host), listenerConnected());
        switch (state) {
            case OFF: setLabel(summary, text(R.string.watchdog_description)); break;
            case NEED_SERVICE: setLabel(summary, text(R.string.watchdog_needs_access)); break;
            case STARTING: setLabel(summary, text(R.string.watchdog_starting)); break;
            case BASIC: setLabel(summary, text(R.string.watchdog_basic)); break;
            case NEED_RECOVERY: setLabel(summary, text(R.string.watchdog_need_recovery)); break;
            case CONNECTING: setLabel(summary, text(R.string.watchdog_connecting)); break;
            case READY: setLabel(summary, text(Build.VERSION.SDK_INT >= 21 && !DesktopGuardUsageProbe.allowed(host)
                    ? R.string.watchdog_need_usage : R.string.watchdog_complete)); break;
        }
        updatingToggle = true;
        if (toggleButton.isChecked() != enabled) toggleButton.setChecked(enabled);
        updatingToggle = false;
        setLabel(home, text(R.string.quick_default_home) + " · " + text(isDefaultHome() ? R.string.watchdog_ready : R.string.watchdog_setup));
        int recoveryState = Build.VERSION.SDK_INT < 18 ? R.string.not_available
                : !DesktopGuard.revivalEnabled(host) ? R.string.watchdog_setup
                : listenerConnected() ? R.string.watchdog_connected : R.string.watchdog_authorized_unbound;
        setLabel(revival, text(R.string.watchdog_revival) + " · " + text(recoveryState));
        revival.setEnabled(Build.VERSION.SDK_INT >= 18);
        revival.setFocusable(Build.VERSION.SDK_INT >= 18);
        if (Build.VERSION.SDK_INT < 18) {
            toggle.setNextFocusDownId(toggle.getId());
        }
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
                DesktopGuard.securePermission(host), Build.VERSION.SDK_INT >= 18, DesktopGuard.revivalEnabled(host));
        return step == DesktopGuardState.Step.NONE && DesktopGuard.enabled(host) && Build.VERSION.SDK_INT >= 21
                && !DesktopGuardUsageProbe.allowed(host) ? DesktopGuardState.Step.USAGE : step;
    }

    /** Permission steps are secondary sheets; the main settings retain exactly three rows. */
    private void guideSetup(boolean openWhenComplete) {
        if (!isShowing() || host.isFinishing() || setupHelp != null) return;
        DesktopGuard.requestRecovery(host);
        DesktopGuardState.Step step = nextStep();
        if (!attemptedLocalAdb && (step == DesktopGuardState.Step.ACCESSIBILITY || step == DesktopGuardState.Step.REPAIR)) {
            beginLocalAdb();
            return;
        }
        if (step == DesktopGuardState.Step.NONE) {
            if (openWhenComplete && Build.VERSION.SDK_INT >= 18)
                openSetupPage(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"), DesktopGuardState.Step.NOTIFICATION);
            return;
        }
        int message = step == DesktopGuardState.Step.ACCESSIBILITY ? R.string.watchdog_guide_service
                : step == DesktopGuardState.Step.REPAIR ? R.string.watchdog_guide_repair
                : step == DesktopGuardState.Step.USAGE ? R.string.watchdog_guide_usage : R.string.watchdog_guide_listener;
        String body = text(message);
        if (step == DesktopGuardState.Step.REPAIR)
            body += "\n\nadb shell pm grant " + host.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS";
        Dialog sheet = GlassInfoDialog.create(host, R.drawable.ic_qs_home, R.string.watchdog_guide_title, body,
                step == DesktopGuardState.Step.REPAIR ? R.string.watchdog_check_again : R.string.watchdog_go_authorize,
                () -> {
                    setupHelp = null;
                    if (step == DesktopGuardState.Step.REPAIR) {
                        DesktopGuard.requestRecovery(host);
                        refresh();
                        if (DesktopGuard.securePermission(host)) guideSetup(false);
                        else guideSetup(true);
                    } else {
                        openSetupPage(new Intent(step == DesktopGuardState.Step.ACCESSIBILITY
                                ? Settings.ACTION_ACCESSIBILITY_SETTINGS : step == DesktopGuardState.Step.USAGE
                                ? "android.settings.USAGE_ACCESS_SETTINGS" : "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"), step);
                    }
                }, android.R.string.cancel, null);
        setupHelp = sheet;
        sheet.setOnDismissListener(ignored -> {
            if (setupHelp == sheet) setupHelp = null;
            if (isShowing() && setupHelp == null) toggle.requestFocus();
        });
        sheet.show();
    }

    private void beginLocalAdb() {
        attemptedLocalAdb = true;
        Dialog progress = GlassInfoDialog.create(host, R.drawable.ic_qs_home, R.string.watchdog_local_title,
                text(R.string.watchdog_local_waiting), android.R.string.cancel, null, 0, null);
        setupHelp = progress;
        progress.setOnDismissListener(ignored -> {
            if (setupHelp == progress) {
                setupHelp = null;
                if (setupTask != null) { setupTask.cancel(); setupTask = null; }
            }
            if (isShowing()) toggle.requestFocus();
        });
        progress.show();
        setupTask = HomeKeyLocalAdb.start(host, result -> {
            setupTask = null;
            if (setupHelp != progress) return;
            setupHelp = null;
            progress.dismiss();
            if (!isShowing() || host.isFinishing()) return;
            refresh();
            if (result == HomeKeyLocalAdb.Result.CONNECTED) {
                android.widget.Toast.makeText(host, R.string.watchdog_local_connected, android.widget.Toast.LENGTH_SHORT).show();
                guideSetup(false);
                return;
            }
            int message = result == HomeKeyLocalAdb.Result.UNAVAILABLE ? R.string.watchdog_local_unavailable
                    : result == HomeKeyLocalAdb.Result.UNBOUND ? R.string.watchdog_local_unbound : R.string.watchdog_local_failed;
            Dialog fallback = GlassInfoDialog.create(host, R.drawable.ic_qs_home, R.string.watchdog_local_title,
                    text(message), R.string.watchdog_go_authorize,
                    () -> { setupHelp = null; openSetupPage(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), DesktopGuardState.Step.ACCESSIBILITY); },
                    android.R.string.cancel, null);
            setupHelp = fallback;
            fallback.setOnDismissListener(ignored -> { if (setupHelp == fallback) setupHelp = null; });
            fallback.show();
        });
    }

    private void openSetupPage(Intent intent, DesktopGuardState.Step step) {
        pendingStep = openPage.test(intent) ? step : DesktopGuardState.Step.NONE;
    }

    void onPageReturned() {
        DesktopGuard.requestRecovery(host);
        refresh();
        boolean fromHome = openingHome;
        openingHome = false;
        DesktopGuardState.Step previous = pendingStep;
        pendingStep = DesktopGuardState.Step.NONE;
        ui.postDelayed(() -> {
            if (!isShowing()) return;
            // Cancelled settings do not immediately reopen the same authorization request.
            if (fromHome ? isDefaultHome() && DesktopGuard.enabled(host)
                    : previous != DesktopGuardState.Step.NONE && nextStep() != previous) guideSetup(false);
        }, 1000);
    }

    @Override public void dismiss() {
        ui.removeCallbacksAndMessages(null);
        if (setupTask != null) { setupTask.cancel(); setupTask = null; }
        if (setupHelp != null) setupHelp.dismiss();
        super.dismiss();
    }

    private boolean isDefaultHome() {
        try {
            ResolveInfo resolved = host.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
            return resolved != null && resolved.activityInfo != null
                    && host.getPackageName().equals(resolved.activityInfo.packageName);
        } catch (RuntimeException unavailable) { return false; }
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
            refresh();
            if (checked) guideSetup(false);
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
