package com.gentv.tv;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.graphics.drawable.DrawableCompat;

import com.google.zxing.WriterException;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.text.NumberFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** TV share-code entry, app catalog and system installer handoff. */
public final class ShareCodeActivity extends Activity {
    private static final int TEXT_COLOR = 0xFFF5F7FA;
    private static final int FOCUS_TEXT_COLOR = 0xFF121418;
    private static final String STATE_APPS_URL = "appsUrl";
    private static final String STATE_APPS_NAME = "appsName";
    private static final String STATE_APPS_ONLY = "appsOnly";
    private static final int TILE_HEIGHT = 76;
    private static final int TILE_ICON = 46;
    private static final float TILE_LIFT = 1.025f;
    private static final String STATE_CODE = "code";
    private static final String STATE_ADDING = "adding";
    private static final String STATE_SAVED_CODE = "savedCode";
    private static final String STATE_PENDING_APK = "pendingApk";
    private static final String STATE_INSTALL_PACKAGE = "installPackage";
    private static final String STATE_PLAYBACK_URL = "playbackUrl";
    private static final int REQUEST_INSTALL = 1;
    private static final int REQUEST_PLAY_SOURCE = 2;
    private static final String PLAYTV_PACKAGE = "com.ai.playtv";
    // Tivplay keeps this exported alias when it moves the internal activity.
    private static final String PLAYTV_IMPORT = "com.ai.playtv.ui.test.sourceentry.ShareSourceImportActivity";
    private static final String PLAY_SOURCE_ACTION = "com.ai.playtv.action.IMPORT_SHARED_SOURCE";
    private static final int MAX_ICON_PREVIEWS = 32;
    private static final int PANEL_ELEVATION_DP = 18;
    private static final long MIN_LOADING_MS = 300;
    private static final String TAG = "ShareCodeActivity";

    // Serialize APK writes and cleanup across activity recreation.
    private static final ExecutorService FILE_WORKER = Executors.newSingleThreadExecutor();

