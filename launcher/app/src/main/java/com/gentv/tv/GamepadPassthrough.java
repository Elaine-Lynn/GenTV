package com.gentv.tv;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.input.InputManager;
import android.os.Build;
import android.view.InputDevice;
import java.util.Locale;

/**
 * Stops HomeKeyService and InputKeyService filtering keys while a game controller is connected. With key filtering on,
 * Android routes every input event through the accessibility layer and re-injects the ones the service passes on:
 * <ul>
 * <li>Some firmware does not survive that ({@link #crashesOnFilteredInput}): with a controller or a mouse connected
 *     the whole TV restarts. There this is always on, for both.</li>
 * <li>Games (Steam Link with an Xbox controller, on a TCL G07) stop seeing the controller's buttons as the
 *     controller's. Other firmware has this only where it is asked for (gamepad_passthrough, off by default).</li>
 * </ul>
 * The remote buttons the services handle do nothing until the controller disconnects; filtering then comes back. The
 * desktop guard still returns from another Home by its window, only later than by the key.
 */
final class GamepadPassthrough implements InputManager.InputDeviceListener {
    private final AccessibilityService service;
    private final InputManager input;
    /** A mouse counts too: only on firmware that restarts, since games have no trouble with a filtered mouse. */
    private final boolean mice;

    private GamepadPassthrough(AccessibilityService service, boolean mice) {
        this.service = service;
        this.input = (InputManager) service.getSystemService(Context.INPUT_SERVICE);
        this.mice = mice;
    }

    /**
     * Starts or stops the passthrough of a service; returns the one now running, or null.
     *
     * @param filtering whether the service is to filter keys at all: where it is not, this must not turn it back on
     * @param asked     gamepad_passthrough
     */
    static GamepadPassthrough apply(AccessibilityService service, GamepadPassthrough current, boolean filtering,
                                    boolean asked) {
        if (Build.VERSION.SDK_INT < 18) return null;
        boolean crashes = crashesOnFilteredInput(service);
        boolean wanted = filtering && (asked || crashes);
        if (wanted == (current != null)) return current;
        if (!wanted) {
            current.stop();
            if (filtering) current.filter(true);
            return null;
        }
        GamepadPassthrough started = new GamepadPassthrough(service, crashes);
        started.input.registerInputDeviceListener(started, null);
        started.update();
        return started;
    }

    void stop() {
        input.unregisterInputDeviceListener(this);
    }

    /**
     * Firmware whose system process goes down, and the TV with it, when filtered input is injected again. Reported to
     * and traced by Aerial TV (MIT, pengchujin):
     * <ul>
     * <li>Xiaomi's PatchWall TVs hang in AccessibilityInputFilter until the watchdog restarts them (MiTV-MFTR0,
     *     Android 11: a controller in #774 and #1882, a Bluetooth mouse in #988). Known by its Home or system UI.</li>
     * <li>TCL T966D5 (Android 14) and TC8000 AY30A2 (Android 11, #1109) cast every filtered event to KeyEvent, which
     *     a mouse's or a controller's MotionEvent is not.</li>
     * </ul>
     */
    static boolean crashesOnFilteredInput(Context context) {
        return castsMotionToKey(Build.DEVICE, Build.PRODUCT, Build.MODEL)
                || installed(context, "com.mitv.tvhome") || installed(context, "com.xiaomi.mitv.systemui");
    }

    static boolean castsMotionToKey(String... buildNames) {
        for (String name : buildNames) {
            String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            if (lower.contains("t966d5") || lower.contains("ay30a2")) return true;
        }
        return false;
    }

    /** Also true for a disabled package: the firmware stays the same when its Home was switched off. */
    private static boolean installed(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException absent) {
            return false;
        }
    }

    /**
     * A gamepad has all the SOURCE_GAMEPAD bits and the SOURCE_JOYSTICK ones, as dumpsys input reports them on a TCL
     * G07. Either alone is not enough: the Bluetooth voice remote reports a joystick (BT_RC833_U1: 0x01000311), and
     * the firmware's virtual-search keyboard, which isVirtual() misses, reports a gamepad (0x00000701). An Xbox
     * controller reports both (0x01000511).
     */
    static boolean isGamepad(int sources) {
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                && (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    /** A mouse someone plugged in or paired. TCL's own pointer for its infrared remote reports a mouse too. */
    static boolean isMouse(int sources, boolean external) {
        return external && (sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
    }

    private boolean controllerConnected() {
        for (int id : input.getInputDeviceIds()) {
            InputDevice device = input.getInputDevice(id);
            if (device == null || device.isVirtual()) continue;
            if (isGamepad(device.getSources())) return true;
            // Android tells whether a device is built in only from 10 on; the TVs above run 11 and 14.
            if (mice && Build.VERSION.SDK_INT >= 29 && isMouse(device.getSources(), device.isExternal())) return true;
        }
        return false;
    }

    private void update() {
        filter(!controllerConnected());
    }

    private void filter(boolean filter) {
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null) return;
        boolean filtering = (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0;
        if (filter == filtering) return;
        info.flags ^= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        service.setServiceInfo(info);
        // The release of a volume key held right now never arrives: end its repeat here.
        if (!filter) VolumeKeys.stop();
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        update();
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        update();
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
        update();
    }
}
