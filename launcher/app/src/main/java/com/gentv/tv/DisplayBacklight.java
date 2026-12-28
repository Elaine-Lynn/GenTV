package com.gentv.tv;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

/** The display shortcut uses a verified native backlight or opens the existing system page. */
final class DisplayBacklight {
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final QuickSettingsActivity activity;
    private final Runnable openSystemPage;
    private Future<?> probe;
    private Dialog dialog;
    private int request;

    DisplayBacklight(QuickSettingsActivity activity, Runnable openSystemPage) {
        this.activity = activity;
        this.openSystemPage = openSystemPage;
    }

    void open() {
        if (probe != null || dialog != null) return;
        Context app = activity.getApplicationContext();
        if (InputSources.isOppoM632(android.os.Build.MODEL)) {
            openSystemPage.run();
            return;
        }
        boolean hisense = HisenseFirmware.hasBacklight(app);
        boolean projector = JmgoLightEngine.present();
        boolean xiaomi = MitvBacklight.candidate(app);
        boolean tianci = TianciBacklight.present(app);
        VendorBacklight.Kind vendor = VendorBacklight.forFirmware(Build.MODEL, Build.DEVICE, Build.VERSION.SDK_INT);
        if (!hisense && !projector && !xiaomi && !tianci && vendor == null) {
            openSystemPage.run();
            return;
        }
        int opening = ++request;
        try {
            probe = WORKER.submit(() -> {
                Panel panel = null;
                try { panel = findPanel(app, hisense, projector, xiaomi, tianci, vendor); }
                catch (RuntimeException | LinkageError unavailable) { /* Open the existing display page. */ }
                Panel result = panel;
                main.post(() -> finishOpening(opening, result));
            });
            main.postDelayed(() -> {
                if (opening == request && probe != null) {
                    cancelProbe();
                    openSystemPage.run();
                }
            }, 4000);
        } catch (RejectedExecutionException busy) {
            openSystemPage.run();
        }
    }

    private static Panel findPanel(Context app, boolean hisense, boolean projector, boolean xiaomi, boolean tianci,
            VendorBacklight.Kind vendor) {
        if (hisense) {
            Integer level = HisenseFirmware.backlight(app);
            if (level != null) return new Panel(0, 30, level, value -> HisenseFirmware.setBacklight(app, value));
        }
        if (projector) {
            JmgoLightEngine engine = JmgoLightEngine.open(app);
            Integer level = engine == null ? null : engine.level();
            if (level != null) return new Panel(0, 9, level, engine::set);
        }
        if (xiaomi) {
            Integer level = MitvBacklight.level();
            if (level != null) return new Panel(1, 100, level, MitvBacklight::set);
        }
        return preferTianci(() -> {
            Integer level = tianci ? TianciBacklight.level(app) : null;
            return level == null ? null : new Panel(1, 100, level, value -> TianciBacklight.set(app, value));
        }, () -> {
            VendorBacklight backlight = VendorBacklight.open(vendor);
            return backlight == null ? null : new Panel(1, 100, backlight.initialLevel, backlight::write);
        });
    }

    static Panel preferTianci(Supplier<Panel> tianci, Supplier<Panel> vendor) {
        Panel panel = tianci.get();
        return panel != null ? panel : vendor.get();
    }

    void pause() {
        cancelProbe();
        if (dialog != null) dialog.dismiss();
    }

    private void cancelProbe() {
        request++;
        if (probe != null) {
            probe.cancel(true);
            probe = null;
            WORKER.purge();
        }
    }

    private void finishOpening(int opening, Panel panel) {
        if (opening != request) return;
        probe = null;
        if (activity.isFinishing()) return;
        if (panel == null) {
            openSystemPage.run();
            return;
        }
        show(panel);
    }

    private void show(Panel panel) {
        LinearLayout contents = new LinearLayout(activity);
        contents.setOrientation(LinearLayout.VERTICAL);
        contents.setClipChildren(false);
        contents.setClipToPadding(false);
        TextView value = new TextView(activity);
        value.setText(panel.level + " / " + panel.max);
        value.setGravity(Gravity.END);
        value.setTextColor(QuickSettingsGlass.LIGHT);
        value.setTextSize(18f);
        value.setTypeface(UiFont.get(activity, R.string.font_medium));
        contents.addView(value, new LinearLayout.LayoutParams(-1, -2));
        SeekBar slider = new SeekBar(activity);
        slider.setMax(panel.sliderMax());
        slider.setProgress(panel.sliderProgress());
        slider.setProgressDrawable(activity.getResources().getDrawable(R.drawable.share_code_download_track).mutate());
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(QuickSettingsGlass.WHITE);
        int thumbSize = QuickSettingsGlass.dp(activity, 18);
        thumb.setSize(thumbSize, thumbSize);
        slider.setThumb(thumb);
        slider.setThumbOffset(thumbSize / 2);
        slider.setMinimumHeight(QuickSettingsGlass.size(activity, R.dimen.glass_button_height));
        QuickSettingsGlass.input(slider);
        slider.setKeyProgressIncrement(1);
        slider.setContentDescription(activity.getString(R.string.quick_display));
        slider.setFocusableInTouchMode(true);
        contents.addView(slider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        Adjustment adjustment = new Adjustment(panel);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int level = panel.levelAt(progress);
                value.setText(level + " / " + panel.max);
                adjustment.pending = level;
                main.removeCallbacks(adjustment.apply);
                main.postDelayed(adjustment.apply, 140);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) { adjustment.apply.run(); }
        });
        dialog = GlassInfoDialog.createWithControl(activity, R.string.quick_display, contents, slider,
                android.R.string.ok, R.string.tv_settings, openSystemPage);
        Dialog current = dialog;
        adjustment.owner = current;
        current.setOnDismissListener(ignored -> {
            dialog = null;
            adjustment.apply.run();
        });
        current.show();
    }

    private final class Adjustment {
        final Panel panel;
        Dialog owner;
        Integer pending;
        boolean applying;
        final Runnable apply = this::write;

        Adjustment(Panel panel) { this.panel = panel; }

        private void write() {
            main.removeCallbacks(apply);
            if (applying || pending == null) return;
            int level = pending;
            pending = null;
            applying = true;
            try {
                WORKER.execute(() -> {
                    boolean applied;
                    try { applied = panel.set.test(level); }
                    catch (RuntimeException | LinkageError unavailable) { applied = false; }
                    boolean result = applied;
                    main.post(() -> written(result));
                });
            } catch (RejectedExecutionException busy) {
                written(false);
            }
        }

        private void written(boolean success) {
            applying = false;
            if (success) {
                write();
            } else {
                pending = null;
                if (dialog == owner && owner.isShowing() && !activity.isFinishing()) {
                    owner.dismiss();
                    openSystemPage.run();
                }
            }
        }
    }

    static final class Panel {
        final int min, max, level;
        final IntPredicate set;

        Panel(int min, int max, int level, IntPredicate set) {
            this.min = min;
            this.max = max;
            this.level = Math.max(min, Math.min(max, level));
            this.set = set;
        }

        int sliderMax() { return max - min; }

        int sliderProgress() { return level - min; }

        int levelAt(int progress) { return min + Math.max(0, Math.min(sliderMax(), progress)); }
    }
}
