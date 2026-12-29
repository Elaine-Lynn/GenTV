package com.gentv.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DimenRes;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Floating Apple tvOS-style Control Center panel opened from the top-right controls icon or the
 * remote's Settings button when {@code settings_key_panel} is enabled. Runs in a translucent
 * companion task so playback or Home behind it stays intact; Back or tapping outside dismisses it.
 */
public final class QuickSettingsActivity extends Activity {
    static final String EXTRA_RESTORE_STATE = "gentv_restore_toolbox";
    static final String EXTRA_FROM_HOME = "gentv_toolbox_from_home";
    private static final int INK_DARK = 0xFF121418;
    private static final int INK_DARK_MUTED = 0x99121418;
    private static final int INK_LIGHT = 0xFFF5F7FA;
    private static final int INK_LIGHT_SOFT = 0xDBFFFFFF;
    private static final int INK_LIGHT_MUTED = 0xBDFFFFFF;
    private static final int INK_LIGHT_CAPTION = 0x70FFFFFF;
    private static final int FOCUS_WHITE = 0xF7FFFFFF;
    private static final int PRESSED_WHITE = 0xDDFFFFFF;

    private MemoryCleanupView memoryAnimation;
    private DesktopGuardDialog desktopGuardDialog;
    private WeakReference<Window> desktopWindow = new WeakReference<>(null);
    private DialogBackdrop panelBackdrop;
    private final DialogSlot<Dialog> infoDialog = new DialogSlot<>(Dialog::dismiss);
    /** The red dot on Software update while a newer GenTV is known (TvCloud.updateAvailable). */
    private View updateDot;
    private NewBadges newBadges;
    private NewBadgeView wallpapersBadge, extensionsBadge;
    private final Map<String, NewBadgeView> featureBadges = new LinkedHashMap<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener badgeChanges =
            (prefs, key) -> updateNewBadges();
    private KeyMappingDialog keyMappingDialog;
    /** Keep the panel alive while one of its own child pages is open. */
    private boolean awaitingPage;
    private View pageReturnFocus;
    private ImageView wallpaperThumbnail;
    private String wallpaperSelection;
    private int pageReturnFocusIndex = -1;
    private boolean animateFocus;
    private Typeface fontMedium;
    private Typeface fontRegular;
    private final Map<ViewGroup, List<View>> navigationRows = new LinkedHashMap<>();
    private View lastNavigationFocus;
    private float navigationAnchor = Float.NaN;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        CompatApi.releaseOrientation(this);
        super.onCreate(state);
        if (getIntent().getBooleanExtra(EXTRA_FROM_HOME, false)) {
            desktopWindow = new WeakReference<>(QuickSettingsGlass.homeWindow());
        }
        final Bundle restoredState = state != null ? state : getIntent().getBundleExtra(EXTRA_RESTORE_STATE);
        wallpaperSelection = BundledWallpapers.selected(this);
        awaitingPage = restoredState != null && restoredState.getBoolean("toolboxAwaitingPage", false);
        if (restoredState != null) navigationAnchor = restoredState.getFloat("toolboxNavigationAnchor", Float.NaN);
        if (restoredState != null) pageReturnFocusIndex = restoredState.getInt("toolboxPageFocus", -1);
        setContentView(R.layout.activity_quick_settings);
        Config appearance = Config.load(this);
        animateFocus = appearance.animations && !appearance.reducedMotion;
        fontMedium = UiFont.get(this, R.string.font_medium);
        fontRegular = UiFont.get(this, R.string.font_regular);
        newBadges = NewBadges.get(this);
        wallpapersBadge = new NewBadgeView(this, R.plurals.quick_new_wallpapers);
        extensionsBadge = new NewBadgeView(this, R.plurals.quick_new_extensions);

        View scrim = findViewById(R.id.scrim);
        scrim.setOnClickListener(v -> {
            if (memoryAnimation != null) memoryAnimation.close();
            else finishPanel();
        });
        scrim.setFocusable(false);

        View glassPanel = findViewById(R.id.panel);
        glassPanel.setFocusable(false);
        CompatApi.disableDefaultFocusHighlight(glassPanel);
        CompatApi.roundClip(glassPanel, getResources().getDimension(R.dimen.quick_settings_panel_radius));
        panelBackdrop = QuickSettingsGlass.frost(glassPanel, R.dimen.quick_settings_panel_radius, desktopWindow(), null);
        panelBackdrop.onClose(this::releasePanelCapture);

        if (getResources().getBoolean(R.bool.rtl_menu_bar)) {
            applyLeftEdgePosition(glassPanel);
        }

        if (!getIntent().hasExtra(EXTRA_RESTORE_STATE)) DialogMotion.enter(glassPanel);

        LinearLayout rows = findViewById(R.id.rows);

        // Editorial minimal header
        rows.addView(buildHeader());

