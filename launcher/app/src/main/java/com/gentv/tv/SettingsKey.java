package com.gentv.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** The Activity and the key services receive callbacks on the same main thread. */
final class SettingsKey {
    private static final String INTERCEPT_IN_OTHER_APPS = "settings_key_intercept_in_other_apps";
    private static final Presses PRESSES = new Presses();

    enum Action { SYSTEM_SETTINGS, QUICK_PANEL }

    private final int[] scanCodes;
    private final int[] keyCodes;
    private final Action action;

    SettingsKey(Context context, Config config) {
        this(context.getResources().getIntArray(R.array.settings_key_scancodes),
                config.settingsKeycodes, config.settingsKeyPanel);
    }

    SettingsKey(int[] scanCodes, int[] keyCodes, boolean panel) {
        this.scanCodes = scanCodes;
        this.keyCodes = keyCodes;
        action = panel ? Action.QUICK_PANEL : Action.SYSTEM_SETTINGS;
    }

    boolean matches(KeyEvent event) { return matches(event.getKeyCode(), event.getScanCode()); }

    boolean matches(int keyCode, int scanCode) {
        if (keyCode == KeyEvent.KEYCODE_SETTINGS) return true;
        for (int code : scanCodes) if (scanCode == code) return true;
        for (int code : keyCodes) if (keyCode == code) return true;
        return false;
    }

    static void desktopFocused(Object desktop, boolean focused) { PRESSES.desktopFocused(desktop, focused); }

    static MainActivity focusedDesktop() { return (MainActivity) PRESSES.focusedDesktop; }

    static long focusGeneration() { return PRESSES.focusGeneration; }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    static boolean interceptInOtherApps(Context context) {
        return preferences(context).getBoolean(INTERCEPT_IN_OTHER_APPS, false);
    }

    static void setInterceptInOtherApps(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(INTERCEPT_IN_OTHER_APPS, enabled).apply();
    }

    boolean handle(Context context, KeyEvent event, Mapping mapping, boolean builtIn) {
        boolean global = builtIn && context instanceof AccessibilityService && interceptInOtherApps(context);
        return PRESSES.handle(event.getDeviceId(), event.getKeyCode(), event.getScanCode(),
                event.getAction(), event.getEventTime(), event.getRepeatCount(), event.isCanceled(),
                mapping, builtIn ? action : null, global,
                target -> RemoteKeys.handle(context, event, target.tap, target.hold),
                target -> open(context, target));
    }

    private static void open(Context context, Action target) {
        if (context instanceof MainActivity) {
            ((MainActivity) context).openRemoteSettings(target == Action.QUICK_PANEL);
        } else if (target == Action.SYSTEM_SETTINGS) {
            SystemSettings.open(context, Settings.ACTION_SETTINGS);
        } else {
            Intent panel = new Intent(context, QuickSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (!SystemSettings.tryLaunch(context, panel, context::startActivity)) {
                Toast.makeText(context, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        }
    }

    static final class Mapping {
        final String tap, hold;

        private Mapping(String tap, String hold) {
            this.tap = tap;
            this.hold = hold;
        }

        static Mapping choose(String scanTap, String scanHold, String keyTap, String keyHold) {
            if (scanTap != null || scanHold != null) return new Mapping(scanTap, scanHold);
            return keyTap != null || keyHold != null ? new Mapping(keyTap, keyHold) : null;
        }
    }

    static final class Presses {
        private static final long NO_EVENT = -1;
        private static final long OUTSIDE_DESKTOP = -1;
        private final Map<String, Press> buttons = new HashMap<>();
        private Object focusedDesktop;
        private long focusGeneration;

        void desktopFocused(Object desktop, boolean focused) {
            if (!focused && focusedDesktop != desktop) return;
            Object next = focused ? desktop : null;
            if (next == focusedDesktop) return;
            focusedDesktop = next;
            focusGeneration++;
        }

        boolean handle(int deviceId, int keyCode, int scanCode, int action, long time, int repeats,
                boolean canceled, Mapping mapping, Action builtIn, boolean global,
                Consumer<Mapping> mapped, Consumer<Action> open) {
            String button = deviceId + ":" + keyCode + ":" + scanCode;
            Press press = buttons.get(button);
            if (action == KeyEvent.ACTION_DOWN && repeats == 0) {
                if (press != null && press.downAt == time) return press.consumed();
                // InputKeyService handles explicit mappings. With none, leave the initial decision to Home.
                if (mapping == null && builtIn == null) return false;
                long desktopGeneration = focusedDesktop == null ? OUTSIDE_DESKTOP : focusGeneration;
                Action target = mapping == null && (global || desktopGeneration != OUTSIDE_DESKTOP) ? builtIn : null;
                press = new Press(time, mapping, target, desktopGeneration);
                buttons.put(button, press);
                if (mapping != null) mapped.accept(mapping);
                return press.consumed();
            }
            if (press == null || time < press.downAt) return false;
            if (action == KeyEvent.ACTION_DOWN) return press.upAt == NO_EVENT && press.consumed();
            if (action != KeyEvent.ACTION_UP) return false;
            if (press.upAt != NO_EVENT) return press.upAt == time && press.consumed();
            press.upAt = time;
            if (press.mapping != null) {
                mapped.accept(press.mapping); // RemoteKeys also needs canceled UP to clear its hold timer.
            } else if (press.target != null && !canceled
                    && (press.desktopGeneration == OUTSIDE_DESKTOP || press.desktopGeneration == focusGeneration)) {
                open.accept(press.target);
            }
            return press.consumed();
        }

        private static final class Press {
            final long downAt, desktopGeneration;
            final Mapping mapping;
            final Action target;
            long upAt = NO_EVENT;

            Press(long downAt, Mapping mapping, Action target, long desktopGeneration) {
                this.downAt = downAt;
                this.mapping = mapping;
                this.target = target;
                this.desktopGeneration = desktopGeneration;
            }

            boolean consumed() { return mapping != null || target != null; }
        }
    }
}