    private final ExecutorService catalogWorker = Executors.newSingleThreadExecutor();
    // Share-code lookups, deletes and syncs with the GenTV API, kept apart from catalog downloads.
    private final ExecutorService codeWorker = Executors.newSingleThreadExecutor();
    private final Handler resultHandler = new Handler(Looper.getMainLooper());
    private boolean deleting;
    private final Map<String, String> packageNames = new HashMap<>();
    private final Map<String, ApplicationInfo> installedApps = new HashMap<>();
    private final Set<String> installableApks = new HashSet<>();
    private LruCache<String, Bitmap> downloadedIcons = new LruCache<>(MAX_ICON_PREVIEWS);
    private FrameLayout scrim;
    private LinearLayout panel;
    private TextView title;
    private ShareCodeEntryView entry;
    private ShareCodeLinks links;
    private ShareCodeAddView addPage;
    private LanShareCodeReceiver receiver;
    private ShareCodeLinks.Link savedLink;
    private FrameLayout resolutionOverlay;
    private long resolutionOpenedAt;
    private FrameLayout results;
    private Button catalogBack;
    private String appsUrl;
    private String appsName;
    private boolean appsOnly;
    private View catalogHeader;
    private TextView catalogSubtitle;
    private TextView sourceNotice;
    private boolean motion;
    private View previousPageFocus;
    private ArrayAdapter<ShareCodeApkRepository.Apk> appsAdapter;
    private Dialog confirmationDialog;
    private Dialog downloadDialog;
    private Future<?> catalogTask;
    private Runnable catalogRetry;
    private long catalogRetryAt;
    private Future<?> downloadTask;
    private Future<?> cacheCleanup;
    private File pendingApk;
    private String pendingInstallPackage;
    private String pendingPlaybackUrl;
    // Compare down times so a held key and its release are treated as the same press.
    private long ignoreConfirmDownTimeThrough = -1;
    private long entryConfirmDownTime;
    private View entryConfirmFocus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0x6605070C);
        scrim.setOnClickListener(view -> finish());
        // The backdrop handles outside taps without taking remote focus from the panel.
        scrim.setFocusable(false);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setClickable(true);
        panel.setFocusable(false);
        scrim.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        title = new TextView(this);
        title.setTextColor(TEXT_COLOR);
        title.setTypeface(UiFont.get(this, R.string.font_medium));
        title.setGravity(Gravity.CENTER);
        panel.addView(title);

        setContentView(scrim);
        links = new ShareCodeLinks(this);
        // The installer may still hold a content URI when Android recreates this activity.
        File cache = getCacheDir();
        String installerFile = savedInstanceState == null
                ? null : savedInstanceState.getString(STATE_PENDING_APK);
        pendingApk = ShareCodeApkRepository.restoreInstallerFile(cache, installerFile);
        if (savedInstanceState != null) {
            pendingInstallPackage = savedInstanceState.getString(STATE_INSTALL_PACKAGE);
            pendingPlaybackUrl = savedInstanceState.getString(STATE_PLAYBACK_URL);
        }
        if (pendingApk == null) clearInstalledPlayerCache();
        if (savedInstanceState == null) clearApkCache();
        entry = new ShareCodeEntryView(this,
                savedInstanceState == null ? "" : savedInstanceState.getString(STATE_CODE, ""),
                this::openCode, this::addShareCode, this::openSavedLink, this::confirmDeleteLink);
        panel.addView(entry, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layoutEntryPanel();
        entry.showSavedLinks(links.list(), false);
        entry.focusCodeAction();
        Config appearance = Config.load(this);
        motion = appearance.animations && !appearance.reducedMotion;
        if (savedInstanceState == null) animateEntrance(scrim);
        codeWorker.execute(() -> {
            if (links.syncLocalLinks()) runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && addPage == null && results == null) {
                    entry.showSavedLinks(links.list(), false);
                }
            });
        });
        if (savedInstanceState != null && savedInstanceState.getBoolean(STATE_ADDING)) {
            createAddPage();
            ShareCodeLinks.Link restored = links.find(savedInstanceState.getString(STATE_SAVED_CODE));
            if (restored != null) showSavedCode(restored);
        }
        String restoredUrl = savedInstanceState == null ? null : savedInstanceState.getString(STATE_APPS_URL);
        if (restoredUrl != null && pendingPlaybackUrl == null) {
            resolveLink(restoredUrl, savedInstanceState.getString(STATE_APPS_NAME),
                    savedInstanceState.getBoolean(STATE_APPS_ONLY));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (appsUrl != null) state.putString(STATE_APPS_URL, appsUrl);
        if (appsName != null) state.putString(STATE_APPS_NAME, appsName);
        if (appsOnly) state.putBoolean(STATE_APPS_ONLY, true);
        state.putString(STATE_CODE, entry.code());
        state.putBoolean(STATE_ADDING, addPage != null);
        if (savedLink != null) state.putString(STATE_SAVED_CODE, savedLink.code);
        if (pendingApk != null) {
            state.putString(STATE_PENDING_APK, ShareCodeApkRepository.installerFileName(pendingApk));
            state.putString(STATE_INSTALL_PACKAGE, pendingInstallPackage);
        }
        if (pendingPlaybackUrl != null) state.putString(STATE_PLAYBACK_URL, pendingPlaybackUrl);
    }

    @Override
    protected void onDestroy() {
        stopReceiver();
        cancelCatalogRetry();
        catalogWorker.shutdownNow();
        codeWorker.shutdownNow();
        resultHandler.removeCallbacksAndMessages(null);
        cancelDownload();
        if (confirmationDialog != null) confirmationDialog.dismiss();
        if (downloadDialog != null) downloadDialog.dismiss();
        if (isFinishing() && pendingApk == null) clearApkCache();
        downloadedIcons.evictAll();
        ViewGroup page = findViewById(android.R.id.content);
        PageImages.release(page);
        page.removeAllViews();
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (addPage != null && savedLink == null) startReceiver();
    }

    @Override
    protected void onStop() {
        ShareCodeLinks.Link received = stopReceiver();
        // The receiver may finish saving before its main-thread callback is delivered.
        if (received != null && addPage != null && !isFinishing()) showSavedCode(received);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Home blurs behind the sheet, as it does behind the Control Center.
        ToolboxBackdrop.visible(this, true);
        refreshInstalledApps();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        if (pendingPlaybackUrl != null) {
            openPendingPlaybackSource();
            return;
        }
        if (catalogRetry != null) postCatalogRetry();
        // The installer or player can return without restoring focus to the keypad.
        if (entry != null && addPage == null && results == null && !entry.hasFocus()) {
            entry.focusCodeAction();
        }
    }

    @Override
    protected void onPause() {
        if (isFinishing()) ToolboxBackdrop.visible(this, false);
        super.onPause();
    }

    private void animateEntrance(View scrim) {
        if (!motion) return;
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(200).setInterpolator(CompatApi.easeOut()).start();
        panel.setAlpha(0f);
        panel.setTranslationY(dp(10));
        panel.setScaleX(0.96f);
        panel.setScaleY(0.96f);
        panel.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(CompatApi.easeOut()).start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isConfirmKey(event.getKeyCode())) {
            if (confirmationDialog != null || event.getDownTime() <= ignoreConfirmDownTimeThrough) return true;
            if (addPage == null && results == null && handleEntryConfirm(event)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handleEntryConfirm(KeyEvent event) {
        View focused = getCurrentFocus();
        int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !event.isLongPress()) {
            entryConfirmFocus = focused;
            entryConfirmDownTime = event.getDownTime();
            return false;
        }
        // A dialog can return focus while the remote is still repeating its confirmation press.
        boolean startedHere = focused != null && focused == entryConfirmFocus
                && event.getDownTime() == entryConfirmDownTime;
        if (action == KeyEvent.ACTION_UP) {
            entryConfirmFocus = null;
            return !startedHere;
        }
        if (action != KeyEvent.ACTION_DOWN) return false;
        if (!startedHere) return true;
        // Some remotes flag a long press before the View's own hold timer fires.
        if (event.isLongPress() && entry.performSavedCardLongClick(focused)) {
            ignoreConfirmDownTimeThrough = event.getDownTime();
            return true;
        }
        return false;
    }

    private static boolean isConfirmKey(int key) {
        return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (addPage == null && results == null && entry.handleKey(keyCode, event)) return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (results != null) closeApps();
        else if (addPage != null) closeAddPage();
        else super.onBackPressed();
    }

    private void openCode() {
        if (results != null || addPage != null || pendingPlaybackUrl != null
                || isFinishing() || isDestroyed()) return;
        String code = entry.code();
        ShareCodeLinks.Preset preset = links.preset(code);
        if (preset != null) {
            share("enter", "source", preset.apps ? "preset_apps" : "preset_play");
            if (preset.apps) resolveLink(preset.url, preset.name, true);
            else switchToPlaybackSource(preset.url);
            return;
        }
        ShareCodeLinks.Link link = links.find(code);
        if (link != null) {
            share("enter", "source", "saved");
            openSavedLink(link);
            return;
        }
        if (!TvCloud.enabled()) {
            share("enter", "source", "offline");
            showApps(ShareCodeApkRepository.DEFAULT_REPOSITORY, null);
            return;
        }
        // Codes from other TVs live on the GenTV server.
        share("enter", "source", "server");
        showResolutionPage();
        showLoading();
        FrameLayout loadingPage = results;
        long showResultAt = resolutionOpenedAt + MIN_LOADING_MS;
        catalogTask = codeWorker.submit(() -> {
            ShareCodeLinks.Link remote = null;
            int failure = 0;
            try {
                remote = ShareCodeLinks.lookup(code);
                if (remote == null) failure = R.string.share_code_not_found;
            } catch (IOException error) {
                Log.w(TAG, "Share code lookup failed: " + error.getClass().getSimpleName());
                failure = R.string.share_code_server_failed;
            }
            ShareCodeLinks.Link found = remote;
            int message = failure;
            postCatalogResult(loadingPage, showResultAt, () -> {
                catalogTask = null;
                share("lookup", "result", found != null ? "ok"
                        : message == R.string.share_code_not_found ? "not_found" : "network");
                if (found != null) {
                    resolveLink(found.url, found.name, false);
                } else {
                    closeApps();
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void addShareCode() {
        createAddPage();
        startReceiver();
    }

    private void createAddPage() {
        entry.setVisibility(View.GONE);
        title.setVisibility(View.GONE);
        addPage = new ShareCodeAddView(this);
        panel.addView(addPage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void startReceiver() {
        stopReceiver();
        if (!links.hasRoom()) {
            closeAddPage();
            return;
        }
        savedLink = null;
        String address = TvLan.localAddress();
        if (address != null) {
            try {
                receiver = new LanShareCodeReceiver(address, readShareForm(), links, (source, link) ->
                        runOnUiThread(() -> {
                            if (receiver != source || isFinishing() || isDestroyed()) return;
                            receiver = null;
                            share("add", "result", "ok");
                            showSavedCode(link);
                        }));
                String url = receiver.url();
                addPage.showReceiver(url, TvLan.qrCode(url), this::closeAddPage);
                receiver.start();
                return;
            } catch (IOException | WriterException error) {
                Log.w(TAG, "Could not open share-code receiver", error);
                stopReceiver();
            }
        }
        share("add", "result", "unavailable");
        addPage.showUnavailable(this::closeAddPage, this::startReceiver);
    }

    private String readShareForm() throws IOException {
        try (InputStream input = getAssets().open("share_code_form.html");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString("UTF-8");
        }
    }

    private void showSavedCode(ShareCodeLinks.Link link) {
        savedLink = link;
        addPage.showSaved(link, () -> openSavedLink(link),
                links.hasRoom() ? this::startReceiver : null, this::finish);
    }

    private ShareCodeLinks.Link stopReceiver() {
        LanShareCodeReceiver active = receiver;
        receiver = null;
        if (active == null) return null;
        active.close();
        return active.savedLink();
    }

    private void closeAddPage() {
        removeAddPage();
        entry.setVisibility(View.VISIBLE);
        entry.showSavedLinks(links.list(), true);
    }

    private void removeAddPage() {
        stopReceiver();
        panel.removeView(addPage);
        addPage = null;
        savedLink = null;
    }

    private void confirmDeleteLink(ShareCodeLinks.Link link) {
        showConfirmation(R.string.share_code_delete_prompt,
                getString(R.string.share_code_delete_detail, link.name, ShareCodeLinks.formatted(link.code)),
                R.string.share_code_remove, dialog -> deleteLink(dialog, link));
    }

    private void showConfirmation(int promptId, CharSequence detailText, int actionId, Consumer<Dialog> onConfirm) {
        if (confirmationDialog != null || isFinishing() || isDestroyed()) return;
        entryConfirmFocus = null;
        Dialog dialog = new Dialog(this);
        confirmationDialog = dialog;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(window -> {
            ignoreConfirmDownTimeThrough = SystemClock.uptimeMillis();
            confirmationDialog = null;
        });

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(entry.size(24), entry.size(20), entry.size(24), entry.size(20));
        content.setBackground(QuickSettingsGlass.dialogSurface(dp(20), dp(1)));
        TextView prompt = new TextView(this);
        prompt.setText(promptId);
        prompt.setTextColor(TEXT_COLOR);
        prompt.setTextSize(entry.textSize(18));
        prompt.setTypeface(UiFont.get(this, R.string.font_medium));
        content.addView(prompt);
        TextView name = new TextView(this);
        name.setText(detailText);
        name.setTextColor(0xFFB4B6BE);
        name.setTextSize(entry.textSize(14));
        LinearLayout.LayoutParams detail = new LinearLayout.LayoutParams(-1, -2);
        detail.topMargin = entry.size(8);
        content.addView(name, detail);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams actionRow = new LinearLayout.LayoutParams(-1, entry.size(36));
        actionRow.topMargin = entry.size(20);
        content.addView(actions, actionRow);
        Button cancel = ShareCodeEntryView.button(this, prompt.getTypeface(), getString(android.R.string.cancel),
                entry.textSize(14), entry.size(8), dialog::dismiss);
        actions.addView(cancel, new LinearLayout.LayoutParams(entry.size(84), -1));
        Button confirm = ShareCodeEntryView.button(this, prompt.getTypeface(), getString(actionId),
                entry.textSize(14), entry.size(8), () -> onConfirm.accept(dialog));
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(entry.size(84), -1);
        confirmParams.setMarginStart(entry.size(8));
        actions.addView(confirm, confirmParams);

        // Each dialog action takes a fresh press and runs when the key is released.
        long openedAt = SystemClock.uptimeMillis();
        dialog.setOnKeyListener((window, key, event) ->
                isConfirmKey(key) && (event.getDownTime() <= openedAt
                        || event.getRepeatCount() > 0 || event.isLongPress()));
        dialog.setContentView(content);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.42f);
            int available = getResources().getDisplayMetrics().widthPixels - dp(48);
            window.setLayout(Math.min(available, entry.size(320)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        cancel.requestFocusFromTouch();
    }

    private void deleteLink(Dialog dialog, ShareCodeLinks.Link link) {
        if (deleting) return;
        deleting = true;
        codeWorker.execute(() -> {
            boolean removed;
            try {
                links.delete(link.code);
                removed = true;
            } catch (IOException error) {
                Log.w(TAG, "Could not delete shared link: " + error.getClass().getSimpleName());
                removed = false;
            }
            boolean done = removed;
            runOnUiThread(() -> {
                deleting = false;
                if (isFinishing() || isDestroyed()) return;
                if (done) {
                    dialog.dismiss();
                    entry.showSavedLinks(links.list(), true);
                } else {
                    Toast.makeText(this, R.string.share_code_remove_failed, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void openSavedLink(ShareCodeLinks.Link link) {
        if (confirmationDialog != null || downloadDialog != null || pendingApk != null
                || isFinishing() || isDestroyed()) return;
        showApps(link.url, link.name);
    }

    @SuppressWarnings("deprecation")
    private void openPlaybackSource(String url) {
        if (!ShareCodeLinks.validPlaybackUrl(url)) {
            share("play_source", "result", "invalid_url");
            Toast.makeText(this, R.string.share_code_source_invalid_url, Toast.LENGTH_LONG).show();
            return;
        }
        PackageInfo player;
        try {
            player = getPackageManager().getPackageInfo(PLAYTV_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException missing) {
            share("play_source", "result", "not_installed");
            offerPlayTvDownload(false);
            return;
        }
        // The published 0.1.1 crashes in SourceEntryActivity when this asset is missing.
        if ("0.1.1".equals(player.versionName) && !hasPlayTvSourceForm(player.applicationInfo)) {
            share("play_source", "result", "outdated");
            offerPlayTvDownload(true);
            return;
        }
        Intent intent = new Intent(PLAY_SOURCE_ACTION)
                .setClassName(PLAYTV_PACKAGE, PLAYTV_IMPORT)
                .putExtra(Intent.EXTRA_TEXT, url);
        try {
            // Tivplay uses the result caller to verify that GenTV selected the source.
            startActivityForResult(intent, REQUEST_PLAY_SOURCE);
        } catch (ActivityNotFoundException | SecurityException error) {
            Log.w(TAG, "Could not launch the Tivplay source importer", error);
            share("play_source", "result", "launch_failed");
            offerPlayTvDownload(true);
        }
    }

    private boolean hasPlayTvSourceForm(ApplicationInfo player) {
        try (InputStream form = getPackageManager().getResourcesForApplication(player)
                .getAssets().open("lan_source_form.html")) {
            return form.read() != -1;
        } catch (IOException | PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    private void offerPlayTvDownload(boolean update) {
        if (downloadDialog != null || pendingApk != null) return;
        showConfirmation(
                update ? R.string.share_code_playtv_update_prompt : R.string.share_code_playtv_download_prompt,
                getText(update ? R.string.share_code_playtv_update_detail : R.string.share_code_playtv_download_detail),
                update ? R.string.share_code_playtv_download_update : R.string.share_code_playtv_download,
                dialog -> {
                    dialog.dismiss();
                    downloadApk(null);
                });
    }

    private void refreshInstalledApps() {
        if (appsAdapter == null) return;
        installedApps.clear();
        if (!packageNames.isEmpty()) {
            for (ApplicationInfo app : getPackageManager().getInstalledApplications(0)) {
                installedApps.put(app.packageName, app);
            }
        }
        appsAdapter.notifyDataSetChanged();
    }

    private void layoutEntryPanel() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) panel.getLayoutParams();
        size.width = Math.min(entry.size(640), metrics.widthPixels - dp(32));
        size.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        panel.setLayoutParams(size);
        panel.setPadding(entry.size(28), entry.size(26), entry.size(28), entry.size(26));
        // The Control Center's denser smoked glass for centred sheets; the pages carry their own headings.
        float radius = entry.size(30);
        panel.setBackground(QuickSettingsGlass.dialogSurface(radius, Math.max(1, dp(1))));
        CompatApi.roundClip(panel, radius);
        // The padding is the room a focused card or key grows into; the rounded outline still clips the sheet.
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        CompatApi.elevation(panel, dp(PANEL_ELEVATION_DP));
        title.setVisibility(View.GONE);
    }

    private void showApps(String url, String name) {
        if (results != null || pendingPlaybackUrl != null) return;
        resolveLink(url, name, false);
    }

    private void resolveLink(String url, String name, boolean appsOnly) {
        String normalized = ShareCodeLinks.shareUrl(url);
        if (normalized != null) url = normalized;
        String repository = ShareCodeApkRepository.repositoryPath(url);
        if (repository == null) {
            switchToPlaybackSource(url);
            return;
        }
        appsUrl = url;
        appsName = name;
        this.appsOnly = appsOnly;
        if (results == null) showResolutionPage();
        loadApps(repository);
    }

    private void switchToPlaybackSource(String url) {
        pendingPlaybackUrl = url;
        if (hasWindowFocus()) openPendingPlaybackSource();
    }

    private void openPendingPlaybackSource() {
        String url = pendingPlaybackUrl;
        pendingPlaybackUrl = null;
        if (isFinishing() || isDestroyed()) return;
        if (results != null) closeApps();
        openPlaybackSource(url);
    }

    private void showResolutionPage() {
        previousPageFocus = panel.findFocus();
        panel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        resolutionOverlay = new FrameLayout(this);
        resolutionOverlay.setBackgroundColor(0x3805070C);
        resolutionOverlay.setClickable(true);
        resolutionOverlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        CompatApi.elevation(resolutionOverlay, dp(PANEL_ELEVATION_DP + 1));
        results = new FrameLayout(this);
        results.setBackground(QuickSettingsGlass.dialogSurface(entry.size(24), Math.max(1, dp(1))));
        results.setPadding(entry.size(24), entry.size(22), entry.size(24), entry.size(22));
        int available = getResources().getDisplayMetrics().widthPixels - dp(48);
        resolutionOverlay.addView(results, new FrameLayout.LayoutParams(Math.min(entry.size(320), available),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        scrim.addView(resolutionOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        resolutionOpenedAt = SystemClock.uptimeMillis();
    }

    private void removeResolutionOverlay() {
        resolutionOverlay.removeView(results);
        scrim.removeView(resolutionOverlay);
        resolutionOverlay = null;
        panel.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private void showCatalog(String repository) {
        View previousPage = addPage == null ? entry : addPage;
        previousPage.setVisibility(View.GONE);
        removeResolutionOverlay();
        results.setBackground(null);
        results.setPadding(0, 0, 0, 0);

        DisplayMetrics metrics = getResources().getDisplayMetrics();
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) panel.getLayoutParams();
        size.width = Math.min(entry.size(760), metrics.widthPixels - dp(32));
        size.height = Math.min(entry.size(540), metrics.heightPixels - dp(48));
        panel.setLayoutParams(size);
        panel.setPadding(entry.size(24), entry.size(22), entry.size(24), entry.size(18));
        catalogHeader = catalogHeader(appsName, repository);
        panel.addView(catalogHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        results.setClipToPadding(false);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        layout.topMargin = entry.size(16);
        panel.addView(results, layout);
        // Stays under every state of the list: where the content comes from and who owns it.
        sourceNotice = catalogLabel(11, ShareCodeEntryView.INK_CAPTION, false);
        sourceNotice.setText(R.string.share_code_source_notice);
        sourceNotice.setMaxLines(2);
        sourceNotice.setEllipsize(TextUtils.TruncateAt.END);
        sourceNotice.setLineSpacing(entry.size(3), 1f);
        LinearLayout.LayoutParams noticeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noticeParams.topMargin = entry.size(12);
        noticeParams.leftMargin = noticeParams.rightMargin = entry.size(24);
        panel.addView(sourceNotice, noticeParams);
    }

    /** Back on the left; the shared link's name and its source centred, as on the add page. */
    private View catalogHeader(String name, String repository) {
        FrameLayout header = new FrameLayout(this);
        header.setClipChildren(false);
        catalogBack = catalogButton(R.string.share_code_back, this::closeApps);
        Drawable icon = DrawableCompat.wrap(CompatApi.drawable(this, R.drawable.ic_ext_back)).mutate();
        icon.setBounds(0, 0, entry.size(20), entry.size(20));
        DrawableCompat.setTintList(icon, catalogBack.getTextColors());
        catalogBack.setCompoundDrawablesRelative(icon, null, null, null);
        catalogBack.setCompoundDrawablePadding(entry.size(2));
        catalogBack.setPaddingRelative(entry.size(8), 0, entry.size(15), 0);
        header.addView(catalogBack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                entry.size(34), Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView heading = catalogLabel(19, ShareCodeEntryView.INK_LIGHT, true);
        heading.setText(name == null || name.isEmpty() ? getString(R.string.share_code_apps) : name);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        CompatApi.letterSpacing(heading, -0.01f);
        titles.addView(heading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        catalogSubtitle = catalogLabel(12, ShareCodeEntryView.INK_MUTED, false);
        catalogSubtitle.setText(sourceLabel(repository, -1));
        catalogSubtitle.setSingleLine(true);
        catalogSubtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = entry.size(6);
        titles.addView(catalogSubtitle, subtitleParams);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        titleParams.leftMargin = titleParams.rightMargin = entry.size(118);
        header.addView(titles, titleParams);
        return header;
    }

    private String sourceLabel(String repository, int count) {
        String source = "github.com/" + repository;
        return count < 0 ? source : source + "  ·  "
                + getResources().getQuantityString(R.plurals.share_code_app_count, count, count);
    }

    private TextView catalogLabel(int sp, int color, boolean medium) {
        TextView label = new TextView(this);
        label.setTypeface(UiFont.get(this, medium ? R.string.font_medium : R.string.font_regular));
        label.setIncludeFontPadding(false);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(color);
        label.setTextSize(entry.textSize(sp));
        return label;
    }

    private void closeApps() {
        pendingPlaybackUrl = null;
        cancelCatalogRetry();
        if (catalogTask != null) {
            catalogTask.cancel(true);
            catalogTask = null;
        }
        if (pendingApk == null) clearApkCache();
        appsAdapter = null;
        packageNames.clear();
        installedApps.clear();
        installableApks.clear();
        downloadedIcons.evictAll();
        if (resolutionOverlay != null) {
            removeResolutionOverlay();
        } else {
            panel.removeView(results);
            panel.removeView(catalogHeader);
            panel.removeView(sourceNotice);
        }
        results = null;
        sourceNotice = null;
        catalogHeader = null;
        catalogSubtitle = null;
        catalogBack = null;
        appsUrl = null;
        appsName = null;
        appsOnly = false;
        ignoreConfirmDownTimeThrough = SystemClock.uptimeMillis();
        layoutEntryPanel();
        View previousPage = addPage == null ? entry : addPage;
        previousPage.setVisibility(View.VISIBLE);
        View focus = previousPageFocus;
        previousPageFocus = null;
        if (focus == null || !focus.requestFocusFromTouch()) {
            if (addPage == null) entry.focusCodeAction();
            else addPage.focusAction();
        }
    }

    private void clearApkCache() {
        File cache = getCacheDir();
        cacheCleanup = FILE_WORKER.submit(() -> ShareCodeApkRepository.clearCache(cache));
    }

    private void loadApps(String repository) {
        cancelCatalogRetry();
        boolean refreshing = appsAdapter != null;
        if (!refreshing) {
            showLoading();
        }
        FrameLayout loadingPage = results;
        long showResultAt = refreshing ? 0L : resolutionOpenedAt + MIN_LOADING_MS;
        String sourceUrl = appsUrl;
        // Only general shared links use the player as a fallback when catalog lookup fails.
        boolean playbackFallback = !refreshing && !appsOnly && appsName != null
                && ShareCodeLinks.validPlaybackUrl(sourceUrl);
        Future<?> cleanup = cacheCleanup;
        // Fetch the catalog while the worker clears downloads left by a previous session.
        catalogTask = catalogWorker.submit(() -> {
            try {
                ShareCodeApkRepository.Catalog catalog = ShareCodeApkRepository.loadCatalog(this, repository);
                List<ShareCodeApkRepository.Apk> apks = catalog.apks;
                if (cleanup != null) cleanup.get();
                Map<String, String> knownPackages =
                        ShareCodeApkRepository.resolvePackageNames(this, apks);
                Set<String> available = new HashSet<>();
                LruCache<String, Bitmap> previews = new LruCache<>(MAX_ICON_PREVIEWS);
                for (ShareCodeApkRepository.Apk apk : apks) {
                    if (Thread.currentThread().isInterrupted()) return;
                    File cached = completedApk(apk);
                    if (cached == null || available.contains(apk.cacheKey)) continue;
                    ApplicationInfo archive = ShareCodeApkRepository.inspectDownload(this, apk, cached);
                    if (archive == null) continue;
                    available.add(apk.cacheKey);
                    knownPackages.put(apk.cacheKey, archive.packageName);
                    Bitmap icon = ShareCodeApkRepository.readArchiveIcon(this, archive);
                    if (icon != null) previews.put(apk.cacheKey, icon);
                }
                postCatalogResult(loadingPage, showResultAt, () -> {
                    catalogTask = null;
                    ignoreConfirmDownTimeThrough = SystemClock.uptimeMillis();
                    packageNames.clear();
                    packageNames.putAll(knownPackages);
                    installableApks.clear();
                    installableApks.addAll(available);
                    downloadedIcons = previews;
                    if (apks.isEmpty()) {
                        if (!refreshing) share("resolve", "result", appsOnly ? "empty" : "play_source");
                        if (appsOnly) showStatus(getText(R.string.share_code_no_apps), null);
                        else switchToPlaybackSource(sourceUrl);
                    } else {
                        if (!refreshing) share("resolve", "result", "ok", "apps", apks.size());
                        if (!refreshing) showCatalog(repository);
                        showList(apks);
                        refreshInstalledApps();
                        if (catalog.retryAt > 0) {
                            catalogSubtitle.setText(R.string.share_code_cached_title);
                            scheduleCatalogRetry(repository, catalog.retryAt);
                        }
                    }
                });
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (IOException | JSONException | ExecutionException error) {
                if (Thread.currentThread().isInterrupted()) return;
                Log.w(TAG, "Could not load the shared APK list", error);
                postCatalogResult(loadingPage, showResultAt, () -> {
                    catalogTask = null;
                    ignoreConfirmDownTimeThrough = SystemClock.uptimeMillis();
                    if (!refreshing) share("resolve", "result", playbackFallback ? "play_source" : "fail",
                            "reason", error instanceof ShareCodeApkRepository.CatalogRateLimit ? "rate_limit"
                                    : error instanceof JSONException ? "invalid" : ProductEvents.reason(error.getCause() != null ? error.getCause() : error));
                    if (playbackFallback) {
                        switchToPlaybackSource(sourceUrl);
                    } else if (error instanceof ShareCodeApkRepository.CatalogRateLimit) {
                        long retryAt = ((ShareCodeApkRepository.CatalogRateLimit) error).retryAt;
                        if (!refreshing) showRateLimitStatus(retryAt);
                        scheduleCatalogRetry(repository, retryAt);
                    } else if (refreshing) {
                        Toast.makeText(this, R.string.share_code_refresh_failed, Toast.LENGTH_LONG).show();
                    } else {
                        showStatus(getText(R.string.share_code_load_failed), () -> loadApps(repository));
                    }
                });
            }
        });
    }

    private void postCatalogResult(FrameLayout page, long showAt, Runnable action) {
        resultHandler.postAtTime(() -> {
            if (results == page && !isFinishing() && !isDestroyed()) action.run();
        }, showAt);
    }

    private void showRateLimitStatus(long retryAt) {
        long delay = Math.max(0, retryAt - SystemClock.elapsedRealtime());
        String time = DateFormat.getTimeFormat(this).format(new Date(System.currentTimeMillis() + delay));
        showStatus(getString(R.string.share_code_rate_limited, time), null);
    }

    private void scheduleCatalogRetry(String repository, long retryAt) {
        catalogRetryAt = retryAt;
        catalogRetry = () -> {
            // Let the download dialog or installer keep control until the sheet regains focus.
            if (!isFinishing() && !isDestroyed() && hasWindowFocus()) loadApps(repository);
        };
        postCatalogRetry();
    }

    private void postCatalogRetry() {
        results.removeCallbacks(catalogRetry);
        results.postDelayed(catalogRetry, Math.max(0, catalogRetryAt - SystemClock.elapsedRealtime()));
    }

    private void cancelCatalogRetry() {
        if (catalogRetry == null) return;
        results.removeCallbacks(catalogRetry);
        catalogRetry = null;
    }

    private Button catalogButton(int label, Runnable action) {
        return ShareCodeEntryView.button(this, title.getTypeface(), getString(label), entry.textSize(13),
                entry.size(17), action);
    }

    /** While the link resolves; once a GitHub address is known it is shown in a glass capsule. */
    private void showLoading() {
        ignoreConfirmDownTimeThrough = SystemClock.uptimeMillis();
        LinearLayout status = resolutionStatus();
        String address = appsUrl;
        TextView message = catalogLabel(16, ShareCodeEntryView.INK_LIGHT, true);
        message.setText(address == null ? R.string.share_code_loading : R.string.share_code_resolving);
        if (motion) {
            ProgressBar spinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
            spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams spinnerLayout = new LinearLayout.LayoutParams(entry.size(30), entry.size(30));
            spinnerLayout.bottomMargin = entry.size(14);
            status.addView(spinner, spinnerLayout);
        }
        status.addView(message);
        if (address != null) {
            status.setContentDescription(getString(R.string.share_code_resolving_source, address));
            TextView source = catalogLabel(13, ShareCodeEntryView.INK_LIGHT, false);
            source.setText(addressText(address));
            source.setSingleLine(true);
            // Owner and repository sit at the end of the address, so the middle gives way first.
            source.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            source.setPadding(entry.size(14), 0, entry.size(14), 0);
            source.setBackground(ShareCodeEntryView.surface(entry.size(16), 0x0DFFFFFF, Math.max(1, dp(1)), 0x1AFFFFFF));
            LinearLayout.LayoutParams sourceParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, entry.size(32));
            sourceParams.topMargin = entry.size(14);
            status.addView(source, sourceParams);
            status.announceForAccessibility(status.getContentDescription());
        }
        addStatusAction(status, R.string.share_code_back, this::closeApps);
    }

    /** The scheme recedes and the host steps back, so the owner and repository carry the address. */
    private static CharSequence addressText(String address) {
        SpannableString text = new SpannableString(address);
        int scheme = address.indexOf("://");
        int hostStart = scheme < 0 ? 0 : scheme + 3;
        if (scheme > 0) {
            text.setSpan(new ForegroundColorSpan(ShareCodeEntryView.INK_CAPTION), 0, hostStart,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int path = address.indexOf('/', hostStart);
        if (path > hostStart) {
            text.setSpan(new ForegroundColorSpan(ShareCodeEntryView.INK_MUTED), hostStart, path,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    private LinearLayout resolutionStatus() {
        results.removeAllViews();
        LinearLayout status = new LinearLayout(this);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER);
        results.addView(status, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return status;
    }

    private void showStatus(CharSequence message, Runnable retry) {
        LinearLayout status = resolutionStatus();
        FrameLayout badge = new FrameLayout(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x14FFFFFF);
        circle.setStroke(1, 0x1FFFFFFF);
        badge.setBackground(circle);
        ImageView glyph = new ImageView(this);
        glyph.setImageResource(R.drawable.ic_share_code_offline);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(ShareCodeEntryView.INK_SOFT));
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        badge.addView(glyph, new FrameLayout.LayoutParams(entry.size(28), entry.size(28), Gravity.CENTER));
        status.addView(badge, new LinearLayout.LayoutParams(entry.size(64), entry.size(64)));
        TextView feedback = catalogLabel(16, ShareCodeEntryView.INK_LIGHT, true);
        feedback.setText(message);
        LinearLayout.LayoutParams feedbackParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        feedbackParams.topMargin = entry.size(18);
        status.addView(feedback, feedbackParams);
        if (retry == null) {
            addStatusAction(status, R.string.share_code_back, this::closeApps);
            return;
        }
        TextView hint = catalogLabel(12, ShareCodeEntryView.INK_MUTED, false);
        hint.setText(R.string.share_code_load_failed_hint);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = entry.size(7);
        status.addView(hint, hintParams);
        addStatusAction(status, R.string.share_code_retry, retry);
    }

    private void addStatusAction(LinearLayout status, int label, Runnable action) {
        Button button = catalogButton(label, action);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(entry.size(120), entry.size(38));
        layout.topMargin = entry.size(22);
        status.addView(button, layout);
        button.requestFocusFromTouch();
    }

    private void showList(List<ShareCodeApkRepository.Apk> apks) {
        if (addPage != null) {
            removeAddPage();
            previousPageFocus = null;
            entry.showSavedLinks(links.list(), false);
        }
        results.removeAllViews();
        catalogSubtitle.setText(sourceLabel(ShareCodeApkRepository.repositoryPath(appsUrl), apks.size()));

        GridView grid = new GridView(this);
        grid.setId(View.generateViewId());
        grid.setNextFocusUpId(catalogBack.getId());
        catalogBack.setNextFocusDownId(grid.getId());
        grid.setNumColumns(2);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(entry.size(14));
        grid.setVerticalSpacing(entry.size(12));
        int inset = entry.size(8);
        // The padding holds the selected tile's lift and shadow. The list's frame (results) clips the grid to
        // its own bounds, so rows scrolled past the edge fade out there instead of drawing over the header.
        grid.setPadding(inset, inset, inset, inset);
        grid.setClipToPadding(false);
        grid.setClipChildren(false);
        results.setClipChildren(true);
        grid.setVerticalScrollBarEnabled(false);
        grid.setVerticalFadingEdgeEnabled(true);
        grid.setFadingEdgeLength(entry.size(28));
        grid.setCacheColorHint(0);
        grid.setSelector(new ColorDrawable());
        CompatApi.disableDefaultFocusHighlight(grid);

        appsAdapter = new ArrayAdapter<ShareCodeApkRepository.Apk>(
                this, android.R.layout.simple_list_item_1, apks) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                ApkTile tile = convertView == null ? new ApkTile() : (ApkTile) convertView;
                tile.bind(apks.get(position));
                // A recycled tile may still carry another position's lift or its running animation.
                boolean lifted = position == grid.getSelectedItemPosition() && grid.hasFocus();
                tile.animate().cancel();
                tile.setTag(R.id.share_code_spring_x, null);
                tile.setScaleX(lifted ? TILE_LIFT : 1f);
                tile.setScaleY(lifted ? TILE_LIFT : 1f);
                CompatApi.elevation(tile, lifted ? entry.size(10) : 0f);
                return tile;
            }
        };
        grid.setAdapter(appsAdapter);
        grid.setOnItemClickListener((parent, view, position, id) -> selectApk(apks.get(position)));
        // GridView keeps focus itself. Every visible tile is set from the current selection, so a tile the
        // selection left (or one recycled while lifted) always settles back into the grid.
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                liftSelected(grid);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                liftSelected(grid);
            }
        });
        grid.setOnFocusChangeListener((view, focused) -> liftSelected(grid));
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_IDLE) liftSelected(grid);
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) { }
        });
        results.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        grid.requestFocusFromTouch();
    }

    private void liftSelected(GridView grid) {
        View selected = grid.hasFocus() ? grid.getSelectedView() : null;
        for (int index = 0; index < grid.getChildCount(); index++) {
            View tile = grid.getChildAt(index);
            liftTile(tile, tile == selected);
        }
    }

    private void liftTile(View tile, boolean lifted) {
        float scale = lifted ? TILE_LIFT : 1f;
        // Already at (or heading to) this scale: leave a running animation alone.
        Object target = tile.getTag(R.id.share_code_spring_x);
        if (target instanceof Float && (Float) target == scale) return;
        tile.setTag(R.id.share_code_spring_x, scale);
        CompatApi.elevation(tile, lifted ? entry.size(10) : 0f);
        tile.animate().cancel();
        if (!motion) {
            tile.setScaleX(scale);
            tile.setScaleY(scale);
            return;
        }
        tile.animate().scaleX(scale).scaleY(scale).setDuration(150).setInterpolator(CompatApi.easeOut()).start();
    }

    /** A Control Center tile: app icon, name and version, and the next step as a pill. */
    private final class ApkTile extends LinearLayout {
        private final ImageView appIcon;
        private final TextView name;
        private final TextView detail;
        private final ImageView actionIcon;
        private final TextView actionText;

        ApkTile() {
            super(ShareCodeActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, entry.size(TILE_HEIGHT)));
            setPadding(entry.size(14), 0, entry.size(12), 0);
            int[] selected = {android.R.attr.state_selected};
            int[] idle = {};
            int radius = entry.size(18);
            StateListDrawable tiles = new StateListDrawable();
            tiles.addState(selected, ShareCodeEntryView.surface(radius, ShareCodeEntryView.FOCUS_WHITE, 0, 0));
            tiles.addState(idle, ShareCodeEntryView.surface(radius, 0x12FFFFFF, 1, 0x1AFFFFFF));
            setBackground(tiles);

            appIcon = new ImageView(ShareCodeActivity.this);
            appIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            appIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(appIcon, new LayoutParams(entry.size(TILE_ICON), entry.size(TILE_ICON)));

            LinearLayout texts = new LinearLayout(ShareCodeActivity.this);
            texts.setOrientation(VERTICAL);
            LayoutParams textsParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
            textsParams.setMarginStart(entry.size(14));
            textsParams.setMarginEnd(entry.size(10));
            addView(texts, textsParams);
            name = catalogLabel(15, ShareCodeEntryView.INK_LIGHT, true);
            name.setGravity(Gravity.START);
            name.setTextColor(new ColorStateList(new int[][]{selected, idle},
                    new int[]{ShareCodeEntryView.INK_DARK, ShareCodeEntryView.INK_LIGHT}));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            name.setMarqueeRepeatLimit(-1);
            texts.addView(name, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            detail = catalogLabel(12, ShareCodeEntryView.INK_MUTED, false);
            detail.setGravity(Gravity.START);
            detail.setTextColor(new ColorStateList(new int[][]{selected, idle},
                    new int[]{0x8C121418, ShareCodeEntryView.INK_MUTED}));
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            LayoutParams detailParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            detailParams.topMargin = entry.size(6);
            texts.addView(detail, detailParams);

            ColorStateList actionColors = new ColorStateList(new int[][]{selected, idle},
                    new int[]{0xFFFFFFFF, ShareCodeEntryView.INK_LIGHT});
            LinearLayout action = new LinearLayout(ShareCodeActivity.this);
            action.setGravity(Gravity.CENTER);
            action.setPadding(entry.size(10), 0, entry.size(13), 0);
            StateListDrawable pills = new StateListDrawable();
            pills.addState(selected, ShareCodeEntryView.surface(entry.size(15), ShareCodeEntryView.INK_DARK, 0, 0));
            pills.addState(idle, ShareCodeEntryView.surface(entry.size(15), 0x1AFFFFFF, 0, 0));
            action.setBackground(pills);
            addView(action, new LayoutParams(LayoutParams.WRAP_CONTENT, entry.size(30)));
            actionIcon = new ImageView(ShareCodeActivity.this);
            CompatApi.imageTint(actionIcon, actionColors);
            actionIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            action.addView(actionIcon, new LayoutParams(entry.size(15), entry.size(15)));
            actionText = catalogLabel(12, ShareCodeEntryView.INK_LIGHT, true);
            actionText.setTextColor(actionColors);
            LayoutParams actionTextParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            actionTextParams.setMarginStart(entry.size(5));
            action.addView(actionText, actionTextParams);
        }

        void bind(ShareCodeApkRepository.Apk apk) {
            ShareApkNames label = ShareApkNames.parse(apk.fileName);
            name.setText(label.title);
            String size = Formatter.formatShortFileSize(ShareCodeActivity.this, apk.size);
            detail.setText(label.version.isEmpty() ? size : label.version + "  ·  " + size);
            ApplicationInfo installed = installedApps.get(packageNames.get(apk.cacheKey));
            boolean downloaded = installableApk(apk) != null;
            Bitmap icon = downloaded ? downloadedIcons.get(apk.cacheKey) : null;
            if (installed != null) {
                appIcon.setImageDrawable(installed.loadIcon(getPackageManager()));
            } else if (icon != null) {
                appIcon.setImageBitmap(icon);
            } else {
                appIcon.setImageResource(placeholderIcon(apk.fileName));
            }
            int state;
            if (installed != null) {
                actionIcon.setImageResource(R.drawable.ic_share_code_open);
                actionText.setText(R.string.share_code_open);
                state = R.string.share_code_installed;
            } else if (downloaded) {
                actionIcon.setImageResource(R.drawable.ic_share_code_downloaded);
                actionText.setText(R.string.share_code_action_install);
                state = R.string.share_code_ready_to_install;
            } else {
                actionIcon.setImageResource(R.drawable.ic_qs_update);
                actionText.setText(R.string.share_code_action_get);
                state = R.string.share_code_not_downloaded;
            }
            setContentDescription(label.title + " " + label.version + ", " + getString(state));
        }
    }

    private static int placeholderIcon(String name) {
        // Catalog filenames include version suffixes. Match the app name so updates keep their artwork.
        if (name.startsWith("蓝莓音乐") || name.startsWith("融乐Music")) {
            return R.drawable.ic_share_placeholder_music;
        }
        if (name.startsWith("云漫") || name.startsWith("喵趣漫画")) {
            return R.drawable.ic_share_placeholder_comic;
        }
        if (name.contains("小说") || name.startsWith("小书亭") || name.startsWith("笔趣阁")
                || name.startsWith("省心英语")) {
            return R.drawable.ic_share_placeholder_book;
        }
        if (name.startsWith("扫描全能王")) return R.drawable.ic_share_placeholder_scan;
        if (name.startsWith("小猪电玩")) return R.drawable.ic_share_placeholder_game;
        if (name.startsWith("特效变声器")) return R.drawable.ic_share_placeholder_voice;
        if (name.contains("资源") || name.startsWith("搜盘器") || name.startsWith("磁宝库")) {
            return R.drawable.ic_share_placeholder_search;
        }
        if (name.startsWith("香蕉视频")) return R.drawable.ic_share_placeholder_banana;
        if (name.contains("影视") || name.contains("视频") || name.startsWith("剧荒")
                || name.startsWith("电影天堂") || name.startsWith("红枫影评")
                || name.startsWith("网飞猫") || name.startsWith("黑白弹幕")) {
            return R.drawable.ic_share_placeholder_video;
        }
        return R.drawable.ic_share_placeholder_app;
    }

    private void selectApk(ShareCodeApkRepository.Apk apk) {
        if (downloadDialog != null || pendingApk != null) return;
        if (openInstalledApp(packageNames.get(apk.cacheKey))) return;
        refreshInstalledApps();
        File cached = installableApk(apk);
        if (cached != null) openInstaller(cached, packageNames.get(apk.cacheKey));
        else downloadApk(apk);
    }

    private File completedApk(ShareCodeApkRepository.Apk apk) {
        // A completed transfer can still fail Android's archive parser.
        File file = ShareCodeApkRepository.completedFile(getCacheDir(), apk.cacheKey);
        return file.isFile() && file.length() == apk.size ? file : null;
    }

    private File installableApk(ShareCodeApkRepository.Apk apk) {
        return installableApks.contains(apk.cacheKey) ? completedApk(apk) : null;
    }

    private boolean openInstalledApp(String packageName) {
        if (packageName == null) return false;
        PackageManager packages = getPackageManager();
        try {
            packages.getApplicationInfo(packageName, 0);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
        if (ChildLock.locked(this)) {
            finish();
            return true;
        }
        Intent launch = CompatApi.leanbackLaunch(packages, packageName);
        if (launch == null) launch = packages.getLaunchIntentForPackage(packageName);
        try {
            if (launch != null) {
                startActivity(launch);
                return true;
            }
        } catch (ActivityNotFoundException | SecurityException error) {
            Log.w(TAG, "Could not launch the installed shared app", error);
        }
        Toast.makeText(this, R.string.share_code_open_failed, Toast.LENGTH_LONG).show();
        return true;
    }

    private void downloadApk(ShareCodeApkRepository.Apk listedApk) {
        boolean playTv = listedApk == null;
        String app = playTv ? "tivplay" : "listed";
        share("download", "result", "start", "app", app);
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.share_code_download_dialog, null);
        content.setBackground(QuickSettingsGlass.dialogSurface(dp(26), dp(1)));
        dialog.setContentView(content);

        TextView fileName = content.findViewById(R.id.share_download_name);
        fileName.setTypeface(UiFont.get(this, R.string.font_medium));
        String displayName = playTv ? getString(R.string.share_code_playtv_name)
                : ShareApkNames.parse(listedApk.fileName).title;
        fileName.setText(displayName);
        ImageView appIcon = content.findViewById(R.id.share_download_icon);
        appIcon.setImageResource(placeholderIcon(playTv ? displayName : listedApk.fileName));
        ProgressBar progress = content.findViewById(R.id.share_download_progress);
        TextView status = content.findViewById(R.id.share_download_status);
        TextView percentage = content.findViewById(R.id.share_download_percentage);
        percentage.setTypeface(UiFont.get(this, R.string.font_medium));
        NumberFormat percentFormat = NumberFormat.getPercentInstance();
        percentage.setText(percentFormat.format(0));
        if (playTv) {
            status.setText(R.string.share_code_playtv_lookup);
            progress.setIndeterminate(true);
            percentage.setVisibility(View.INVISIBLE);
        }

        TextView cancel = content.findViewById(R.id.share_download_cancel);
        cancel.setTypeface(UiFont.get(this, R.string.font_medium));
        CompatApi.disableDefaultFocusHighlight(cancel);
        cancel.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {}},
                new int[]{FOCUS_TEXT_COLOR, TEXT_COLOR}));
        cancel.setOnClickListener(view -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(window -> {
            if (downloadDialog != dialog) return;
            downloadDialog = null;
            cancelDownload();
        });
        // A held confirmation that opened the dialog must not also activate Cancel.
        long openedAt = SystemClock.uptimeMillis();
        dialog.setOnKeyListener((window, key, event) ->
                isConfirmKey(key) && event.getDownTime() <= openedAt);
        downloadDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.42f);
            int available = getResources().getDisplayMetrics().widthPixels - dp(48);
            window.setLayout(Math.min(available, dp(380)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        cancel.requestFocus();

        FrameLayout catalog = results;
        downloadTask = FILE_WORKER.submit(() -> {
            File file = null;
            try {
                ShareCodeApkRepository.Apk apk = playTv ? ShareCodeApkRepository.findPlayTvApk() : listedApk;
                if (apk == null) {
                    share("download", "result", "fail", "app", app, "reason", "not_found");
                    finishDownloadWithToast(dialog, R.string.share_code_playtv_apk_missing);
                    return;
                }
                if (playTv) {
                    runOnUiThread(() -> {
                        if (downloadDialog == dialog && dialog.isShowing()) fileName.setText(apk.fileName);
                    });
                }
                File target = playTv ? ShareCodeApkRepository.preparePlayerFile(getCacheDir(), apk.cacheKey)
                        : ShareCodeApkRepository.completedFile(getCacheDir(), apk.cacheKey);
                file = target;
                String totalSize = Formatter.formatShortFileSize(this, apk.size);
                ShareCodeApkRepository.download(apk, target, new ShareCodeApkRepository.Progress() {
                    @Override
                    public void update(int percent, long received) {
                        runOnUiThread(() -> {
                            if (downloadDialog != dialog || !dialog.isShowing()) return;
                            progress.setIndeterminate(false);
                            percentage.setVisibility(View.VISIBLE);
                            progress.setProgress(percent);
                            percentage.setText(percentFormat.format(percent / 100.0));
                            status.setText(getString(R.string.share_code_download_progress,
                                    Formatter.formatShortFileSize(ShareCodeActivity.this, received), totalSize));
                        });
                    }

                    @Override
                    public void reconnecting(int attempt, int maximum) {
                        runOnUiThread(() -> {
                            if (downloadDialog != dialog || !dialog.isShowing()) return;
                            status.setText(getString(R.string.share_code_download_reconnecting, attempt, maximum));
                        });
                    }
                });
                ApplicationInfo archive = ShareCodeApkRepository.inspectDownload(this, apk, target);
                if (archive == null || (playTv && !PLAYTV_PACKAGE.equals(archive.packageName))) {
                    ShareCodeApkRepository.deleteCachedApk(target);
                    throw new IOException("Downloaded APK does not match the requested app");
                }
                Bitmap icon = playTv ? null : ShareCodeApkRepository.readArchiveIcon(this, archive);
                runOnUiThread(() -> {
                    if (results != catalog || isFinishing() || isDestroyed()) return;
                    // A cancellation can arrive after validation. Keep the APK available in the
                    // current catalog and require another click before opening the installer.
                    if (!playTv) {
                        installableApks.add(apk.cacheKey);
                        packageNames.put(apk.cacheKey, archive.packageName);
                        if (icon != null) downloadedIcons.put(apk.cacheKey, icon);
                        refreshInstalledApps();
                    }
                    share("download", "result", "ok", "app", app);
                    if (downloadDialog != dialog || !dialog.isShowing()) return;
                    dismissFinishedDownload(dialog);
                    if (playTv || !openInstalledApp(archive.packageName)) {
                        openInstaller(target, archive.packageName);
                    }
                });
            } catch (IOException | JSONException | RuntimeException error) {
                if (file != null && !playTv) ShareCodeApkRepository.deleteCachedApk(file);
                if (Thread.currentThread().isInterrupted()) {
                    share("download", "result", "cancelled", "app", app);
                    return;
                }
                share("download", "result", "fail", "app", app, "reason", downloadFailure(error));
                Log.w(TAG, "Could not download shared APK", error);
                finishDownloadWithToast(dialog, playTv ? R.string.share_code_playtv_download_failed
                        : R.string.share_code_download_failed);
            }
        });
    }

    /** {@code share_code} events: {@code step} plus fixed attributes (docs/analytics-events.md). */
    private void share(String step, Object... attributes) {
        Object[] pairs = new Object[attributes.length + 2];
        pairs[0] = "step";
        pairs[1] = step;
        System.arraycopy(attributes, 0, pairs, 2, attributes.length);
        ProductEvents.send(this, "share_code", pairs);
    }

    /** Download failure kind for {@code share_code} and {@code extension} events. */
    static String downloadFailure(Throwable error) {
        if (error != null && "InvalidApk".equals(error.getClass().getSimpleName())) return "hash_mismatch";
        if (error instanceof IOException && "Downloaded APK does not match the requested app".equals(error.getMessage())) {
            return "package_mismatch";
        }
        if (error instanceof JSONException) return "invalid";
        return ProductEvents.reason(error);
    }

    private void finishDownloadWithToast(Dialog dialog, int message) {
        runOnUiThread(() -> {
            if (downloadDialog != dialog || !dialog.isShowing() || isFinishing() || isDestroyed()) return;
            dismissFinishedDownload(dialog);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private void dismissFinishedDownload(Dialog dialog) {
        // Clear the active dialog first so its dismiss listener skips cancellation.
        downloadTask = null;
        downloadDialog = null;
        dialog.dismiss();
    }

    private void cancelDownload() {
        if (downloadTask == null) return;
        // The file worker closes the transfer and leaves the saved bytes available for the next click.
        downloadTask.cancel(true);
        downloadTask = null;
    }

    @SuppressWarnings("deprecation")
    private void openInstaller(File apk, String packageName) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".updates", apk);
            Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true);
            pendingApk = apk;
            pendingInstallPackage = packageName;
            startActivityForResult(install, REQUEST_INSTALL);
            share("install", "result", "start", "app", PLAYTV_PACKAGE.equals(packageName) ? "tivplay" : "listed");
        } catch (RuntimeException error) {
            share("install", "result", "fail", "reason", "installer_unavailable");
            Log.w(TAG, "Could not open the APK installer", error);
            pendingApk = null;
            pendingInstallPackage = null;
            refreshInstalledApps();
            Toast.makeText(this, R.string.share_code_install_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PLAY_SOURCE) {
            share("play_source", "result", resultCode == RESULT_OK ? "ok" : "unsupported");
            if (resultCode != RESULT_OK) {
                Toast.makeText(this, R.string.share_code_source_unsupported, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != REQUEST_INSTALL) return;
        File installedApk = pendingApk;
        boolean playerInstall = PLAYTV_PACKAGE.equals(pendingInstallPackage);
        pendingApk = null;
        pendingInstallPackage = null;
        share("install", "result", resultCode == RESULT_OK ? "ok" : resultCode == RESULT_CANCELED ? "cancelled" : "fail",
                "app", playerInstall ? "tivplay" : "listed");
        if (playerInstall) {
            if (resultCode == RESULT_OK && installedApk != null) {
                FILE_WORKER.execute(() -> ShareCodeApkRepository.deleteCachedApk(installedApk));
            }
            clearInstalledPlayerCache();
        }
        if (results == null) clearApkCache();
        refreshInstalledApps();
        if (resultCode == RESULT_FIRST_USER) {
            Toast.makeText(this, R.string.share_code_install_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void clearInstalledPlayerCache() {
        FILE_WORKER.execute(() -> {
            try {
                ApplicationInfo player = getPackageManager().getApplicationInfo(PLAYTV_PACKAGE, 0);
                if (player.sourceDir != null) {
                    ShareCodeApkRepository.clearInstalledPlayerApk(getCacheDir(), new File(player.sourceDir));
                }
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep the download for a later install.
            } catch (InterruptedIOException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
