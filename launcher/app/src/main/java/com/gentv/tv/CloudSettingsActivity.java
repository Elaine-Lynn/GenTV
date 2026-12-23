package com.gentv.tv;

import android.app.Activity;
import android.view.*;
import android.graphics.drawable.*;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.*;
import android.content.*;
import android.content.pm.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import org.json.JSONObject;

/**
 * Software update, in the Control Center's glass. Opening it checks for an update straight away.
 */
public final class CloudSettingsActivity extends Activity {
    static final String EXTRA_FOCUS_TEST = "com.gentv.tv.updateFocusTest";
    private static final int BLUE = 0xFF69B9F0;
    private static final int GREEN = 0xFF4CD98B;
    private static final int AMBER = 0xFFF5B85A;
    /** Checks and downloads the person is waiting on; never queued behind Home's background work on TvCloud.IO. */
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor();
    private UpdateBadge badge;
    private TextView headline;
    private TextView detail;
    private TextView newVersion;
    private LinearLayout releaseNotesPanel;
    private ScrollView releaseNotesScroll;
    private TextView releaseNotesBody;
    private Button primary;
    private Button later;
    /** "Don't remind me about this version": offered by an automatic standard-level prompt only. */
    private Button skip;
    private boolean mandatory;
    private boolean motion;
    private final InstallHandoff installHandoff = new InstallHandoff();
    private boolean installing;

    @Override protected void onResume() {
        super.onResume();
        installHandoff.resume();
    }

    @Override protected void onPause() {
        installHandoff.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        installHandoff.close();
        super.onDestroy();
    }

