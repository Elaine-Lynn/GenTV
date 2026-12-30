package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Guard settings stay over the Control Center, including after a system permission page returns. */
final class DesktopGuardDialog extends TvDialog {
    static final int WIDTH_DP = 548;
    static final int ROW_DP = 46;
    private final Activity host;
    private final Predicate<Intent> openPage;
    private final CompactSettingsSheet sheet;
    private final CompactSettingsSheet.Status summary;
    private final CompactSettingsSheet.Link home, conflict, revival;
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
    private static final long STATUS_TIMEOUT_MS = 2500;
    // A stuck system call leaves another slot for retries, without queuing unlimited work.
    private static final PageWorker STATUS_WORK = PageWorker.bounded(2);
    private int statusGeneration;
    private Future<?> statusTask;
    private Runnable statusTimeout;
    private Snapshot shown;
    private boolean controlsReady, focusSetupOnRefresh;
    private DesktopGuardState.Step returnedSetupStep;
    private boolean checking, needsRefresh, recoverOnRefresh, closed;
    private final Runnable update = this::refresh;

    private static final class Snapshot {
        final boolean enabled, defaultHome, serviceEnabled, serviceRunning, repair, revival, listener, usage;
        final List<HomeGuardConflict.Candidate> conflicts;

        Snapshot(boolean enabled, boolean defaultHome, boolean serviceEnabled, boolean serviceRunning,
                 boolean repair, boolean revival, boolean listener, boolean usage,
                 List<HomeGuardConflict.Candidate> conflicts) {
            this.enabled = enabled;
            this.defaultHome = defaultHome;
            this.serviceEnabled = serviceEnabled;
            this.serviceRunning = serviceRunning;
            this.repair = repair;
            this.revival = revival;
            this.listener = listener;
            this.usage = usage;
            this.conflicts = conflicts;
        }

        static Snapshot load(Context app) {
            String services = HomeGuardConflict.enabledServices(app);
            return new Snapshot(DesktopGuard.enabled(app), HomeSettingsActivity.isDefaultHome(app),
                    DesktopGuard.homeKeyEnabled(app, services), HomeKeyService.isRunning(), DesktopGuard.securePermission(app),
                    DesktopGuard.revivalEnabled(app), listenerConnected(),
                    Build.VERSION.SDK_INT >= 21 && DesktopGuardUsageProbe.allowed(app), HomeGuardConflict.find(app, services));
        }

        DesktopGuardState.Step nextStep(boolean supported) {
            DesktopGuardState.Step step = DesktopGuardState.nextStep(enabled, serviceRunning, repair, supported, revival, listener);
            return step == DesktopGuardState.Step.NONE && enabled && Build.VERSION.SDK_INT >= 21 && !usage
                    ? DesktopGuardState.Step.USAGE : step;
        }

        boolean granted(DesktopGuardState.Step step) {
            if (step == DesktopGuardState.Step.NOTIFICATION) return revival;
            if (step == DesktopGuardState.Step.USAGE) return usage;
            return step == DesktopGuardState.Step.ACCESSIBILITY && (serviceEnabled || serviceRunning);
        }
    }

    DesktopGuardDialog(Activity host, Predicate<Intent> openPage) {
        super(host, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen, false);
        this.host = host;
        this.openPage = openPage;
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        sheet = new CompactSettingsSheet(host);
        sheet.add(sheet.title(R.string.watchdog_title), 0);
        summary = sheet.new Status(true);
        sheet.add(summary, 16);
        home = row(R.string.quick_default_home, 14, this::openHomeSetup);
        sheet.addSection(R.string.watchdog_fallback_section, true, 16);
        toggle = toggleRow();
        conflict = row(R.string.watchdog_setup, CompactSettingsSheet.ROW_GAP_DP, this::resolveHomeConflict);
        revival = row(R.string.watchdog_revival, CompactSettingsSheet.ROW_GAP_DP, this::guideSetup);
        home.row.setNextFocusUpId(home.row.getId());
        revival.row.setNextFocusDownId(revival.row.getId());
        sheet.attachTo(this, WIDTH_DP);
        showPending();
        setOnShowListener(ignored -> {
            refresh();
            home.row.requestFocus();
        });
    }

