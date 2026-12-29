package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;

/** Process-wide motion inputs. Key dispatch reads fields without loading Config or calling system services. */
final class MotionPreferences {
    private static MotionPreferences instance;
    private final SharedPreferences choices;
    private final SharedPreferences.OnSharedPreferenceChangeListener changeListener;
    private final File desktopDir;
    private final boolean limitedDevice, defaultAnimations, defaultReducedMotion;
    private ThemeSnapshot seenTheme;
    private boolean themeAnimations, themeReducedMotion;
    private boolean animations;
    private boolean systemAnimations = true;
    private DesktopStore.Effects effects;

    static MotionPreferences get(Context context) {
        // Callers construct and use their views and observers on the UI thread.
        if (instance == null) instance = new MotionPreferences(context.getApplicationContext());
        return instance;
    }

    private MotionPreferences(Context app) {
        desktopDir = app.getFilesDir();
        defaultAnimations = app.getResources().getBoolean(R.bool.animations);
        defaultReducedMotion = app.getResources().getBoolean(R.bool.reduced_motion);
        limitedDevice = DesktopStore.limitedDevice(app);
        effects = DesktopStore.effects(desktopDir);
        choices = app.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        updateTheme(Config.theme(app));
        changeListener = (preferences, key) -> {
            if (key == null || "animations".equals(key)) readAnimationChoice();
        };
        choices.registerOnSharedPreferenceChangeListener(changeListener);
        if (Build.VERSION.SDK_INT < 26) {
            systemAnimations = CompatApi.animatorsEnabled(app);
            app.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false,
                    new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override public void onChange(boolean selfChange) {
                            systemAnimations = CompatApi.animatorsEnabled(app);
                        }
                    });
        }
    }

    private void updateTheme(ThemeSnapshot theme) {
        seenTheme = theme;
        themeAnimations = Config.bool(theme.overlay, "animations", defaultAnimations);
        themeReducedMotion = Config.bool(theme.overlay, "reduced_motion", defaultReducedMotion);
        if (theme.signature != null) Config.syncThemeChoices(choices, theme);
        readAnimationChoice();
    }

    private void readAnimationChoice() { animations = choices.getBoolean("animations", themeAnimations); }

    boolean animations() {
        ThemeSnapshot theme = Config.currentTheme();
        if (theme != seenTheme) updateTheme(theme);
        return animations;
    }

    boolean reducedMotion() {
        ThemeSnapshot theme = Config.currentTheme();
        if (theme != seenTheme) updateTheme(theme);
        DesktopStore.Effects current = DesktopStore.currentEffects();
        if (current != null && current != effects && desktopDir.equals(current.directory)) effects = current;
        return effects.reduced(themeReducedMotion, effects.revision >= 0 && limitedDevice);
    }

    boolean animateHome() { return Motion.animateHome(animations(), reducedMotion()); }

    boolean systemAnimations() {
        return Build.VERSION.SDK_INT >= 26 ? CompatApi.animatorsEnabled() : systemAnimations;
    }

    static boolean systemAnimations(Context context) { return get(context).systemAnimations(); }
}