    private void mandatory(boolean required) {
        mandatory = required;
        later.setVisibility(required ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (mandatory && !TvCloud.required(this)) mandatory(false);
        if (mandatory) Toast.makeText(this, R.string.cloud_required, Toast.LENGTH_SHORT).show();
        else super.onBackPressed();
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView text(float sp, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setTypeface(UiFont.get(this, medium ? R.string.font_medium : R.string.font_regular));
        return view;
    }

    private TextView pill(int fill, int rim, int ink) {
        TextView view = text(12, ink, true);
        view.setPadding(dp(12), dp(6), dp(12), dp(6));
        view.setBackground(ShareCodeEntryView.surface(dp(13), fill, 1, rim));
        return view;
    }

    private Button action(boolean emphasized) {
        Button button = ShareCodeEntryView.button(this, UiFont.get(this, R.string.font_medium), "", 14.5f, dp(22), () -> { });
        if (emphasized) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused}, ShareCodeEntryView.surface(dp(22), ShareCodeEntryView.FOCUS_WHITE, 0, 0));
            states.addState(new int[]{android.R.attr.state_pressed}, ShareCodeEntryView.surface(dp(22), 0xDDFFFFFF, 0, 0));
            states.addState(new int[]{}, ShareCodeEntryView.surface(dp(22), 0x3369B9F0, 1, 0x5569B9F0));
            button.setBackground(states);
        }
        button.setOnFocusChangeListener((view, focused) -> {
            CompatApi.elevation(view, focused ? dp(8) : 0f);
            float scale = focused ? 1.04f : 1f;
            if (motion) view.animate().scaleX(scale).scaleY(scale).setDuration(150).setInterpolator(CompatApi.easeOut()).start();
            else { view.setScaleX(scale); view.setScaleY(scale); }
        });
        return button;
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(LauncherLocale.wrap(base)); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Config appearance = Config.load(this);
        motion = appearance.animations && !appearance.reducedMotion;
        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(0x7005070C);
        backdrop.setOnClickListener(v -> { if (!mandatory) finish(); });
        backdrop.setFocusable(false);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setGravity(Gravity.CENTER_HORIZONTAL);
        sheet.setPadding(dp(40), dp(36), dp(40), dp(30));
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        sheet.setBackground(QuickSettingsGlass.dialogSurface(dp(30), Math.max(1, dp(1))));
        CompatApi.elevation(sheet, dp(18));
        sheet.setOnClickListener(v -> { });
        sheet.setFocusable(false);
        int width = Math.min(dp(520), getResources().getDisplayMetrics().widthPixels - dp(48));
        ScrollView scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setClipChildren(false);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        scroll.addView(sheet);
        backdrop.addView(scroll, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        badge = new UpdateBadge(this);
        sheet.addView(badge, new LinearLayout.LayoutParams(dp(92), dp(92)));
        headline = text(22, ShareCodeEntryView.INK_LIGHT, true);
        CompatApi.letterSpacing(headline, -0.01f);
        sheet.addView(headline, spaced(-1, 22));
        detail = text(13.5f, ShareCodeEntryView.INK_MUTED, false);
        detail.setLineSpacing(dp(4), 1f);
        sheet.addView(detail, spaced(-1, 10));

        LinearLayout versions = new LinearLayout(this);
        versions.setGravity(Gravity.CENTER);
        sheet.addView(versions, spaced(-2, 20));
        TextView current = pill(0x14FFFFFF, 0x1FFFFFFF, ShareCodeEntryView.INK_SOFT);
        current.setText(getString(R.string.cloud_current_version, BuildConfig.VERSION_NAME));
        versions.addView(current);
        newVersion = pill(0x2669B9F0, 0x4069B9F0, BLUE);
        LinearLayout.LayoutParams newParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        newParams.setMarginStart(dp(8));
        versions.addView(newVersion, newParams);
        newVersion.setVisibility(View.GONE);

        addReleaseNotes(sheet);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        actions.setClipChildren(false);
        sheet.addView(actions, spaced(-1, 28));
        later = action(false);
        later.setText(R.string.cloud_later);
        later.setOnClickListener(v -> finish());
        actions.addView(later, new LinearLayout.LayoutParams(dp(136), dp(44)));
        primary = action(true);
        LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(dp(176), dp(44));
        primaryParams.setMarginStart(dp(12));
        actions.addView(primary, primaryParams);
        later.setNextFocusRightId(primary.getId());
        primary.setNextFocusLeftId(later.getId());

        skip = ShareCodeEntryView.button(this, UiFont.get(this, R.string.font_regular), getString(R.string.update_skip_version),
                13f, dp(17), () -> { });
        StateListDrawable quiet = new StateListDrawable();
        quiet.addState(new int[]{android.R.attr.state_focused}, ShareCodeEntryView.surface(dp(17), ShareCodeEntryView.FOCUS_WHITE, 0, 0));
        quiet.addState(new int[]{android.R.attr.state_pressed}, ShareCodeEntryView.surface(dp(17), 0xDDFFFFFF, 0, 0));
        quiet.addState(new int[]{}, ShareCodeEntryView.surface(dp(17), 0x00000000, 0, 0));
        skip.setBackground(quiet);
        skip.setPadding(dp(16), 0, dp(16), 0);
        skip.setVisibility(View.GONE);
        LinearLayout.LayoutParams skipParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        skipParams.topMargin = dp(14);
        skipParams.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(skip, skipParams);
        skip.setNextFocusUpId(primary.getId());
        primary.setNextFocusDownId(skip.getId());
        later.setNextFocusDownId(skip.getId());

        setContentView(backdrop);
        WallpaperBackdrop.applyOverlay(this, findViewById(android.R.id.content));
        mandatory(TvCloud.required(this));
        if (state == null) DialogMotion.enter(sheet);
        boolean focusTest = BuildConfig.DEBUG && getIntent().getBooleanExtra(EXTRA_FOCUS_TEST, false);
        if (focusTest || !TvCloud.enabled()) {
            settle(R.drawable.ic_qs_info, ShareCodeEntryView.INK_SOFT, getString(R.string.update_unconfigured_title),
                    getString(R.string.cloud_unconfigured));
            offer(R.string.update_done, this::finish);
        } else if (TvCloud.prefs(this).getLong("pendingVersion", 0) > BuildConfig.VERSION_CODE) {
            settle(R.drawable.ic_qs_update, BLUE, getString(R.string.update_ready_title), getString(R.string.update_ready_detail));
            offer(R.string.update_install_now, this::install);
        } else {
            // Opening the page is the request: check straight away.
            check();
        }
    }