    @Override protected void onStart() {
        super.onStart();
        DialogMotion.enter(sheet);
    }

    void refresh() {
        ui.removeCallbacks(update);
        if (closed || host.isFinishing() || host.isDestroyed()) return;
        if (checking) return;
        checking = true;
        boolean recover = recoverOnRefresh;
        recoverOnRefresh = false;
        int generation = ++statusGeneration;
        Context app = host.getApplicationContext();
        Handler main = ui;
        WeakReference<DesktopGuardDialog> owner = new WeakReference<>(this);
        Consumer<Snapshot> deliver = fresh -> {
            DesktopGuardDialog dialog = owner.get();
            if (dialog != null && dialog.checking && dialog.statusGeneration == generation)
                dialog.receiveSnapshot(fresh, recover);
        };
        statusTimeout = () -> deliver.accept(null);
        ui.postDelayed(statusTimeout, STATUS_TIMEOUT_MS);
        try {
            statusTask = STATUS_WORK.submit(() -> {
                Snapshot result = null;
                try {
                    result = Snapshot.load(app);
                } catch (RuntimeException unavailable) {
                    android.util.Log.w("GenTV.Guard", "Could not refresh guard status", unavailable);
                } finally {
                    Snapshot fresh = result;
                    main.post(() -> deliver.accept(fresh));
                }
            });
        } catch (RejectedExecutionException busy) {
            deliver.accept(null);
        }
    }

    private void finishCheck(boolean cancel) {
        checking = false;
        if (statusTimeout != null) ui.removeCallbacks(statusTimeout);
        statusTimeout = null;
        if (cancel && statusTask != null) statusTask.cancel(true);
        statusTask = null;
    }

    private void receiveSnapshot(Snapshot fresh, boolean recover) {
        finishCheck(fresh == null);
        if (closed || !isShowing() || host.isFinishing() || host.isDestroyed()) return;
        if (fresh == null) {
            showUnavailable();
            recoverOnRefresh |= recover;
            if (windowFocused || needsRefresh) ui.postDelayed(update, 750);
            needsRefresh = false;
            return;
        }
        recover |= fresh.repair && (shown == null || !shown.repair);
        if (needsRefresh || recoverOnRefresh) {
            recoverOnRefresh |= recover;
            needsRefresh = false;
            refresh();
            return;
        }
        shown = fresh;
        render(fresh);
        if (focusSetupOnRefresh) {
            focusSetupOnRefresh = false;
            if (revival.row.isEnabled()) revival.row.requestFocus();
        }
        if (returnedSetupStep != null) {
            ProductEvents.send(host, "desktop_guard", "action", "setup", "step", DesktopGuardState.stepKey(returnedSetupStep),
                    "result", fresh.granted(returnedSetupStep) ? "ok" : "not_granted");
            returnedSetupStep = null;
        }
        if (recover) sheet.postOnAnimation(() -> sheet.post(() -> {
            if (!closed && isShowing() && !host.isFinishing() && !host.isDestroyed()) DesktopGuard.requestRecovery(host);
        }));
        if (windowFocused) ui.postDelayed(update, 750);
    }

    private void refreshAfterChange(boolean recover) {
        recoverOnRefresh |= recover;
        needsRefresh = checking;
        refresh();
    }

    private void showPending() {
        controlsReady = false;
        updateToggle(DesktopGuard.enabled(host));
        String loading = text(R.string.wallpaper_online_loading);
        summary.show(loading, CompactSettingsSheet.Tone.NEUTRAL);
        home.setValue(loading, CompactSettingsSheet.Tone.NEUTRAL);
        conflict.row.setVisibility(View.GONE);
        revival.row.setEnabled(false);
        revival.row.setFocusable(false);
        revival.row.setAlpha(.55f);
        if (Build.VERSION.SDK_INT >= 18) revival.setValue(loading, CompactSettingsSheet.Tone.NEUTRAL);
    }