        // Zone 1: 4 floating Apple Control Center circular medallions
        LinearLayout quickStrip = horizontalRow(rows, 14);
        View firstFocus = medallion(quickStrip, R.drawable.ic_qs_input, R.string.inputs,
                this::openInputs);
        medallion(quickStrip, R.drawable.ic_qs_wifi, R.string.quick_network,
                () -> SystemSettings.open(this, Settings.ACTION_WIFI_SETTINGS, this::startTarget));
        medallion(quickStrip, R.drawable.ic_qs_display, R.string.quick_display, displayBacklight::open);
        medallion(quickStrip, R.drawable.ic_qs_memory, R.string.quick_memory, this::showMemory);

        // Zone 2: Wallpaper & screensaver hero tile with the current wallpaper's cached thumbnail
        rows.addView(buildWallpaperHero());

        // Zone 3: 2x2 core bento control tiles
        // Gen extensions take the wide top tile; GenTV settings sits beside TV settings below it.
        LinearLayout coreRow1 = horizontalRow(rows, 10);
        bentoTile(coreRow1, R.drawable.ic_qs_extensions, R.string.quick_extensions, null, extensionsBadge, () -> {
            if (HomeContentRegistry.requireSupport(this)
                    && launch(new Intent(this, HomeContentSettingsActivity.class))) {
                newBadges.extensions.markSeen();
            }
        });

        LinearLayout coreRow2 = horizontalRow(rows, 8);
        bentoTile(coreRow2, R.drawable.ic_qs_sliders, R.string.quick_gentv_settings, "gentv_settings", null,
                this::openLauncher);
        bentoTile(coreRow2, R.drawable.ic_qs_system, R.string.tv_settings, "tv_system_settings", null,
                () -> SystemSettings.open(this, Settings.ACTION_SETTINGS, this::startTarget));

        // Zone 4: Unified frosted utility plate (four rows of two actions)
        rows.addView(buildUtilityPlate());
        updateNewBadges();

        // Wait for attachment so a touch-opened panel can leave touch mode and establish focus.
        if (restoredState == null) firstFocus.post(firstFocus::requestFocusFromTouch);
        else {
            int selected = restoredState.getInt("toolboxFocus", 0);
            rows.post(() -> {
                java.util.ArrayList<View> choices = rows.getFocusables(View.FOCUS_FORWARD);
                if (selected >= 0 && selected < choices.size()) choices.get(selected).requestFocusFromTouch();
                else firstFocus.requestFocusFromTouch();
            });
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        ViewGroup rows = findViewById(R.id.rows);
        state.putInt("toolboxFocus", rows.getFocusables(View.FOCUS_FORWARD).indexOf(getCurrentFocus()));
        state.putBoolean("toolboxAwaitingPage", awaitingPage);
        state.putInt("toolboxPageFocus", pageReturnFocusIndex);
        state.putFloat("toolboxNavigationAnchor", navigationAnchor);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        if (SystemSettings.onResume(this)) return;
        if (desktopGuardDialog != null && desktopGuardDialog.isShowing()) {
            desktopGuardDialog.resumeFullscreenBackdrop();
            desktopGuardDialog.refresh();
        }
        if (keyMappingDialog != null && keyMappingDialog.isShowing()) {
            keyMappingDialog.resumeFullscreenBackdrop();
            keyMappingDialog.refreshStatus();
        }
        if (updateDot != null) updateDot.setVisibility(TvCloud.updateAvailable(this) ? View.VISIBLE : View.GONE);
        String current = BundledWallpapers.selected(this);
        if (!awaitingPage && !wallpaperSelection.equals(current)) {
            wallpaperSelection = current;
            // Some TVs leave the visible Home STOPPED behind this translucent Activity. Hand it
            // control to apply the new wallpaper, then restore this panel and its navigation focus.
            ViewGroup rows = findViewById(R.id.rows);
            Bundle navigation = new Bundle();
            int selected = pageReturnFocusIndex >= 0 ? pageReturnFocusIndex
                    : rows.getFocusables(View.FOCUS_FORWARD).indexOf(getCurrentFocus());
            navigation.putInt("toolboxFocus", selected);
            navigation.putFloat("toolboxNavigationAnchor", navigationAnchor);
            startActivity(new Intent(this, MainActivity.class)
                    .putExtra(MainActivity.EXTRA_REOPEN_TOOLBOX, navigation));
            overridePendingTransition(0, 0);
            return;
        }
        // Home supplies the blurred live backdrop; keep this panel's smoked-glass surface.
        ToolboxBackdrop.visible(this, true);
        if (wallpaperThumbnail != null) WallpaperThumbnail.load(this, wallpaperThumbnail::setImageBitmap);
        newBadges.prefs.registerOnSharedPreferenceChangeListener(badgeChanges);
        updateNewBadges();
        if (TvCloud.enabled()) newBadges.refreshInBackground(HomeContentRegistry.supported());
    }