    private void addReleaseNotes(LinearLayout sheet) {
        releaseNotesPanel = new LinearLayout(this);
        releaseNotesPanel.setOrientation(LinearLayout.VERTICAL);
        releaseNotesPanel.setVisibility(View.GONE);
        sheet.addView(releaseNotesPanel, spaced(-1, 18));

        TextView heading = text(14, ShareCodeEntryView.INK_LIGHT, true);
        heading.setText(R.string.update_release_notes);
        heading.setGravity(Gravity.START);
        releaseNotesPanel.addView(heading);

        releaseNotesScroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.min(dp(156), getResources().getDisplayMetrics().heightPixels / 4);
                if (View.MeasureSpec.getMode(height) != View.MeasureSpec.UNSPECIFIED) {
                    limit = Math.min(limit, View.MeasureSpec.getSize(height));
                }
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST));
            }

            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                setReleaseNotesFocusable(maxReleaseNotesScroll() > 0);
            }
        };
        releaseNotesScroll.setId(View.generateViewId());
        releaseNotesScroll.setFocusable(false);
        releaseNotesScroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        releaseNotesScroll.setVerticalScrollBarEnabled(true);
        releaseNotesScroll.setScrollbarFadingEnabled(false);
        CompatApi.disableDefaultFocusHighlight(releaseNotesScroll);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, ShareCodeEntryView.surface(dp(12), 0x3069B9F0, dp(2), BLUE));
        background.addState(new int[]{}, ShareCodeEntryView.surface(dp(12), 0x18FFFFFF, dp(1), 0x30FFFFFF));
        releaseNotesScroll.setBackground(background);
        releaseNotesScroll.setOnKeyListener((view, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            switch (key) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    if (view.getScrollY() > 0) view.scrollBy(0, -dp(56));
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (view.getScrollY() < maxReleaseNotesScroll()) view.scrollBy(0, dp(56));
                    else primary.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    primary.requestFocus();
                    return true;
                default:
                    return false;
            }
        });

        releaseNotesBody = text(14, ShareCodeEntryView.INK_SOFT, false);
        releaseNotesBody.setGravity(Gravity.START);
        releaseNotesBody.setLineSpacing(dp(4), 1f);
        releaseNotesBody.setPadding(dp(12), dp(8), dp(12), dp(8));
        releaseNotesScroll.addView(releaseNotesBody, new ScrollView.LayoutParams(-1, -2));
        releaseNotesPanel.addView(releaseNotesScroll, spaced(-1, 7));
    }

    private int maxReleaseNotesScroll() {
        int viewport = releaseNotesScroll.getHeight() - releaseNotesScroll.getPaddingTop() - releaseNotesScroll.getPaddingBottom();
        return Math.max(0, releaseNotesScroll.getChildAt(0).getHeight() - viewport);
    }

    private void setReleaseNotesFocusable(boolean scrollable) {
        if (!scrollable && releaseNotesScroll.hasFocus()) primary.requestFocus();
        releaseNotesScroll.setFocusableInTouchMode(scrollable);
        releaseNotesScroll.setFocusable(scrollable);
        int up = scrollable ? releaseNotesScroll.getId() : View.NO_ID;
        primary.setNextFocusUpId(up);
        later.setNextFocusUpId(up);
    }

    private void clearReleaseNotes() {
        if (releaseNotesPanel.getVisibility() == View.GONE) return;
        setReleaseNotesFocusable(false);
        releaseNotesBody.setText("");
        releaseNotesScroll.scrollTo(0, 0);
        releaseNotesPanel.setVisibility(View.GONE);
    }

    private LinearLayout.LayoutParams spaced(int width, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                width == -1 ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        return params;
    }

    private void settle(int glyph, int accent, String title, String body) {
        if (isFinishing() || isDestroyed()) return;
        clearReleaseNotes();
        badge.show(glyph, accent);
        headline.setText(title);
        detail.setText(body);
    }

    private void working(String title, String body) {
        clearReleaseNotes();
        badge.busy(R.drawable.ic_qs_update, BLUE);
        headline.setText(title);
        detail.setText(body);
        primary.setVisibility(View.GONE);
        skip.setVisibility(View.GONE);
        if (later.getVisibility() == View.VISIBLE) later.requestFocusFromTouch();
    }

    /** The state's main action; "later" stays beside it unless the update is required. */
    private void offer(int label, Runnable run) {
        if (isFinishing() || isDestroyed()) return;
        primary.setText(label);
        primary.setOnClickListener(v -> run.run());
        primary.setVisibility(View.VISIBLE);
        primary.requestFocusFromTouch();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || primary == null || primary.hasFocus() || later.hasFocus() || skip.hasFocus()
                || releaseNotesScroll.hasFocus()) return;
        if (primary.getVisibility() == View.VISIBLE) primary.requestFocusFromTouch();
        else if (later.getVisibility() == View.VISIBLE) later.requestFocusFromTouch();
    }

    private void failed(boolean downloading, Runnable retry) {
        if (isFinishing() || isDestroyed()) return;
        settle(R.drawable.ic_update_alert, AMBER,
                getString(downloading ? R.string.update_download_failed_title : R.string.update_check_failed_title),
                getString(R.string.cloud_failed));
        offer(R.string.update_retry, retry);
    }

    private String trigger() { return getIntent().getBooleanExtra("check", false) ? "auto" : "manual"; }

    /** Update failure kind from the exception, never its text. */
    private static String updateFailure(Exception e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.equals("Checksum mismatch")) return "hash_mismatch";
        if (message.equals("Package verification failed")) return "package_mismatch";
        if (message.equals("Invalid update")) return "invalid";
        if (message.equals("Incompatible signing certificate")) return "certificate";
        if (e instanceof org.json.JSONException) return "invalid";
        return ProductEvents.reason(e);
    }

    private void check() {
        newVersion.setVisibility(View.GONE);
        working(getString(R.string.update_checking_title), getString(R.string.update_checking_detail));
        WORK.execute(() -> {
            try {
                JSONObject update = TvCloud.updateManifest(this);
                TvCloud.remember(this,update);
                long version = update.getLong("versionCode");
                int level = TvCloud.promptLevel(update);
                boolean required = level == UpdatePolicy.FORCE;
                if(version <= BuildConfig.VERSION_CODE) {
                    ProductEvents.send(this, "update", "step", "check", "result", "current", "trigger", trigger());
                    TvCloud.prefs(this).edit().putLong("requiredVersion",0).apply();
                    runOnUiThread(()->{
                        if(isFinishing() || isDestroyed()) return;
                        mandatory(false);
                        settle(R.drawable.ic_update_latest, GREEN, getString(R.string.update_latest_title),
                                getString(R.string.update_latest_detail, BuildConfig.VERSION_NAME));
                        later.setVisibility(View.GONE);
                        offer(R.string.update_done, this::finish);
                    });
                    return;
                }
                String url = update.getString("url"), hash = update.getString("sha256");
                if(!TvCloud.allowedUpdateUrl(url) || !hash.matches("[a-fA-F0-9]{64}")) throw new IOException("Invalid update");
                String name = update.optString("versionName", Long.toString(version));
                String notes = TvCloud.releaseNotes(update, CompatApi.locale(getResources().getConfiguration()));
                ProductEvents.send(this, "update", "step", "check", "result", "available", "trigger", trigger(), "required", required ? 1 : 0,
                        "level", UpdatePolicy.name(level));
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed()) return;
                    TvCloud.prefs(this).edit().putLong("requiredVersion",required?version:0).apply();
                    showAvailable(version, name, level, notes, () -> download(url, hash, version, name));
                });
            } catch(Exception e) {
                android.util.Log.w("GenTV.Update", "Update check failed", e);
                ProductEvents.send(this, "update", "step", "check", "result", "fail", "trigger", trigger(), "reason", updateFailure(e));
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed()) return;
                    mandatory(TvCloud.required(this));
                    failed(false, this::check);
                });
            }
        });
    }

    private void showAvailable(long version, String name, int level, String notes, Runnable upgrade) {
        boolean required = level == UpdatePolicy.FORCE;
        mandatory(required);
        settle(R.drawable.ic_qs_update, BLUE, getString(R.string.update_available_title, name),
                (required ? getString(R.string.cloud_required) + "\n" : "") + getString(R.string.update_available_detail));
        newVersion.setText(getString(R.string.update_new_version, name));
        newVersion.setVisibility(View.VISIBLE);
        if (!notes.isEmpty()) {
            releaseNotesBody.setText(notes);
            releaseNotesPanel.setVisibility(View.VISIBLE);
        }
        offer(R.string.cloud_upgrade_now, upgrade);
        // Only the prompt Home opened offers silencing it, and only at the standard level.
        boolean skippable = UpdatePolicy.skippable(level) && getIntent().getBooleanExtra("check", false);
        skip.setVisibility(skippable ? View.VISIBLE : View.GONE);
        if (skippable) {
            skip.setOnClickListener(v -> {
                TvCloud.skip(this, version);
                ProductEvents.send(this, "update", "step", "skip", "result", "ok");
                finish();
            });
        }
    }

    private void download(String url,String hash,long version,String name) { download(url, hash, version, name, true); }
    private void download(String url,String hash,long version,String name,boolean tryBackup) {
        working(getString(R.string.update_downloading_title, name), getString(R.string.update_downloading_detail, 0));
        ProductEvents.send(this, "update", "step", "download", "result", "start", "route", tryBackup ? "primary" : "backup");
        WORK.execute(()->{
            File file = new File(getCacheDir(),"updates/gentv.apk.part");
            try {
                file.getParentFile().mkdirs();
                // A GitHub release goes through the download proxies first; each route is downloaded and hashed on
                // its own, so a slow, broken or redirecting proxy only moves the download to the next route.
                Exception routeFailure = null;
                for (String route : TvCloud.updateRoutes(url)) {
                    try {
                        fetchUpdate(route, file, hash, name);
                        routeFailure = null;
                        break;
                    } catch (Exception failure) {
                        android.util.Log.w("GenTV.Update", "Update route failed: " + route, failure);
                        routeFailure = failure;
                        file.delete();
                    }
                }
                if (routeFailure != null) throw routeFailure;
                // fetchUpdate already verified the full checksum. Verify this same file's package before publishing it.
                UpdatePackage.verifyArchive(this, file, version);
                File ready = UpdatePackage.cachedFile(file.getParentFile(), version, hash);
                if (!file.renameTo(ready)) throw new IOException("Cannot commit update");
                if (!TvCloud.prefs(this).edit().putString("pendingHash", hash).putLong("pendingVersion", version).commit()) {
                    throw new IOException("Cannot save pending update");
                }
                ProductEvents.send(this, "update", "step", "download", "result", "ok", "route", tryBackup ? "primary" : "backup");
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    installing = true;
                    installHandoff.whenResumed(() -> installVerified(ready));
                });
            } catch(Exception e) {
                android.util.Log.w("GenTV.Update", "Update download failed", e); file.delete();
                ProductEvents.send(this, "update", "step", "download", "result", "fail", "route", tryBackup ? "primary" : "backup",
                        "reason", updateFailure(e));
                if (tryBackup && url.startsWith(TvCloud.BASE + "releases/")) {
                    try {
                        JSONObject backup = TvCloud.backupUpdateManifest(this);
                        if (backup.getLong("versionCode") != version || !hash.equalsIgnoreCase(backup.getString("sha256")))
                            throw new IOException("Backup does not match selected release");
                        String alternate = backup.getString("url");
                        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) download(alternate, hash, version, name, false); });
                        return;
                    } catch (Exception backupError) { android.util.Log.w("GenTV.Update", "Backup download unavailable", backupError); }
                }
                runOnUiThread(()->failed(true, () -> download(url, hash, version, name, true))); }
        });
    }
    /** Downloads one route into {@code file} and checks the pinned SHA-256; the caller checks the package. */
    private void fetchUpdate(String route, File file, String hash, String name) throws Exception {
        HttpURLConnection c = TvCloud.openUpdate(route);
        try (HttpResponse response = new HttpResponse(c)) {
            if(response.status()!=200) throw new IOException("Download refused");
            String type = c.getContentType();
            if (type != null && type.startsWith("text/html")) throw new IOException("Download returned a page");
            long length=c.getContentLength();
            if(length>UpdatePackage.MAX_APK_BYTES) throw new IOException("APK too large");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=response.takeBody(); OutputStream out=new FileOutputStream(file)) {
                byte[] buf = new byte[8192];
                long total = 0;
                int n, lastPercent = -1;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > UpdatePackage.MAX_APK_BYTES) throw new IOException("APK too large");
                    out.write(buf, 0, n);
                    digest.update(buf, 0, n);
                    if (length > 0) {
                        int percent = (int) Math.min(100, total * 100 / length);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            runOnUiThread(() -> showProgress(percent));
                        }
                    }
                }
            }
            runOnUiThread(()->{ if(!isFinishing()&&!isDestroyed()) working(getString(R.string.update_downloading_title, name), getString(R.string.update_verifying)); });
            StringBuilder actual=new StringBuilder(); for(byte b:digest.digest()) actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            if(!hash.equalsIgnoreCase(actual.toString())) throw new IOException("Checksum mismatch");
        } finally { c.disconnect(); }
    }
    private void showProgress(int percent) {
        if (isFinishing() || isDestroyed()) return;
        badge.progress(R.drawable.ic_qs_update, BLUE, percent / 100f);
        detail.setText(getString(R.string.update_downloading_detail, percent));
    }

    private void install() {
        if (installing || isFinishing() || isDestroyed()) return;
        installing = true;
        working(getString(R.string.update_ready_title), getString(R.string.update_verifying));
        WORK.execute(() -> {
            try {
                File verified = UpdatePackage.verified(getApplicationContext());
                runOnUiThread(() -> installHandoff.whenResumed(() -> installVerified(verified)));
            } catch (Exception failure) {
                runOnUiThread(() -> installFailed(updateFailure(failure)));
            }
        });
    }

    private void installVerified(File verified) {
        if (isFinishing() || isDestroyed()) return;
        if (ApkInstaller.askPermission(this, "update")) {
            installing = false;
            settle(R.drawable.ic_qs_update, BLUE, getString(R.string.update_permission_title), getString(R.string.cloud_install_permission));
            offer(R.string.update_install_now, this::install);
            ProductEvents.send(this, "update", "step", "install", "result", "needs_permission");
            return;
        }
        ProductEvents.send(this, "update", "step", "install", "result", "start");
        java.util.concurrent.atomic.AtomicInteger handoffJobs = new java.util.concurrent.atomic.AtomicInteger();
        ApkInstaller.openScreen(this, verified, -1, task -> {
            handoffJobs.incrementAndGet();
            WORK.execute(() -> {
                try {
                    task.run();
                } finally {
                    // The installer posts route selection before returning. It can queue a session fallback there.
                    runOnUiThread(() -> {
                        if (handoffJobs.decrementAndGet() == 0) installHandoff.whenResumed(this::offerInstallAgain);
                    });
                }
            });
        }, () -> installFailed("installer_unavailable"));
    }

    private void offerInstallAgain() {
        if (!installing || isFinishing() || isDestroyed()) return;
        installing = false;
        settle(R.drawable.ic_qs_update, BLUE, getString(R.string.update_ready_title), getString(R.string.cloud_install_confirm));
        offer(R.string.update_install_now, this::install);
    }

    private void installFailed(String reason) {
        if (isFinishing() || isDestroyed()) return;
        installing = false;
        ProductEvents.send(this, "update", "step", "install", "result", "fail", "reason", reason);
        TvCloud.prefs(this).edit().remove("pendingHash").remove("pendingVersion").apply();
        failed(true, this::check);
    }
}
