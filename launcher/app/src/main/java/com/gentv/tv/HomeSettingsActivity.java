package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.FrameLayout;
import android.widget.Toast;

/** Uses system Home selection UI and verifies the actual resolver when it returns. */
public class HomeSettingsActivity extends Activity implements HomeSetupFlow.Platform {
    private static final int REQUEST_HOME = 1;
    /** Window during which returning straight to MainActivity counts as completing this Home setup flow. */
    private static final long PENDING_WINDOW_MS = 120_000L;
    private static final long ROLE_RECHECK_DELAY_MS = 250L;
    private static final Pending PENDING = new Pending();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private HomeSetupFlow flow;
    private boolean waiting;
    private boolean left;
    private boolean rechecking;
    private long activeAttemptId;
    private long activeAttemptStartedAt;
    private Dialog fallback;
    private Toast chooseHint;
    private Runnable pendingRecheck;

    /** Exactly-once tracker shared between HomeSettingsActivity and MainActivity for an in-flight setup attempt. */
    static final class Pending {
        private long nextId;
        private long activeId;
        private long startedAt;

        synchronized long start(long now) {
            activeId = ++nextId;
            startedAt = now;
            return activeId;
        }

        /** Restores an in-flight attempt after process death without overriding same-process consumption. */
        synchronized void restoreIfProcessRecreated(long attemptId, long startedAt) {
            if (nextId == 0 && activeId == 0 && attemptId > 0 && startedAt > 0) {
                nextId = attemptId;
                activeId = attemptId;
                this.startedAt = startedAt;
            }
        }

        /** Consumes this attempt; returns false if MainActivity or an earlier terminal result already consumed it. */
        synchronized boolean consume(long attemptId) {
            if (attemptId == 0 || activeId != attemptId) return false;
            activeId = 0;
            startedAt = 0;
            return true;
        }

        /**
         * Consumes any active in-window attempt when MainActivity observes GenTV became the default Home.
         * Resolves the supplier only while an unexpired attempt is active to avoid Binder work on ordinary resumes.
         */
        boolean confirmFromHome(long now, java.util.function.BooleanSupplier isDefaultHome) {
            long candidateId;
            synchronized (this) {
                if (activeId == 0) return false;
                if (!withinPendingWindow(startedAt, now)) {
                    activeId = 0;
                    startedAt = 0;
                    return false;
                }
                candidateId = activeId;
            }
            if (!isDefaultHome.getAsBoolean()) return false;
            return consume(candidateId);
        }

