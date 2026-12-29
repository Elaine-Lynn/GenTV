package com.gentv.tv;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;
import java.util.function.IntFunction;

/** Remote-friendly settings owned by the launcher. */
public final class LauncherSettingsActivity extends ActivityTransitions.Page {
    static final String EXTRA_REORDER = "com.gentv.tv.extra.REORDER_FROM_SETTINGS";

    private static final int[] SHAPES = {TileStyle.BANNER, TileStyle.SQUARE, TileStyle.CIRCLE};
    private static final int[] SHAPE_LABELS = {
            R.string.settings_shape_banner, R.string.settings_shape_square, R.string.settings_shape_circle
    };
    private static final int[] COLUMNS = ints(Config.MIN_COLUMNS, Config.MAX_COLUMNS);
    private static final int[] SPACINGS = ints(TileStyle.MIN_SPACING, TileStyle.MAX_SPACING);
    private static final int[] DOCK_OPACITIES = {100, 70, 50, 30};

    private final DialogSlot<Dialog> advancedPrompt = new DialogSlot<>(Dialog::dismiss);
    private AppLibraryDialog removedAppsLibrary;
    private boolean restoreRemovedAppsFocus;
    private SharedPreferences choices;
    private LinearLayout rows;
    private LauncherSettingRow shape;
    private LauncherSettingRow corner;
    private LauncherSettingRow columns;
    private LauncherSettingRow spacing;
    private LauncherSettingRow dock;
    private LauncherSettingRow animationsChoice;
    private LauncherSettingRow advancedChoice;
    private LauncherSettingRow systemFolderChoice;
    private SettingsPreview preview;
    private TextView summary;
    private TextView advancedHelp;
    private NumberFormat numbers;
    private NumberFormat percent;
    private boolean rtlSteps;
    private boolean animations;
    private boolean reducedMotion;
    private boolean advancedEffects;
    private boolean systemFolderCollects;
    private int rowsBelowDock;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @SuppressWarnings("deprecation") // LauncherLocale also supports the configuration locale on API 17.
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_launcher_settings);
        WallpaperBackdrop.apply(this, findViewById(R.id.settingsWallpaper));
        choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        Config config = Config.load(this);
        animations = config.animations;
        advancedEffects = config.animations && config.advancedEffects;
        reducedMotion = config.reducedMotion;
        rowsBelowDock = config.rowsBelowDock;
        systemFolderCollects = !SystemFolder.choices(this).off;

        numbers = NumberFormat.getIntegerInstance(getResources().getConfiguration().locale);
        percent = NumberFormat.getPercentInstance(getResources().getConfiguration().locale);
        boolean rtlMenu = getResources().getBoolean(R.bool.rtl_menu_bar);
        findViewById(R.id.settingsContent).setLayoutDirection(
                rtlMenu ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        if (rtlMenu) findViewById(R.id.settingsOtherEntriesLine).setScaleX(-1f);
        rtlSteps = getResources().getBoolean(R.bool.rtl_app_grid);

        rows = findViewById(R.id.settingsRows);
        preview = findViewById(R.id.settingsPreview);
        summary = findViewById(R.id.settingsSummary);
        advancedHelp = findViewById(R.id.settingsAdvancedHelp);
        advancedHelp.setText(getString(R.string.settings_detail_with_title,
                getString(R.string.advanced_effects), getString(R.string.advanced_effects_warning)));

        // Read saved settings independently of the TileStyle still in use by Home.
        int savedShape = choices.getInt(TileStyle.SHAPE_KEY, TileStyle.BANNER);
        int savedCorner = choices.getInt(TileStyle.CORNER_KEY, TileStyle.DEFAULT_CORNER_DP);
        int savedSpacing = choices.getInt(TileStyle.SPACING_KEY, TileStyle.MAX_SPACING);
        shape = stepper(R.id.shapeChoice, R.string.tile_shape_label,
                TileStyle.validShape(savedShape) ? savedShape : TileStyle.BANNER,
                SHAPES, value -> getString(SHAPE_LABELS[value]), TileStyle.SHAPE_KEY, "shape");
        corner = stepper(R.id.cornerChoice, R.string.corner_radius_label,
                TileStyle.validCorner(savedCorner) ? savedCorner : TileStyle.DEFAULT_CORNER_DP,
                TileStyle.CORNERS_DP, numbers::format, TileStyle.CORNER_KEY, "corner");
        columns = stepper(R.id.columnsChoice, R.string.columns_label, config.columns,
                COLUMNS, this::columnText, Config.COLUMNS_KEY, "columns");
        spacing = stepper(R.id.spacingChoice, R.string.tile_spacing_label,
                TileStyle.validSpacing(savedSpacing) ? savedSpacing : TileStyle.MAX_SPACING,
                SPACINGS, this::spacingText, TileStyle.SPACING_KEY, "spacing");
        dock = stepper(R.id.dockChoice, R.string.dock_opacity_label, config.dockOpacity,
                DOCK_OPACITIES, this::dockText, Config.DOCK_OPACITY_KEY, "dock_opacity");

        animationsChoice = row(R.id.animationsChoice, R.string.settings_animations);
        animationsChoice.bindToggle(v -> toggleAnimations());
        advancedChoice = row(R.id.advancedChoice, R.string.advanced_effects);
        advancedChoice.bindToggle(v -> toggleAdvanced());
        advancedChoice.setOnFocusChangeListener((v, focused) -> {
            summary.setVisibility(focused ? View.INVISIBLE : View.VISIBLE);
            advancedHelp.setVisibility(focused ? View.VISIBLE : View.INVISIBLE);
        });

        systemFolderChoice = row(R.id.systemFolderChoice, R.string.settings_system_folder);
        systemFolderChoice.bindToggle(v -> toggleSystemFolder());
        LauncherSettingRow removedApps = row(R.id.moreAppsChoice, R.string.settings_removed_apps);
        removedApps.setVisibility(config.appLibrary ? View.VISIBLE : View.GONE);
        removedApps.bindLink(R.drawable.ic_apps, v -> showRemovedApps(config));
        LauncherSettingRow updatePrompts = row(R.id.updatePromptsChoice, R.string.settings_auto_update_prompts);
        updatePrompts.bindToggle(v -> {
            boolean enabled = !Config.autoUpdatePrompts(choices);
            choices.edit().putBoolean(Config.AUTO_UPDATE_PROMPTS_KEY, enabled).apply();
            updatePrompts.showChecked(enabled);
        });
        updatePrompts.showChecked(Config.autoUpdatePrompts(choices));
        if (!config.appLibrary) {
            systemFolderChoice.setNextFocusDownId(R.id.updatePromptsChoice);
            updatePrompts.setNextFocusUpId(R.id.systemFolderChoice);
        }

        LauncherSettingRow reorder = row(R.id.reorderChoice, R.string.reorder);
        reorder.bindLink(v -> finishForReorder());
        reorder.setVisibility(config.launcherSettingsButton ? View.VISIBLE : View.GONE);
        if (config.launcherSettingsButton) {
            // Keep the theme's shortcut outside the ten setting rows.
            LauncherSettingRow destination = config.appLibrary ? removedApps : updatePrompts;
            if (rtlMenu) reorder.setNextFocusLeftId(destination.getId());
            else reorder.setNextFocusRightId(destination.getId());
            for (LauncherSettingRow link : new LauncherSettingRow[]{removedApps, updatePrompts}) {
                if (rtlMenu) link.setNextFocusRightId(reorder.getId());
                else link.setNextFocusLeftId(reorder.getId());
            }
        }
        refresh();
        (config.launcherSettingsButton ? reorder : shape).requestFocus();
    }

    private static int[] ints(int min, int max) {
        int[] values = new int[max - min + 1];
        for (int i = 0; i < values.length; i++) values[i] = min + i;
        return values;
    }

    private LauncherSettingRow row(int id, int title) {
        LauncherSettingRow row = findViewById(id);
        row.setLabel(title);
        row.setAnimateFocus(Motion.animateHome(animations, reducedMotion));
        return row;
    }

    private LauncherSettingRow stepper(int id, int title, int current, int[] options,
                                       IntFunction<String> formatter, String preference, String event) {
        LauncherSettingRow row = row(id, title);
        row.bindStepper(current, options, rtlSteps, formatter, value -> {
            choices.edit().putInt(preference, value).apply();
            changed(event, value);
        });
        return row;
    }

    private String columnText(int count) {
        return getString(R.string.settings_count, numbers.format(count));
    }

    private String spacingText(int level) {
        return getString(R.string.settings_spacing_level, numbers.format(level));
    }

    private String dockText(int opacity) { return percent.format(opacity / 100.0); }

    private void toggleAnimations() {
        animations = !animations;
        if (!animations) advancedEffects = false;
        choices.edit().putBoolean("animations", animations)
                .putBoolean("advanced_effects", advancedEffects).apply();
        changed("animations", animations ? 1 : 0);
    }

    private void toggleAdvanced() {
        if (!animations) return;
        if (advancedEffects) {
            setAdvanced(false);
        } else {
            DialogSlot.show(this, advancedPrompt, GlassInfoDialog.create(this, R.string.advanced_effects,
                    getText(R.string.advanced_effects_warning), R.string.enable, () -> setAdvanced(true),
                    android.R.string.cancel, null));
        }
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply();
        changed("advanced_effects", enabled ? 1 : 0);
    }

    private void toggleSystemFolder() {
        boolean next = !systemFolderCollects;
        if (!DesktopStore.systemFolder(this, false, (folder, desktop) -> folder.off = !next)) {
            Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
            return;
        }
        systemFolderCollects = next;
        changed("system_folder", next ? 1 : 0);
    }

    private void showRemovedApps(Config config) {
        if (removedAppsLibrary != null || isFinishing() || isDestroyed()) return;
        removedAppsLibrary = AppLibraryDialog.fromSettings(this, config, animations, reducedMotion, () -> {
            removedAppsLibrary = null;
            restoreRemovedAppsFocus = true;
            refocusRemovedApps();
        });
        removedAppsLibrary.show();
    }

    private void refocusRemovedApps() {
        if (!restoreRemovedAppsFocus || removedAppsLibrary != null || !hasWindowFocus() || isFinishing()) return;
        restoreRemovedAppsFocus = false;
        findViewById(R.id.moreAppsChoice).requestFocus();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refocusRemovedApps();
    }

    @Override public void onBackPressed() {
        // The Activity still owns Back while the library's async catalogue has no window yet.
        if (removedAppsLibrary != null) removedAppsLibrary.close();
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        if (removedAppsLibrary != null) removedAppsLibrary.close();
        super.onPause();
    }

    private void finishForReorder() {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_REORDER, true));
        finish();
    }

    private void changed(String key, int value) {
        ProductEvents.send(this, "setting_change", "key", key, "value", value);
        // Home checks this even when the remote's Home button cancels the activity result.
        setResult(RESULT_OK);
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY,
                choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
        refresh();
    }

    private void refresh() {
        int tileShape = shape.chosenValue();
        int cornerDp = corner.chosenValue();
        int count = columns.chosenValue();
        int gap = spacing.chosenValue();
        int opacity = dock.chosenValue();
        preview.update(count, rowsBelowDock, opacity, tileShape, cornerDp, gap);

        boolean hasCorners = tileShape != TileStyle.CIRCLE;
        corner.setLabel(hasCorners ? R.string.corner_radius_label : R.string.corner_radius_label_circle);
        corner.setEnabled(hasCorners);
        corner.setFocusable(hasCorners);
        animationsChoice.showChecked(animations);
        advancedChoice.showChecked(advancedEffects);
        advancedChoice.setEnabled(animations);
        systemFolderChoice.showChecked(systemFolderCollects);

        boolean animateFocus = Motion.animateHome(animations, reducedMotion);
        for (int i = 0; i < rows.getChildCount(); i++) {
            View child = rows.getChildAt(i);
            if (child instanceof LauncherSettingRow) ((LauncherSettingRow) child).setAnimateFocus(animateFocus);
        }
        ((LauncherSettingRow) findViewById(R.id.reorderChoice)).setAnimateFocus(animateFocus);
        String shapeText = getString(SHAPE_LABELS[tileShape]);
        String corners = hasCorners ? getString(R.string.settings_summary_corners, numbers.format(cornerDp)) : "";
        summary.setText(getString(R.string.settings_summary, shapeText, corners,
                columnText(count), spacingText(gap), dockText(opacity)));
    }

    @Override protected void onDestroy() {
        if (removedAppsLibrary != null) removedAppsLibrary.close();
        advancedPrompt.close();
        super.onDestroy();
    }
}