    private void showUnavailable() {
        // The local switch is still usable. Links can retry, but cannot act on stale permissions.
        shown = null;
        controlsReady = true;
        updateToggle(toggleButton.isChecked());
        summary.show(text(R.string.wallpaper_online_unavailable), CompactSettingsSheet.Tone.AMBER);
        home.setValue(text(R.string.watchdog_check_again), CompactSettingsSheet.Tone.AMBER);
        revival.setValue(text(R.string.watchdog_check_again), CompactSettingsSheet.Tone.AMBER);
        showActions(Collections.emptyList(), true);
    }

    private void updateToggle(boolean enabled) {
        updatingToggle = true;
        if (toggleButton.isChecked() != enabled) toggleButton.setChecked(enabled);
        updatingToggle = false;
        toggle.setEnabled(controlsReady);
        toggle.setFocusable(controlsReady);
        toggleButton.setEnabled(controlsReady);
    }

    private void render(Snapshot snapshot) {
        controlsReady = true;
        boolean enabled = snapshot.enabled;
        boolean recoverySupported = Build.VERSION.SDK_INT >= 18;
        DesktopGuardState.Step step = snapshot.nextStep(recoverySupported);
        boolean legacySetup = !recoverySupported && step == DesktopGuardState.Step.ACCESSIBILITY;
        DesktopGuardState.Status state = DesktopGuardState.status(enabled, snapshot.serviceEnabled,
                snapshot.serviceRunning, snapshot.repair, recoverySupported, snapshot.revival, snapshot.listener);
        boolean needUsage = state == DesktopGuardState.Status.READY && Build.VERSION.SDK_INT >= 21 && !snapshot.usage;
        boolean defaultHome = snapshot.defaultHome;
        String statusText = text(bannerMessage(defaultHome, state, recoverySupported, needUsage));
        if (!defaultHome && legacySetup) statusText += "\n" + text(R.string.watchdog_legacy_recovery);
        summary.show(statusText, defaultHome ? CompactSettingsSheet.Tone.GREEN : bannerTone(state));
        updateToggle(enabled);
        home.setValue(text(defaultHome ? R.string.watchdog_default_set : R.string.watchdog_setup),
                defaultHome ? CompactSettingsSheet.Tone.GREEN : CompactSettingsSheet.Tone.AMBER);
        int recoveryState = !enabled ? R.string.watchdog_guard_off
                : step == DesktopGuardState.Step.CONNECTION ? R.string.watchdog_connection_pending
                : step == DesktopGuardState.Step.NONE ? R.string.settings_status_enabled : R.string.watchdog_setup;
        if (recoverySupported) {
            CompactSettingsSheet.Tone recoveryTone = step == DesktopGuardState.Step.NONE && enabled
                    ? CompactSettingsSheet.Tone.GREEN : CompactSettingsSheet.Tone.AMBER;
            revival.setValue(text(recoveryState), defaultHome ? CompactSettingsSheet.Tone.NEUTRAL : recoveryTone);
        } else {
            revival.setValue(null, CompactSettingsSheet.Tone.NEUTRAL);
            revival.setTitle(text(legacySetup ? R.string.watchdog_legacy_accessibility : R.string.watchdog_legacy_recovery));
        }
        List<HomeGuardConflict.Candidate> conflicts = snapshot.conflicts;
        if (!openReported) {
            openReported = true;
            ProductEvents.send(host, "desktop_guard", "action", "dialog_open",
                    "status", DesktopGuardState.statusKey(state, needUsage),
                    "default_home", defaultHome ? 1 : 0,
                    "conflicts", HomeGuardConflict.distinctPackageCount(conflicts));
        }
        showActions(enabled ? conflicts : Collections.emptyList(), (enabled && recoverySupported) || legacySetup);
    }