        synchronized void clear(long attemptId) {
            if (attemptId != 0 && activeId == attemptId) {
                activeId = 0;
                startedAt = 0;
            }
        }
    }

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        FrameLayout backdrop = new FrameLayout(this);
        setContentView(backdrop);
        WallpaperBackdrop.apply(this, backdrop);
        flow = new HomeSetupFlow(this, state == null ? 0 : state.getInt("nextRoute"));
        waiting = state != null && state.getBoolean("waiting");
        left = state != null && state.getBoolean("left");
        rechecking = state != null && state.getBoolean("rechecking");
        activeAttemptId = state == null ? 0 : state.getLong("attemptId");
        activeAttemptStartedAt = state == null ? 0 : state.getLong("attemptStartedAt");
        PENDING.restoreIfProcessRecreated(activeAttemptId, activeAttemptStartedAt);
        if (isDefaultHome()) {
            if (activeAttemptId != 0) {
                finishVerified();
            } else {
                home("already");
                complete(R.string.home_already_default);
            }
        }
        else if (state == null) advance();
        else if (rechecking) scheduleRecheck();
        else if (!waiting) showFallback();
    }

    @Override public boolean isDefaultHome() {
        return isDefaultHome(this);
    }

    static boolean isDefaultHome(android.content.Context context) {
        try {
            ResolveInfo resolved = context.getPackageManager().resolveActivity(homeIntent(),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return resolved != null && resolved.activityInfo != null
                    && context.getPackageName().equals(resolved.activityInfo.packageName);
        } catch (RuntimeException unavailable) { return false; }
    }

    /**
     * Reports default_home=ok when the system Home picker launches MainActivity directly after the user picks
     * GenTV ("Always"), bypassing HomeSettingsActivity.onActivityResult / onResume.
     */
    static void confirmPendingHome(android.content.Context context) {
        if (PENDING.confirmFromHome(SystemClock.elapsedRealtime(), () -> isDefaultHome(context))) {
            ProductEvents.send(context, "default_home", "result", "ok");
        }
    }

    /** Pure helper for unit tests: true while an in-flight setup attempt is still inside its verification window. */
    static boolean withinPendingWindow(long startedAt, long now) {
        return startedAt > 0 && now >= startedAt && (now - startedAt) <= PENDING_WINDOW_MS;
    }

    private static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addCategory(Intent.CATEGORY_DEFAULT);
    }

    @Override public boolean open(HomeSetupFlow.Route route) {
        try {
            Intent intent;
            switch (route) {
                case ROLE:
                    if (Build.VERSION.SDK_INT < 29) return false;
                    intent = homeRoleIntent();
                    if (intent == null) return false;
                    break;
                case HOME_SETTINGS:
                    intent = new Intent(Settings.ACTION_HOME_SETTINGS);
                    break;
                case ANDROID_PICKER:
                    intent = picker("android", "com.android.internal.app.ResolverActivity");
                    if (intent == null) return false;
                    break;
                case HUAWEI_PICKER:
                    intent = picker("com.huawei.android.internal.app",
                            "com.huawei.android.internal.app.HwResolverActivity");
                    if (intent == null) return false;
                    break;
                default: return false;
            }
            waiting = true;
            left = false;
            rechecking = false;
            long started = SystemClock.elapsedRealtime();
            activeAttemptId = PENDING.start(started);
            activeAttemptStartedAt = started;
            if (route == HomeSetupFlow.Route.ROLE) {
                startActivityForResult(intent, REQUEST_HOME);
            } else if (!SystemSettings.trySystemActivity(this, intent,
                    target -> startActivityForResult(target, REQUEST_HOME))) {
                waiting = false;
                PENDING.clear(activeAttemptId);
                activeAttemptId = 0;
                activeAttemptStartedAt = 0;
                return false;
            }
            chooseHint = Toast.makeText(this, R.string.home_setup_choose, Toast.LENGTH_LONG);
            chooseHint.show();
            return true;
        } catch (RuntimeException unavailable) {
            waiting = false;
            PENDING.clear(activeAttemptId);
            activeAttemptId = 0;
            activeAttemptStartedAt = 0;
            return false;
        }
    }

    @android.annotation.TargetApi(29)
    private Intent homeRoleIntent() {
        android.app.role.RoleManager roles = getSystemService(android.app.role.RoleManager.class);
        return roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)
                ? roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME) : null;
    }

    private Intent picker(String pkg, String name) {
        ComponentName component = new ComponentName(pkg, name);
        try {
            ActivityInfo info = getPackageManager().getActivityInfo(component, 0);
            if (!info.enabled || !info.applicationInfo.enabled || !info.exported) return null;
            if (info.permission != null && checkCallingOrSelfPermission(info.permission)
                    != PackageManager.PERMISSION_GRANTED) return null;
            return homeIntent().setComponent(component);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { return null; }
    }

    private void home(String result) { ProductEvents.send(this, "default_home", "result", result); }

    private void advance() {
        switch (flow.advance()) {
            case DEFAULT: home("already"); complete(R.string.home_already_default); break;
            case UNAVAILABLE: home("unavailable"); showFallback(); break;
            default: break;
        }
    }

    @Override protected void onPause() {
        if (waiting) left = true;
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        // Some TV settings return no useful result code; verify after either return path.
        if (waiting && left) verifyReturn(false);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_HOME && waiting) verifyReturn(result == RESULT_OK);
    }

    private void verifyReturn(boolean allowRecheck) {
        if (chooseHint != null) chooseHint.cancel();
        if (pendingRecheck != null) {
            handler.removeCallbacks(pendingRecheck);
            pendingRecheck = null;
        }
        waiting = false;
        left = false;
        if (flow.verified()) {
            finishVerified();
            return;
        }
        if (allowRecheck) {
            // Some Android 10+ firmwares settle ROLE_HOME slightly after returning RESULT_OK.
            scheduleRecheck();
            return;
        }
        finishUnverified();
    }

    private void scheduleRecheck() {
        rechecking = true;
        pendingRecheck = () -> {
            pendingRecheck = null;
            rechecking = false;
            if (isFinishing() || isDestroyed()) return;
            if (flow.verified()) finishVerified();
            else finishUnverified();
        };
        handler.postDelayed(pendingRecheck, ROLE_RECHECK_DELAY_MS);
    }

    private void finishVerified() {
        rechecking = false;
        long attempt = activeAttemptId;
        activeAttemptId = 0;
        activeAttemptStartedAt = 0;
        if (PENDING.consume(attempt)) home("ok");
        complete(R.string.home_set_success);
    }

    private void finishUnverified() {
        rechecking = false;
        long attempt = activeAttemptId;
        activeAttemptId = 0;
        activeAttemptStartedAt = 0;
        if (PENDING.consume(attempt)) home("not_verified");
        showFallback();
    }

    private void showFallback() {
        if (isFinishing() || isDestroyed() || fallback != null) return;
        boolean more = flow.nextRoute() < HomeSetupFlow.Route.values().length;
        fallback = GlassInfoDialog.create(this, R.drawable.ic_qs_home, R.string.set_default_home,
                getString(more ? R.string.home_setup_not_changed : R.string.home_setup_unavailable),
                more ? R.string.home_setup_try_next : android.R.string.ok,
                () -> { fallback = null; if (more) advance(); else cancelAndFinish(); },
                more ? android.R.string.cancel : 0, this::cancelAndFinish);
        fallback.setOnCancelListener(dialog -> cancelAndFinish());
        fallback.show();
    }

    private void cancelAndFinish() {
        if (activeAttemptId != 0) {
            PENDING.clear(activeAttemptId);
            activeAttemptId = 0;
            activeAttemptStartedAt = 0;
        }
        finish();
    }

    private void complete(int message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("nextRoute", flow.nextRoute());
        state.putBoolean("waiting", waiting);
        state.putBoolean("left", left);
        state.putBoolean("rechecking", rechecking);
        state.putLong("attemptId", activeAttemptId);
        state.putLong("attemptStartedAt", activeAttemptStartedAt);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (pendingRecheck != null) {
            handler.removeCallbacks(pendingRecheck);
            pendingRecheck = null;
        }
        if (chooseHint != null) chooseHint.cancel();
        if (fallback != null) fallback.dismiss();
        super.onDestroy();
    }
}
