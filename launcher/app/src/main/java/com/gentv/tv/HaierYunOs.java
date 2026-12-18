package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.KeyEvent;
import java.util.function.BooleanSupplier;

/** HRA982_ALI7G_A routes from Aerial TV (MIT, copyright 2026 pengchujin), issue #2041. */
final class HaierYunOs {
    private static final String MENU_PACKAGE = "com.haier.tv.menusetting";
    private static final String PANEL_PACKAGE = MENU_PACKAGE + ".ui";
    private static final String YUNOS_HOME = "com.yunos.tv.homeshell";
    private static final ComponentName SOURCE = new ComponentName(MENU_PACKAGE, MENU_PACKAGE + ".RootActivity");

    private HaierYunOs() {}

    static boolean matches(Context context) {
        return matchesFirmware(Build.MODEL, Build.VERSION.SDK_INT, () -> hasSystemYunOsHome(context));
    }

    private static boolean hasSystemYunOsHome(Context context) {
        try {
            return !SystemSettings.userInstalled(context.getPackageManager().getApplicationInfo(YUNOS_HOME, 0).flags);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean matchesFirmware(String model, int sdk, BooleanSupplier systemYunOsHome) {
        return sdk == 28 && "HRA982_ALI7G_A".equalsIgnoreCase(model) && systemYunOsHome.getAsBoolean();
    }

    static Intent settingsPanel() {
        return new Intent("com.haier.settings.intent.action.SettingsService")
                .setClassName(PANEL_PACKAGE, PANEL_PACKAGE + ".SettingsService").putExtra("command", 0);
    }

    static boolean isSourcePage(ComponentName component) { return SOURCE.equals(component); }

    static Intent legacySettings() { return new Intent(Intent.ACTION_MAIN).setComponent(SOURCE); }

    static Intent sourcePage() {
        return new Intent().setComponent(SOURCE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static Intent hdmi(String inputId) {
        Integer port = InputSources.droidLogicPort(inputId);
        return port == null ? null : sourcePage().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("isNewSource", 1).putExtra("sourceid", port.intValue());
    }

    static boolean sourceButton(int keyCode, int scanCode) {
        return keyCode == KeyEvent.KEYCODE_TV_INPUT || scanCode == 186;
    }

    /** Own both edges of a press, while letting the firmware take a new press off the desktop. */
    static final class SourcePress {
        enum Result { PASS, CONSUME, OPEN }

        private boolean held;
        private int device, key, scan;
        private long downAt, focus;

        Result handle(int deviceId, int keyCode, int scanCode, int action, int repeats,
                long downTime, long focusGeneration, boolean canOpen, boolean canceled) {
            if (action == KeyEvent.ACTION_DOWN && repeats == 0) {
                held = canOpen;
                device = deviceId;
                key = keyCode;
                scan = scanCode;
                downAt = downTime;
                focus = focusGeneration;
            }
            if (!held || deviceId != device || keyCode != key || scanCode != scan || downTime != downAt) {
                return Result.PASS;
            }
            if (action == KeyEvent.ACTION_DOWN) return Result.CONSUME;
            if (action != KeyEvent.ACTION_UP) return Result.PASS;
            held = false;
            return canOpen && !canceled && focus == focusGeneration ? Result.OPEN : Result.CONSUME;
        }
    }
}