    private void showActions(List<HomeGuardConflict.Candidate> conflicts, boolean canSetup) {
        conflictCandidate = conflicts.isEmpty() ? null : conflicts.get(0);
        boolean hasConflict = conflictCandidate != null;
        if (!hasConflict && conflict.row.hasFocus()) toggle.requestFocus();
        conflict.row.setVisibility(hasConflict ? View.VISIBLE : View.GONE);
        conflict.row.setFocusable(hasConflict);
        conflict.row.setEnabled(hasConflict);
        if (hasConflict) conflict.setTitle(host.getString(R.string.watchdog_conflict_row, conflictCandidate.appName)
                + (conflicts.size() > 1 ? " (" + conflicts.size() + ")" : ""));
        if (!canSetup && revival.row.hasFocus()) toggle.requestFocus();
        revival.row.setEnabled(canSetup);
        revival.row.setFocusable(canSetup);
        revival.row.setAlpha(canSetup ? 1f : .55f);
        toggle.setNextFocusDownId(hasConflict ? conflict.row.getId() : canSetup ? revival.row.getId() : toggle.getId());
        conflict.row.setNextFocusDownId(canSetup ? revival.row.getId() : conflict.row.getId());
        revival.row.setNextFocusUpId(hasConflict ? conflict.row.getId() : toggle.getId());
    }

    static int bannerMessage(boolean defaultHome, DesktopGuardState.Status state, boolean recoverySupported, boolean needUsage) {
        if (defaultHome) return R.string.watchdog_default_ready;
        switch (state) {
            case NEED_SERVICE: return recoverySupported ? R.string.watchdog_needs_access : R.string.watchdog_legacy_needs_access;
            case STARTING: return R.string.watchdog_starting;
            case BASIC: return recoverySupported ? R.string.watchdog_basic : R.string.watchdog_legacy_basic;
            case NEED_RECOVERY: return R.string.watchdog_need_recovery;
            case CONNECTING: return R.string.watchdog_connecting;
            case READY: return needUsage ? R.string.watchdog_need_usage : R.string.watchdog_complete;
            default: return R.string.watchdog_description;
        }
    }

