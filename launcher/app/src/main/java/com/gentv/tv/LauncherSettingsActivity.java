package com.gentv.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;
import java.util.List;

/** Remote-friendly settings owned by the launcher; system settings stay one row away. */
public final class LauncherSettingsActivity extends Activity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    static final String EXTRA_REORDER = "com.gentv.tv.extra.REORDER_FROM_SETTINGS";
    private SharedPreferences choices;
    private static final int[] SHAPES = {TileStyle.BANNER, TileStyle.SQUARE, TileStyle.CIRCLE};
    private final TextView[] shapeChoices = new TextView[SHAPES.length];
    private final ShapeGlyph[] shapeGlyphs = new ShapeGlyph[SHAPES.length];
    private final TextView[] cornerChoices = new TextView[TileStyle.CORNERS_DP.length];
    private TextView cornerLabel;
    private final TextView[] spacingChoices = new TextView[TileStyle.MAX_SPACING];
    private int spacing;
    private int tileShape;
    private int cornerDp;
    private final TextView[] columnChoices = new TextView[5];
    private static final int[] DOCK_OPACITIES = {100, 70, 50, 30};
    private final TextView[] dockChoices = new TextView[DOCK_OPACITIES.length];
    private TextView animationsChoice;
    private TextView advancedChoice;
    private TextView systemFolderChoice;
    /** The system apps folder collects the TV's own apps (SystemFolder.Choices.off is the opposite). */
    private boolean systemFolderCollects;
    private int columns;
    private int rowsBelowDock;
    private int dockOpacity;
    private boolean animations;
    private boolean advancedEffects;
    private LinearLayout settingsRows;
    private KeyMappingDialog keyMappingDialog;

    private <T extends View> T settingView(int id) {
        return settingsRows.findViewById(id);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_launcher_settings);
        settingsRows = (LinearLayout) LayoutInflater.from(this)
                .inflate(R.layout.launcher_settings_rows, null, false);
        WallpaperBackdrop.apply(this,
                ((android.view.ViewGroup) findViewById(android.R.id.content)).getChildAt(0));
        choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        Config config = Config.load(this);
        View reorderChoice = settingView(R.id.reorderChoice);
        reorderChoice.setVisibility(config.launcherSettingsButton ? View.VISIBLE : View.GONE);
        reorderChoice.setOnClickListener(v -> {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_REORDER, true));
            finish();
        });
        columns = config.columns;
        rowsBelowDock = config.rowsBelowDock;
        dockOpacity = config.dockOpacity;
        animations = config.animations;
        advancedEffects = config.animations && config.advancedEffects;
        // Read the saved choices, not TileStyle's: Home keeps drawing with its own until it rebuilds on the way back.
        int savedShape = choices.getInt(TileStyle.SHAPE_KEY, TileStyle.BANNER);
        tileShape = TileStyle.validShape(savedShape) ? savedShape : TileStyle.BANNER;
        int savedCorner = choices.getInt(TileStyle.CORNER_KEY, TileStyle.DEFAULT_CORNER_DP);
        cornerDp = TileStyle.validCorner(savedCorner) ? savedCorner : TileStyle.DEFAULT_CORNER_DP;
        int savedSpacing = choices.getInt(TileStyle.SPACING_KEY, TileStyle.MAX_SPACING);
        spacing = TileStyle.validSpacing(savedSpacing) ? savedSpacing : TileStyle.MAX_SPACING;

        float density = getResources().getDisplayMetrics().density;
        int[] shapeIds = {R.id.shapeBanner, R.id.shapeSquare, R.id.shapeCircle};
        for (int i = 0; i < shapeIds.length; i++) {
            final int value = SHAPES[i];
            shapeChoices[i] = settingView(shapeIds[i]);
            shapeGlyphs[i] = new ShapeGlyph(value, density);
            // The shape is drawn over the choice's own background, which keeps its focused and selected looks.
            shapeChoices[i].setBackground(new LayerDrawable(new Drawable[]{shapeChoices[i].getBackground(), shapeGlyphs[i]}));
            shapeChoices[i].setOnClickListener(v -> {
                if (tileShape == value) return;
                tileShape = value;
                choices.edit().putInt(TileStyle.SHAPE_KEY, value).apply(); setting("shape", value);
                changed();
                refresh();
            });
        }
        cornerLabel = settingView(R.id.cornerLabel);
        int[] cornerIds = {R.id.corner0, R.id.corner16, R.id.corner22, R.id.corner30, R.id.corner40};
        for (int i = 0; i < cornerIds.length; i++) {
            final int value = TileStyle.CORNERS_DP[i];
            cornerChoices[i] = settingView(cornerIds[i]);
            cornerChoices[i].setOnClickListener(v -> {
                if (cornerDp == value) return;
                cornerDp = value;
                choices.edit().putInt(TileStyle.CORNER_KEY, value).apply(); setting("corner", value);
                changed();
                refresh();
            });
        }

        int[] ids = {R.id.columns4, R.id.columns5, R.id.columns6, R.id.columns7, R.id.columns8};
        for (int i = 0; i < ids.length; i++) {
            final int value = i + 4;
            columnChoices[i] = settingView(ids[i]);
            columnChoices[i].setOnClickListener(v -> {
                if (columns == value) return;
                columns = value;
                choices.edit().putInt("columns", value).apply(); setting("columns", value);
                changed();
                refresh();
            });
        }
        int[] spacingIds = {R.id.spacing1, R.id.spacing2, R.id.spacing3, R.id.spacing4};
        for (int i = 0; i < spacingIds.length; i++) {
            final int value = i + TileStyle.MIN_SPACING;
            spacingChoices[i] = settingView(spacingIds[i]);
            spacingChoices[i].setOnClickListener(v -> {
                if (spacing == value) return;
                spacing = value;
                choices.edit().putInt(TileStyle.SPACING_KEY, value).apply(); setting("spacing", value);
                changed();
                refresh();
            });
        }
        int[] dockIds = {R.id.dock100, R.id.dock70, R.id.dock50, R.id.dock30};
        for (int i = 0; i < dockIds.length; i++) {
            final int value = DOCK_OPACITIES[i];
            dockChoices[i] = settingView(dockIds[i]);
            dockChoices[i].setOnClickListener(v -> {
                if (dockOpacity == value) return;
                dockOpacity = value;
                choices.edit().putInt(Config.DOCK_OPACITY_KEY, value).apply(); setting("dock_opacity", value);
                changed();
                refresh();
            });
        }
        // Mirror text alignment without globally opting the launcher into RTL. Numeric rows
        // still need explicit ordering in Android's no-supportsRtl compatibility mode.
        if (getResources().getBoolean(R.bool.rtl_menu_bar))
            findViewById(android.R.id.content).setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if (getResources().getBoolean(R.bool.rtl_app_grid)) {
            reverseRow(shapeChoices);
            reverseRow(cornerChoices);
            reverseRow(columnChoices);
            reverseRow(spacingChoices);
            reverseRow(dockChoices);
        }
        animationsChoice = settingView(R.id.animationsChoice);
        animationsChoice.setOnClickListener(v -> {
            animations = !animations;
            if (!animations) advancedEffects = false;
            choices.edit().putBoolean("animations", animations)
                    .putBoolean("advanced_effects", advancedEffects).apply();
            setting("animations", animations ? 1 : 0);
            changed();
            refresh();
        });
        advancedChoice = settingView(R.id.advancedChoice);
        advancedChoice.setOnClickListener(v -> {
            if (advancedEffects) {
                setAdvanced(false);
            } else {
                new AlertDialog.Builder(this)
                        .setTitle(R.string.advanced_effects)
                        .setMessage(R.string.advanced_effects_warning)
                        .setPositiveButton(R.string.enable, (dialog, which) -> setAdvanced(true))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });
        // The system apps folder's own sheet can stop it collecting; this is where it comes back.
        systemFolderChoice = settingView(R.id.systemFolderChoice);
        systemFolderCollects = !SystemFolder.choices(this).off;
        systemFolderChoice.setOnClickListener(v -> {
            boolean next = !systemFolderCollects;
            if (!DesktopStore.systemFolder(this, false, (choices, desktop) -> choices.off = !next)) {
                Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
                return;
            }
            systemFolderCollects = next;
            setting("system_folder", next ? 1 : 0);
            changed();
            refresh();
        });
        settingView(R.id.tvSettingsChoice).setOnClickListener(v ->
                open(SystemSettings.intent(this, Settings.ACTION_SETTINGS)));
        settingView(R.id.keyMappingChoice).setOnClickListener(v ->
                showKeyMapping());
        refresh();
        VerticalGridView list = findViewById(R.id.settingsList);
        list.setNumColumns(1);
        list.setClipChildren(false);
        list.setPreserveFocusAfterLayout(true);
        list.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        keepFocusedRowVisible(list);
        list.setVerticalSpacing(Math.round(8 * density));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setItemAnimator(null);
        List<View> rows = buildRows(config.launcherSettingsButton);
        list.setItemViewCacheSize(rows.size());
        list.setAdapter(new SettingsRowsAdapter(rows));
        list.setSelectedPosition(0);
        list.post(() -> {
            if (config.launcherSettingsButton) reorderChoice.requestFocus();
            else shapeChoices[Math.max(0, java.util.Arrays.binarySearch(SHAPES, tileShape))].requestFocus();
            if (state != null && state.getBoolean("keyMappingOpen")) showKeyMapping();
        });
    }

    private void showKeyMapping() {
        if (keyMappingDialog != null && keyMappingDialog.isShowing()) return;
        View previous = getCurrentFocus();
        keyMappingDialog = new KeyMappingDialog(this);
        keyMappingDialog.setOnDismissListener(ignored -> {
            keyMappingDialog = null;
            if (!isFinishing() && previous != null) previous.requestFocus();
        });
        keyMappingDialog.show();
    }

    @Override protected void onResume() {
        super.onResume();
        if (keyMappingDialog != null) keyMappingDialog.refreshStatus();
    }

    @Override protected void onPause() {
        if (keyMappingDialog != null) keyMappingDialog.pauseCapture();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("keyMappingOpen", keyMappingDialog != null && keyMappingDialog.isShowing());
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (keyMappingDialog != null) keyMappingDialog.dismiss();
        super.onDestroy();
    }

    // Reveal-only scrolling has no public equivalent in the pinned Leanback dependency.
    @android.annotation.SuppressLint("RestrictedApi")
    private static void keepFocusedRowVisible(VerticalGridView list) {
        list.setFocusScrollStrategy(BaseGridView.FOCUS_SCROLL_ITEM);
    }

    private List<View> buildRows(boolean showReorder) {
        // Keep each label with its choices, so Leanback scrolls a complete setting into view.
        List<View> rows = new ArrayList<>();
        if (showReorder) rows.add(takeRow());
        else settingsRows.removeViewAt(0);
        for (int i = 0; i < 5; i++) {
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setClipChildren(false);
            group.setClipToPadding(false);
            group.addView(takeRow());
            group.addView(takeRow());
            rows.add(group);
        }
        rows.add(takeRow()); // animations
        LinearLayout advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setClipChildren(false);
        advanced.setClipToPadding(false);
        advanced.addView(takeRow());
        advanced.addView(takeRow());
        rows.add(advanced);
        rows.add(takeRow()); // system apps folder
        rows.add(takeRow()); // key mapping
        rows.add(takeRow()); // TV settings
        return rows;
    }

    private View takeRow() {
        View row = settingsRows.getChildAt(0);
        settingsRows.removeViewAt(0);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private static final class SettingsRowsAdapter extends RecyclerView.Adapter<SettingsRowsAdapter.Holder> {
        private final List<View> rows;

        SettingsRowsAdapter(List<View> rows) { this.rows = rows; }

        @Override public int getItemViewType(int position) { return position; }

        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View row = rows.get(viewType);
            RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
            params.width = -1;
            params.height = -2;
            row.setLayoutParams(params);
            return new Holder(row);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) { }

        @Override public int getItemCount() { return rows.size(); }

        static final class Holder extends RecyclerView.ViewHolder {
            Holder(View view) { super(view); }
        }
    }

    private void reverseRow(TextView[] views) {
        LinearLayout row = (LinearLayout) views[0].getParent();
        row.removeAllViews();
        for (int i = views.length - 1; i >= 0; i--) row.addView(views[i]);
    }

    /**
     * A choice was saved. Home rebuilds when it next resumes because the change count moved, whether these
     * settings are left with Back or with the remote's Home button (which cancels the activity result).
     */
    /** {@code setting_change}: which option and its new numeric value (choice index, size or 0/1). */
    private void setting(String key, int value) {
        ProductEvents.send(this, "setting_change", "key", key, "value", Math.max(0, value));
    }

    private void changed() {
        setResult(RESULT_OK);
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY,
                choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply(); setting("advanced_effects", enabled ? 1 : 0);
        changed();
        refresh();
    }

    private void refresh() {
        ((SettingsPreview) findViewById(R.id.settingsPreview)).update(columns, rowsBelowDock, dockOpacity, tileShape, cornerDp, spacing);
        for (int i = 0; i < shapeChoices.length; i++) {
            shapeChoices[i].setSelected(tileShape == SHAPES[i]);
            shapeGlyphs[i].setCornerDp(cornerDp);
        }
        // A circle has no corners: the radius row stays visible with the saved choice, but rests until another shape.
        boolean corners = tileShape != TileStyle.CIRCLE;
        cornerLabel.setText(corners ? R.string.corner_radius_label : R.string.corner_radius_label_circle);
        for (int i = 0; i < cornerChoices.length; i++) {
            cornerChoices[i].setSelected(cornerDp == TileStyle.CORNERS_DP[i]);
            cornerChoices[i].setEnabled(corners);
            cornerChoices[i].setFocusable(corners);
            cornerChoices[i].setAlpha(corners ? 1f : 0.4f);
        }
        for (int i = 0; i < columnChoices.length; i++) {
            columnChoices[i].setSelected(columns == i + 4);
        }
        for (int i = 0; i < spacingChoices.length; i++) {
            spacingChoices[i].setSelected(spacing == i + TileStyle.MIN_SPACING);
        }
        for (int i = 0; i < dockChoices.length; i++) {
            dockChoices[i].setSelected(dockOpacity == DOCK_OPACITIES[i]);
        }
        animationsChoice.setText(getString(R.string.animations_state,
                getString(animations ? R.string.on : R.string.off)));
        advancedChoice.setText(getString(R.string.advanced_effects_state,
                getString(advancedEffects ? R.string.on : R.string.off)));
        systemFolderChoice.setText(getString(R.string.system_folder_state,
                getString(systemFolderCollects ? R.string.on : R.string.off)));
        advancedChoice.setEnabled(animations);
        advancedChoice.setAlpha(animations ? 1f : 0.5f);
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