    private void updateNewBadges() {
        for (Map.Entry<String, NewBadgeView> entry : featureBadges.entrySet()) {
            entry.getValue().showNew(newBadges.isNew(entry.getKey()));
        }
        wallpapersBadge.showCount(newBadges.wallpapers.newCount());
        extensionsBadge.showCount(HomeContentRegistry.supported() ? newBadges.extensions.newCount() : 0);
    }

    /** Settings pressed again while the panel is up. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        finishPanel();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 701 || request == 702 || request == 703 || request == 704) {
            awaitingPage = false;
            if (request == 703 && desktopGuardDialog != null) desktopGuardDialog.onPageReturned();
            if (request == 704 && keyMappingDialog != null) keyMappingDialog.refreshStatus();
            View focus = pageReturnFocus;
            pageReturnFocus = null;
            // Dialog pages return to the dialog, which keeps its own focus.
            if (request != 703 && request != 704 && focus != null) focus.post(() -> {
                if (!isFinishing()) focus.requestFocusFromTouch();
            });
        }
        if (request == 701 && result == RESULT_OK && data != null
                && data.getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) {
            startActivity(new Intent(this, MainActivity.class)
                    .putExtra(LauncherSettingsActivity.EXTRA_REORDER, true));
        }
    }

    @SuppressLint("RtlHardcoded")
    private void applyLeftEdgePosition(View glassPanel) {
        FrameLayout.LayoutParams position = (FrameLayout.LayoutParams) glassPanel.getLayoutParams();
        position.gravity = Gravity.TOP | Gravity.LEFT;
        int inset = position.getMarginEnd();
        position.setMarginEnd(0);
        position.setMargins(inset, position.topMargin, 0, position.bottomMargin);
        glassPanel.setLayoutParams(position);
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(6), dp(2), dp(6), dp(2));

        TextView title = new TextView(this);
        title.setText(R.string.desktop_control_center);
        title.setTextColor(INK_LIGHT);
        title.setTextSize(15.5f);
        title.setTypeface(fontMedium);
        CompatApi.letterSpacing(title, -0.01f);
        title.setSingleLine(true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView brand = new TextView(this);
        brand.setText(String.format(java.util.Locale.US, "%s  %s",
                getString(R.string.app_name), BuildConfig.VERSION_NAME));
        brand.setTextColor(INK_LIGHT_CAPTION);
        brand.setTextSize(11f);
        brand.setTypeface(fontRegular);
        CompatApi.letterSpacing(brand, 0.03f);
        brand.setSingleLine(true);
        header.addView(brand, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return header;
    }

    private LinearLayout horizontalRow(LinearLayout parent, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMarginDp);
        parent.addView(row, params);
        return row;
    }

    /** Floating circular Apple Control Center medallion with caption underneath. */
    private View medallion(LinearLayout parent, int iconRes, int labelRes, Runnable action) {
        LinearLayout cell = new LinearLayout(this);
        cell.setId(View.generateViewId());
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.setPadding(dp(2), dp(2), dp(2), dp(2));
        cell.setFocusable(true);
        cell.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(cell);

        FrameLayout orb = new FrameLayout(this);
        GradientDrawable orbIdle = circleShape(0x1FFFFFFF, 0x2AFFFFFF);
        GradientDrawable orbFocused = circleShape(FOCUS_WHITE, 0x00FFFFFF);
        orb.setBackground(orbIdle);
        LinearLayout.LayoutParams orbParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        cell.addView(orb, orbParams);

        ImageView glyph = new ImageView(this);
        glyph.setImageResource(iconRes);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(INK_LIGHT));
        FrameLayout.LayoutParams glyphParams = new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER);
        orb.addView(glyph, glyphParams);

        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextColor(INK_LIGHT_MUTED);
        label.setTextSize(11f);
        label.setTypeface(fontMedium);
        CompatApi.letterSpacing(label, -0.01f);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(7);
        cell.addView(label, labelParams);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (parent.getChildCount() > 0) params.setMarginStart(dp(6));
        parent.addView(cell, params);
        registerNavigation(parent, cell);

        cell.setOnFocusChangeListener((view, focused) -> {
            orb.setBackground(focused ? orbFocused : orbIdle);
            CompatApi.elevation(orb, focused ? dpF(8) : 0f);
            CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : INK_LIGHT));
            label.setTextColor(focused ? 0xFFFFFFFF : INK_LIGHT_MUTED);
            marqueeWhileFocused(label, focused);
            animateScale(orb, focused ? 1.10f : 1f);
            label.animate().translationY(focused ? dpF(1.5f) : 0f)
                    .setDuration(animateFocus ? 140 : 0).start();
        });
        cell.setOnClickListener(v -> { v.requestFocusFromTouch(); quick(labelRes); action.run(); });
        return cell;
    }

    /** Full-width Wallpaper & screensaver hero module with the current wallpaper's framed thumbnail. */
    private View buildWallpaperHero() {
        LinearLayout card = new LinearLayout(this);
        card.setId(View.generateViewId());
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        card.setFocusable(true);
        card.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(card);
        card.setBackground(pillSurface(0x18FFFFFF, 0x24FFFFFF, R.dimen.quick_settings_wallpaper_radius));

        FrameLayout badge = new FrameLayout(this);
        GradientDrawable badgeIdle = circleShape(0x18FFFFFF, 0x16FFFFFF);
        GradientDrawable badgeFocused = circleShape(0x12000000, 0x00000000);
        badge.setBackground(badgeIdle);
        card.addView(badge, new LinearLayout.LayoutParams(dp(34), dp(34)));

        ImageView glyph = new ImageView(this);
        glyph.setImageResource(R.drawable.ic_qs_wallpaper);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(INK_LIGHT));
        badge.addView(glyph, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

        TextView title = new TextView(this);
        title.setText(R.string.quick_wallpaper);
        title.setTextColor(INK_LIGHT);
        title.setTextSize(14f);
        title.setTypeface(fontMedium);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMarginStart(dp(12));
        titleParams.setMarginEnd(dp(10));
        addTitleWithSubtitle(card, title, wallpapersBadge, titleParams);

        // Miniature framed wallpaper thumbnail, rendered from the wallpaper's source and kept on disk
        FrameLayout thumbFrame = new FrameLayout(this);
        final float thumbRadius = dpF(9);
        CompatApi.roundClip(thumbFrame, thumbRadius);
        thumbFrame.setBackground(roundRect(0x1FFFFFFF, 0, 9));
        ImageView thumb = new ImageView(this);
        wallpaperThumbnail = thumb;
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbFrame.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View thumbBorder = new View(this);
        GradientDrawable thumbBorderIdle = strokeOnly(0x45FFFFFF, 9);
        GradientDrawable thumbBorderFocused = strokeOnly(0x28000000, 9);
        thumbBorder.setBackground(thumbBorderIdle);
        thumbFrame.addView(thumbBorder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(dp(64), dp(38));
        thumbParams.setMarginEnd(dp(8));
        card.addView(thumbFrame, thumbParams);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_qs_chevron);
        CompatApi.imageTint(chevron, ColorStateList.valueOf(0x70FFFFFF));
        card.addView(chevron, new LinearLayout.LayoutParams(dp(15), dp(15)));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, QuickSettingsGlass.size(this, R.dimen.quick_settings_wallpaper_height));
        params.topMargin = QuickSettingsGlass.size(this, R.dimen.quick_settings_wallpaper_margin_top);
        card.setLayoutParams(params);

        card.setOnFocusChangeListener((view, focused) -> {
            marqueeWhileFocused(title, focused);
            CompatApi.elevation(view, focused ? dpF(8) : 0f);
            badge.setBackground(focused ? badgeFocused : badgeIdle);
            CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : INK_LIGHT));
            title.setTextColor(focused ? INK_DARK : INK_LIGHT);
            wallpapersBadge.setCardFocused(focused);
            CompatApi.imageTint(chevron, ColorStateList.valueOf(focused ? INK_DARK_MUTED : 0x70FFFFFF));
            thumbBorder.setBackground(focused ? thumbBorderFocused : thumbBorderIdle);
            animateScale(view, focused ? 1.022f : 1f);
        });
        card.setOnClickListener(v -> {
            v.requestFocusFromTouch();
            ProductEvents.send(this, "quick_panel", "item", "wallpaper");
            if (launch(new Intent(this, WallpaperGalleryActivity.class))) newBadges.wallpapers.markSeen();
        });
        registerNavigation(card, card);
        return card;
    }

    /** 2-column core bento glass module (clean, chevron-free Apple Control Center style). */
    private void bentoTile(LinearLayout parent, int iconRes, int labelRes, String featureKey,
                           NewBadgeView subtitle, Runnable action) {
        int verticalPadding = subtitle == null ? dp(8) : 0;
        LinearLayout card = new LinearLayout(this);
        card.setId(View.generateViewId());
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(13), verticalPadding, dp(11), verticalPadding);
        card.setFocusable(true);
        card.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(card);
        card.setBackground(pillSurface(0x17FFFFFF, 0x1EFFFFFF, R.dimen.quick_settings_feature_radius));

        ImageView glyph = new ImageView(this);
        glyph.setImageResource(iconRes);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(INK_LIGHT));
        card.addView(glyph, new LinearLayout.LayoutParams(dp(18), dp(18)));

        TextView title = new TextView(this);
        title.setText(labelRes);
        title.setTextColor(INK_LIGHT);
        title.setTextSize(13.5f);
        title.setTypeface(fontMedium);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(dp(10));
        NewBadgeView badge;
        if (subtitle != null) {
            addTitleWithSubtitle(card, title, subtitle, textParams);
            badge = subtitle;
        } else {
            card.addView(title, textParams);
            badge = addFeatureBadge(card, featureKey, false);
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                QuickSettingsGlass.size(this, R.dimen.quick_settings_feature_height), 1f);
        if (parent.getChildCount() > 0) params.setMarginStart(dp(9));
        parent.addView(card, params);
        registerNavigation(parent, card);

        card.setOnFocusChangeListener((view, focused) -> {
            marqueeWhileFocused(title, focused);
            CompatApi.elevation(view, focused ? dpF(8) : 0f);
            CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : INK_LIGHT));
            title.setTextColor(focused ? INK_DARK : INK_LIGHT);
            badge.setCardFocused(focused);
            animateScale(view, focused ? 1.028f : 1f);
        });
        bindTileAction(card, labelRes, featureKey, action);
    }

    private NewBadgeView addFeatureBadge(LinearLayout tile, String featureKey, boolean compact) {
        NewBadgeView badge = new NewBadgeView(this, compact);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(dp(compact ? 4 : 8));
        tile.addView(badge, params);
        featureBadges.put(featureKey, badge);
        return badge;
    }

    private void bindTileAction(View tile, int labelRes, String featureKey, Runnable action) {
        tile.setOnClickListener(view -> {
            view.requestFocusFromTouch();
            if (featureKey != null) {
                newBadges.markRead(featureKey);
                featureBadges.get(featureKey).showNew(false);
            }
            quick(labelRes);
            action.run();
        });
    }

    private void addTitleWithSubtitle(LinearLayout card, TextView title, NewBadgeView subtitle,
                                      LinearLayout.LayoutParams params) {
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        title.setIncludeFontPadding(false);
        text.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = dp(1);
        text.addView(subtitle, subtitleParams);
        card.addView(text, params);
    }

    /** Unified translucent grouped plate holding the 8 secondary system & utility actions. */
    private View buildUtilityPlate() {
        LinearLayout plate = new LinearLayout(this);
        plate.setOrientation(LinearLayout.VERTICAL);
        plate.setClipChildren(false);
        plate.setClipToPadding(false);
        plate.setBackground(roundRect(0x14FFFFFF, 0x1AFFFFFF, 18));
        plate.setPadding(dp(5), dp(5), dp(5), dp(5));

        LinearLayout.LayoutParams plateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plateParams.topMargin = dp(10);
        plate.setLayoutParams(plateParams);

        // Reading order: share code, file transfer, startup app, default Home, child mode, key mapping, update, about.
        LinearLayout r1 = plateRow(plate);
        utilityItem(r1, R.drawable.ic_qs_share_code, R.string.quick_share_code, "share_code",
                () -> launch(QuickSettingsGlass.from(this, ShareCodeActivity.class)));
        utilityItem(r1, R.drawable.ic_qs_file_upload, R.string.file_transfer_title, "file_transfer",
                () -> launch(new Intent(this, FileTransferActivity.class)));

        addHairlineDivider(plate);

        LinearLayout r2 = plateRow(plate);
        utilityItem(r2, R.drawable.ic_qs_startup, R.string.quick_start_app, "open_on_start",
                this::showOpenOnStart);
        utilityItem(r2, R.drawable.ic_qs_home, R.string.watchdog_title, "desktop_guard", this::showDesktopGuard);

        addHairlineDivider(plate);

        LinearLayout r3 = plateRow(plate);
        utilityItem(r3, R.drawable.ic_qs_shield, R.string.quick_child, "child_lock",
                () -> launch(new Intent(this, ChildSettingsActivity.class)));
        utilityItem(r3, R.drawable.ic_qs_remote, R.string.key_mapping_title, "key_mapping", this::showKeyMapping);

        addHairlineDivider(plate);

        LinearLayout r4 = plateRow(plate);
        utilityItem(r4, R.drawable.ic_qs_update, R.string.cloud_settings, "software_update",
                () -> launch(QuickSettingsGlass.from(this, CloudSettingsActivity.class)));
        utilityItem(r4, R.drawable.ic_qs_info, R.string.quick_about, "about_gentv", this::showAbout);

        return plate;
    }

    private LinearLayout plateRow(LinearLayout plate) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        plate.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void addHairlineDivider(LinearLayout plate) {
        View divider = new View(this);
        divider.setBackgroundColor(0x12FFFFFF);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(dpF(0.6f))));
        params.setMargins(dp(12), dp(2), dp(12), dp(2));
        plate.addView(divider, params);
    }

    private void utilityItem(LinearLayout row, int iconRes, int labelRes, String featureKey, Runnable action) {
        LinearLayout item = new LinearLayout(this);
        item.setId(View.generateViewId());
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(10), dp(6), dp(8), dp(6));
        item.setFocusable(true);
        item.setClickable(true);
        CompatApi.disableDefaultFocusHighlight(item);
        item.setBackground(pillSurface(0x00000000, 0x00000000, R.dimen.quick_settings_tool_radius));

        ImageView glyph = new ImageView(this);
        glyph.setImageResource(iconRes);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(0xCCFFFFFF));
        item.addView(glyph, new LinearLayout.LayoutParams(dp(16), dp(16)));

        TextView title = new TextView(this);
        title.setText(labelRes);
        title.setTextColor(INK_LIGHT_SOFT);
        title.setTextSize(12.5f);
        title.setTypeface(fontRegular);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(dp(9));
        item.addView(title, textParams);
        if (labelRes == R.string.cloud_settings) {
            updateDot = UpdateDot.view(item, getResources().getDisplayMetrics().density);
            updateDot.setVisibility(TvCloud.updateAvailable(this) ? View.VISIBLE : View.GONE);
        }
        NewBadgeView badge = addFeatureBadge(item, featureKey, true);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                QuickSettingsGlass.size(this, R.dimen.quick_settings_tool_height), 1f);
        if (row.getChildCount() > 0) params.setMarginStart(dp(4));
        row.addView(item, params);
        registerNavigation(row, item);

        item.setOnFocusChangeListener((view, focused) -> {
            marqueeWhileFocused(title, focused);
            CompatApi.elevation(view, focused ? dpF(6) : 0f);
            CompatApi.imageTint(glyph, ColorStateList.valueOf(focused ? INK_DARK : 0xCCFFFFFF));
            title.setTextColor(focused ? INK_DARK : INK_LIGHT_SOFT);
            title.setTypeface(focused ? fontMedium : fontRegular);
            badge.setCardFocused(focused);
            animateScale(view, focused ? 1.024f : 1f);
        });
        bindTileAction(item, labelRes, featureKey, action);
    }

    private static void marqueeWhileFocused(TextView label, boolean focused) {
        // The containing card owns D-pad focus, so explicitly select its label for TextView's marquee.
        label.setEllipsize(focused ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
        label.setMarqueeRepeatLimit(-1);
        label.setSelected(focused);
    }

    private void registerNavigation(ViewGroup row, View item) {
        item.setFocusableInTouchMode(true);
        List<View> items = navigationRows.get(row);
        if (items == null) {
            items = new ArrayList<>();
            navigationRows.put(row, items);
        }
        items.add(item);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        ToolboxFocusNavigation.Direction direction;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: direction = ToolboxFocusNavigation.Direction.LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: direction = ToolboxFocusNavigation.Direction.RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: direction = ToolboxFocusNavigation.Direction.UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: direction = ToolboxFocusNavigation.Direction.DOWN; break;
            default: return super.dispatchKeyEvent(event);
        }
        View focus = getCurrentFocus();
        List<List<View>> rows = new ArrayList<>();
        int rowIndex = -1, columnIndex = -1;
        for (List<View> registered : navigationRows.values()) {
            List<View> visible = new ArrayList<>();
            for (View item : registered) if (item.isShown() && item.isEnabled() && item.isFocusable()) visible.add(item);
            int column = visible.indexOf(focus);
            if (column >= 0) { rowIndex = rows.size(); columnIndex = column; }
            rows.add(visible);
        }
        // Dialogs and the memory-cleanup overlay own their own key handling.
        if (rowIndex < 0) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        float[][] centers = new float[rows.size()][];
        int[] location = new int[2];
        for (int row = 0; row < rows.size(); row++) {
            centers[row] = new float[rows.get(row).size()];
            for (int column = 0; column < centers[row].length; column++) {
                View item = rows.get(row).get(column);
                item.getLocationOnScreen(location);
                centers[row][column] = location[0] + item.getWidth() * .5f;
            }
        }
        if (lastNavigationFocus != null && focus != lastNavigationFocus) navigationAnchor = Float.NaN;
        ToolboxFocusNavigation.Result move = ToolboxFocusNavigation.move(centers, rowIndex, columnIndex,
                navigationAnchor, direction);
        View target = rows.get(move.row).get(move.column);
        if (target == focus) FocusBoundaryMotion.atBoundary();
        if (target == focus || target.requestFocus()) {
            navigationAnchor = move.anchor;
            lastNavigationFocus = target;
        }
        return true;
    }

    private void animateScale(View view, float target) {
        if (!animateFocus) {
            view.setScaleX(target);
            view.setScaleY(target);
            return;
        }
        springAxis(view, DynamicAnimation.SCALE_X, R.id.panel, target);
        springAxis(view, DynamicAnimation.SCALE_Y, R.id.rows, target);
    }

    private void springAxis(View view, DynamicAnimation.ViewProperty property, int tagKey, float target) {
        Object existing = view.getTag(tagKey);
        SpringAnimation anim;
        if (existing instanceof SpringAnimation) {
            anim = (SpringAnimation) existing;
        } else {
            anim = new SpringAnimation(view, property, target);
            SpringForce force = new SpringForce(target)
                    .setDampingRatio(0.74f)
                    .setStiffness(480f);
            anim.setSpring(force);
            view.setTag(tagKey, anim);
        }
        anim.animateToFinalPosition(target);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float dpF(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private GradientDrawable roundRect(int fillColor, int borderColor, int radiusDp) {
        return roundedPixels(fillColor, borderColor, dpF(radiusDp));
    }

    private GradientDrawable roundedPixels(int fillColor, int borderColor, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fillColor);
        shape.setCornerRadius(radius);
        if (borderColor != 0) {
            shape.setStroke(Math.max(1, Math.round(dpF(0.75f))), borderColor);
        }
        return shape;
    }

    private GradientDrawable strokeOnly(int borderColor, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x00000000);
        shape.setCornerRadius(dpF(radiusDp));
        shape.setStroke(Math.max(1, Math.round(dpF(0.75f))), borderColor);
        return shape;
    }

    private GradientDrawable circleShape(int fillColor, int borderColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fillColor);
        if (borderColor != 0) {
            shape.setStroke(Math.max(1, Math.round(dpF(0.75f))), borderColor);
        }
        return shape;
    }

    private StateListDrawable pillSurface(int idleFill, int idleBorder, @DimenRes int radiusRes) {
        float radius = getResources().getDimension(radiusRes);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, roundedPixels(FOCUS_WHITE, 0, radius));
        states.addState(new int[]{android.R.attr.state_pressed}, roundedPixels(PRESSED_WHITE, 0, radius));
        states.addState(new int[]{}, roundedPixels(idleFill, idleBorder, radius));
        return states;
    }

    /** {@code quick_panel} event named after the entry's label resource (a fixed identifier, not its text). */
    private void quick(int labelRes) {
        ProductEvents.send(this, "quick_panel", "item", getResources().getResourceEntryName(labelRes));
    }

    private void openInputs() {
        if (isFinishing()) return;
        Intent target = new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_VIEW_INPUTS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!SystemSettings.tryLaunch(this, target, intent -> {
            // Finish before singleTask Home can clear the panel from its task.
            finishPanel();
            startActivity(intent);
        })) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void finishPanel() {
        if (!isFinishing()) finish();
    }

    private boolean launch(Intent target) {
        if (SystemSettings.tryLaunch(this, target, this::startTarget)) return true;
        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        return false;
    }

    private void startTarget(Intent target) {
        if (target.getComponent() != null && getPackageName().equals(target.getComponent().getPackageName())) {
            startPage(target, 702);
        } else startActivity(target);
    }

    private void openLauncher() {
        openPage(new Intent(this, LauncherSettingsActivity.class), 701);
    }

    private boolean openPage(Intent target, int request) {
        boolean opened = SystemSettings.authorizationPage(target.getAction())
                ? SystemSettings.trySystemActivity(this, target, intent -> startPage(intent, request))
                : SystemSettings.tryLaunch(this, target, intent -> startPage(intent, request));
        if (opened) return true;
        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        return false;
    }

    private void startPage(Intent target, int request) {
        awaitingPage = true;
        pageReturnFocus = getCurrentFocus();
        ViewGroup rows = findViewById(R.id.rows);
        pageReturnFocusIndex = rows.getFocusables(View.FOCUS_FORWARD).indexOf(pageReturnFocus);
        try {
            ActivityTransitions.start(this, target, request);
        } catch (RuntimeException error) {
            awaitingPage = false;
            pageReturnFocus = null;
            pageReturnFocusIndex = -1;
            throw error;
        }
    }

    private void showMemory() {
        if (memoryAnimation != null || isFinishing()) return;
        startMemoryCleanup(getPreferences(MODE_PRIVATE).getInt("memory_adb_port", 0));
    }

    private void startMemoryCleanup(int port) {
        if (memoryAnimation != null) return;
        View previousFocus = getCurrentFocus();
        FrameLayout scrim = findViewById(R.id.scrim);
        View panel = findViewById(R.id.panel);
        ViewGroup panelScroll = findViewById(R.id.panelScroll);
        android.animation.TimeInterpolator ease = CompatApi.easeOut();
        // The rocket flies over the whole screen from the bottom on the panel's side. The panel stays in place,
        // dimmed, and its focus is held until the layer goes away.
        panelScroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (animateFocus) panel.animate().alpha(0.45f).setDuration(200).setInterpolator(ease).start();
        else panel.setAlpha(0.45f);
        boolean leftEdge = getResources().getBoolean(R.bool.rtl_menu_bar);
        memoryAnimation = new MemoryCleanupView(this, animateFocus, port, leftEdge, panel, () -> {
            MemoryCleanupView layer = memoryAnimation;
            if (layer == null) return;
            if (!layer.succeeded()) getPreferences(MODE_PRIVATE).edit().remove("memory_adb_port").apply();
            memoryAnimation = null;
            layer.setFocusable(false);
            Runnable removeLayer = () -> scrim.removeView(layer);
            if (animateFocus) {
                layer.animate().cancel();
                layer.animate().alpha(0f).setDuration(200).setInterpolator(ease).withEndAction(removeLayer).start();
                panel.animate().alpha(1f).setDuration(200).setInterpolator(ease).start();
            } else {
                removeLayer.run();
                panel.setAlpha(1f);
            }
            panelScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            if (previousFocus != null) previousFocus.requestFocus();
        });
        // Above the elevated glass panel, which would otherwise draw over a later sibling.
        CompatApi.elevation(memoryAnimation, dpF(24));
        scrim.addView(memoryAnimation, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (animateFocus) {
            memoryAnimation.setAlpha(0f);
            memoryAnimation.animate().alpha(1f).setDuration(200).setInterpolator(ease).start();
        }
        memoryAnimation.requestFocus();
    }

    private final DisplayBacklight displayBacklight = new DisplayBacklight(this,
            () -> SystemSettings.open(this, Settings.ACTION_DISPLAY_SETTINGS, this::startTarget));

    @Override protected void onPause() {
        newBadges.prefs.unregisterOnSharedPreferenceChangeListener(badgeChanges);
        displayBacklight.pause();
        infoDialog.dismiss();
        // Permission results and row focus still belong to the dialogs that opened the pages.
        if (desktopGuardDialog != null) desktopGuardDialog.pauseFullscreenBackdrop();
        if (keyMappingDialog != null) {
            keyMappingDialog.pauseCapture();
            keyMappingDialog.pauseFullscreenBackdrop();
        }
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (memoryAnimation != null) memoryAnimation.close();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        DialogBackdrop.dismissFullscreen(this);
        releasePanelCapture();
        infoDialog.close();
        if (memoryAnimation != null) memoryAnimation.dispose();
        if (isFinishing()) ToolboxBackdrop.visible(this, false);
        super.onDestroy();
    }

    Window desktopWindow() {
        Window window = desktopWindow.get();
        if (DialogBackdrop.validDecor(window) != null) return window;
        releasePanelCapture();
        return null;
    }

    private void releasePanelCapture() {
        desktopWindow.clear();
        DialogBackdrop capture = panelBackdrop;
        panelBackdrop = null;
        if (capture != null) capture.close();
    }

    @Override protected void onStop() {
        if (!awaitingPage) ToolboxBackdrop.visible(this, false);
        super.onStop();
        // The panel is transient: leaving it for Home, an app or another page closes it, so it never lingers in a
        // background task and resurfaces later. Keep it while a cleanup waits on ADB authorization,
        // or while an internal page is open so Back can restore the panel and its original focus.
        if (memoryAnimation == null && !awaitingPage && !isChangingConfigurations()) finishPanel();
    }



    private void showAbout() {
        View previousFocus = getCurrentFocus();
        DialogSlot.show(this, infoDialog, AboutSheet.create(this, () -> launch(QuickSettingsGlass.from(this, CloudSettingsActivity.class))),
                () -> { if (previousFocus != null) previousFocus.requestFocus(); });
    }

    private void showOpenOnStart() {
        DialogSlot.show(this, infoDialog, OpenOnStart.createPicker(this));
    }

    private void showDesktopGuard() {
        if (desktopGuardDialog != null && desktopGuardDialog.isShowing()) return;
        View previousFocus = getCurrentFocus();
        desktopGuardDialog = new DesktopGuardDialog(this, target -> openPage(target, 703));
        desktopGuardDialog.setOnDismissListener(ignored -> {
            desktopGuardDialog = null;
            if (!isFinishing() && previousFocus != null) previousFocus.requestFocus();
        });
        desktopGuardDialog.show();
    }

    private void showKeyMapping() {
        if (Build.VERSION.SDK_INT < 18) {
            Toast.makeText(this, R.string.key_mapping_legacy_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        if (keyMappingDialog != null && keyMappingDialog.isShowing()) return;
        View previousFocus = getCurrentFocus();
        // Accessibility settings opens as a page, so this transient panel stays behind it and returns to the dialog.
        keyMappingDialog = new KeyMappingDialog(this, target -> openPage(target, 704));
        keyMappingDialog.setOnDismissListener(ignored -> {
            keyMappingDialog = null;
            if (!isFinishing() && previousFocus != null) previousFocus.requestFocus();
        });
        keyMappingDialog.show();
    }
}