    static CompactSettingsSheet.Tone bannerTone(DesktopGuardState.Status state) {
        switch (state) {
            case READY: case BASIC: case NEED_RECOVERY: case CONNECTING:
                return CompactSettingsSheet.Tone.GREEN;
            default: return CompactSettingsSheet.Tone.AMBER;
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        windowFocused = focused;
        ui.removeCallbacks(update);
        if (focused && summary != null && !closed) {
            recoverOnRefresh = true;
            ui.post(update);
        }
    }

    private static boolean listenerConnected() { return Build.VERSION.SDK_INT >= 18 && GuardRevival.connected(); }

    /** Permission steps are secondary sheets; the main settings retain exactly three rows. */
    private void guideSetup() {
        if (!controlsReady || shown == null || !isShowing() || host.isFinishing() || setupHelp != null || !DesktopGuard.enabled(host)) return;
        DesktopGuard.requestRecovery(host);
        DesktopGuardState.Step step = shown.nextStep(Build.VERSION.SDK_INT >= 18);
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
        Dialog sheet = GlassInfoDialog.create(host, R.string.watchdog_guide_title, text(message),
                R.string.watchdog_go_authorize,
                () -> {
                    setupHelp = null;
                    openSetupPage(new Intent(step == DesktopGuardState.Step.USAGE
                            ? SystemSettings.USAGE_ACCESS : SystemSettings.NOTIFICATION_ACCESS), step);
                }, android.R.string.cancel, null);
        setupHelp = sheet;
        sheet.setOnDismissListener(ignored -> {
            if (setupHelp == sheet) setupHelp = null;
            if (isShowing() && setupHelp == null) revival.row.requestFocus();
        });
        sheet.show();
    }

    private void beginLocalAdb(DesktopGuardState.Step step) {
        final android.content.Context app = host.getApplicationContext();
        final String stepKey = DesktopGuardState.stepKey(step);
        final boolean[] settled = {false};
        ProductEvents.send(app, "desktop_guard", "action", "setup", "step", stepKey, "result", "start");
        Dialog progress = GlassInfoDialog.createWaiting(host, R.string.watchdog_local_title,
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
            if (isShowing()) revival.row.requestFocus();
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
            refreshAfterChange(false);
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
            Dialog fallback = GlassInfoDialog.create(host, R.string.watchdog_local_title,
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

    private void resolveHomeConflict() {
        HomeGuardConflict.Candidate candidate = conflictCandidate;
        if (candidate == null || setupHelp != null || !DesktopGuard.enabled(host)) return;
        String message = host.getString(R.string.watchdog_conflict_explain,
                candidate.appName, candidate.serviceName)
                + (candidate.securePermission ? "\n\n" + text(R.string.watchdog_conflict_secure) : "");
        Dialog confirm = GlassInfoDialog.create(host, R.string.watchdog_conflict_title, message, R.string.watchdog_conflict_disable,
                () -> {
                    setupHelp = null;
                    beginConflictResolution(candidate);
                }, android.R.string.cancel, null);
        setupHelp = confirm;
        confirm.setOnDismissListener(ignored -> { if (setupHelp == confirm) setupHelp = null; });
        confirm.show();
    }

    private void beginConflictResolution(HomeGuardConflict.Candidate candidate) {
        if (!DesktopGuard.enabled(host)) {
            refreshAfterChange(false);
            return;
        }
        final Context app = host.getApplicationContext();
        ProductEvents.send(app, "desktop_guard", "action", "conflict", "result", "start");
        Dialog progress = GlassInfoDialog.createWaiting(host,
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
            refreshAfterChange(false);
            if (result == HomeGuardConflict.Result.DONE || result == HomeGuardConflict.Result.ALREADY_OFF) {
                android.widget.Toast.makeText(host, R.string.watchdog_conflict_done,
                        android.widget.Toast.LENGTH_LONG).show();
            } else {
                Dialog error = GlassInfoDialog.create(host, R.string.watchdog_conflict_title, text(result == HomeGuardConflict.Result.UNAVAILABLE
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
        showPending();
        if (pendingSetupStep != null) returnedSetupStep = pendingSetupStep;
        pendingSetupStep = null;
        refreshAfterChange(true);
        boolean fromHome = openingHome;
        openingHome = false;
        // Home selection and guard permissions are separate actions. Returning from Home settings
        // must not start a local ADB connection or open unrelated authorization sheets.
        focusSetupOnRefresh = !fromHome;
        if (fromHome) home.row.requestFocus();
    }

    @Override public void dismiss() {
        closed = true;
        finishCheck(true);
        ui.removeCallbacksAndMessages(null);
        if (setupTask != null) { setupTask.cancel(); setupTask = null; }
        if (setupHelp != null) setupHelp.dismiss();
        super.dismiss();
    }

    private boolean isDefaultHome() {
        return HomeSettingsActivity.isDefaultHome(host);
    }

    private String text(int resource) { return host.getString(resource); }
    private CompactSettingsSheet.Link row(int title, int gap, Runnable click) {
        CompactSettingsSheet.Link link = sheet.new Link(title, 0, ROW_DP);
        link.row.setOnClickListener(v -> {
            if (!controlsReady || closed || !link.row.isEnabled()) return;
            if (shown == null) refresh();
            else click.run();
        });
        addRow(link.row, gap);
        return link;
    }

    private LinearLayout toggleRow() {
        LinearLayout row = sheet.row(ROW_DP);
        TextView title = sheet.rowText(text(R.string.watchdog_toggle), 15, QuickSettingsGlass.LIGHT, R.string.font_medium);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setContentDescription(text(R.string.watchdog_toggle));
        toggleButton = new GuardToggleButton(host);
        toggleButton.setContentDescription(text(R.string.watchdog_toggle));
        toggleButton.setFocusable(false);
        toggleButton.setFocusableInTouchMode(false);
        sheet.addTrailing(row, toggleButton);
        toggleButton.setOnCheckedChangeListener((button, checked) -> {
            if (updatingToggle) return;
            if (!controlsReady || closed) {
                updateToggle(DesktopGuard.enabled(host));
                return;
            }
            DesktopGuard.setEnabled(host, checked);
            ProductEvents.send(host, "desktop_guard", "action", checked ? "enable" : "disable");
            refreshAfterChange(false);
        });
        row.setOnClickListener(v -> {
            if (controlsReady && !closed) toggleButton.setChecked(!toggleButton.isChecked());
        });
        toggleButton.followRowFocus(row);
        addRow(row, CompactSettingsSheet.ROW_GAP_DP);
        return row;
    }

    private void addRow(View view, int gap) {
        if (lastRow != null) {
            lastRow.setNextFocusDownId(view.getId());
            view.setNextFocusUpId(lastRow.getId());
        }
        lastRow = view;
        sheet.add(view, gap);
    }
}
