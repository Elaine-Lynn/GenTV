package com.gentv.tv;

import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import java.util.Collections;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Maps the remote's Input button to the system input switcher, from any app. Remotes such as the Chromecast voice
 * remote send KEYCODE_TV for it, others (KTC and Kalley Realtek Google TV remotes) KEYCODE_TV_INPUT; on Google TV
 * the stock launcher handles both, so with the stock launcher disabled the button does nothing. Buttons listed in
 * input_key_keycodes (config.xml or a theme) open the input switcher the same way, and app_keys start an app (a
 * YouTube button that only the stock launcher answered). Every other key passes through untouched.
 * Opt-in: off until the owner enables it as an accessibility service.
 */
public class InputKeyService extends AccessibilityService {
    private static volatile InputKeyService running;
    static boolean isRunning() { return running != null; }

    private void clearConnection() {
        if (running == this) {
            running = null;
            HomeKeyService.keyServiceConnectionChanged();
        }
    }

    private int[] inputKeycodes = new int[0];
    private SettingsKey settingsKey;
    private Map<Integer, String> appKeys = Collections.emptyMap();
    private Map<Integer, String> appScancodes = Collections.emptyMap();
    private Map<Integer, String> holdAppKeys = Collections.emptyMap();
    private Map<Integer, String> holdAppScancodes = Collections.emptyMap();
    private long userMappingRevision;
    /** restore_key_services was on when the config was read: this helper is noted for ServiceRepair. */
    private boolean repairRecord;
    /** consume_volume_keys: Volume Up/Down go to VolumeKeys instead of on to the firmware. */
    private boolean consumeVolumeKeys;
    /** Stops key filtering while a game controller is connected; null unless gamepad_passthrough and key_filter. */
    private GamepadPassthrough gamepads;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        boolean connected = isRunning();
        running = this;
        if (!connected) HomeKeyService.keyServiceConnectionChanged();
        // From config.xml or a theme's config.json; theme.sh rebinds this service after a push.
        Config config = Config.load(this);
        // restore_key_services: note that this helper runs, so Home can put it back after a force stop.
        repairRecord = config.restoreKeyServices;
        if (repairRecord) ServiceRepair.connected(this, getClass());
        inputKeycodes = config.inputKeycodes;
        settingsKey = new SettingsKey(this, config);
        consumeVolumeKeys = config.consumeVolumeKeys;
        appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        appScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        userMappingRevision = RemoteKeyMappings.revision(this);
        RemoteKeys.applyKeyFilter(this, config.keyFilter);
        holdAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        holdAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        // gamepad_passthrough, off by default. Only with key_filter on: off, the service never filters keys.
        if (config.gamepadPassthrough && config.keyFilter && gamepads == null) {
            gamepads = new GamepadPassthrough(this);
            gamepads.start();
        }
    }

    static boolean isInputKey(int keyCode, int[] inputKeycodes) {
        if (keyCode == KeyEvent.KEYCODE_TV || keyCode == KeyEvent.KEYCODE_TV_INPUT) return true;
        for (int code : inputKeycodes) if (keyCode == code) return true;
        return false;
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (RemoteKeyCapture.handle(event)) return true;
        if (userMappingRevision != RemoteKeyMappings.revision(this)) {
            Config updated = Config.load(this);
            appKeys = RemoteKeys.parseAppKeys(updated.appKeys);
            appScancodes = RemoteKeys.parseAppScancodes(updated.appKeys);
            holdAppKeys = RemoteKeys.parseHoldAppKeys(updated.appKeys);
            holdAppScancodes = RemoteKeys.parseHoldAppScancodes(updated.appKeys);
            userMappingRevision = RemoteKeyMappings.revision(this);
        }
        if (consumeVolumeKeys && VolumeKeys.handle(this, event)) return true;
        int scanCode = event.getScanCode(), keyCode = event.getKeyCode();
        if (settingsKey != null && settingsKey.matches(event)) {
            SettingsKey.Mapping mapping = SettingsKey.Mapping.choose(appScancodes.get(scanCode),
                    holdAppScancodes.get(scanCode), appKeys.get(keyCode), holdAppKeys.get(keyCode));
            return settingsKey.handle(this, event, mapping, false);
        }
        // A scancode entry is more specific than any keycode, so it goes first.
        if (RemoteKeys.handle(this, event, appScancodes.get(event.getScanCode()),
                holdAppScancodes.get(event.getScanCode()))) return true;
        if (RemoteKeys.handle(this, event, appKeys.get(event.getKeyCode()),
                holdAppKeys.get(event.getKeyCode()))) return true;
        if (HaierYunOs.sourceButton(keyCode, scanCode) && HaierYunOs.matches(this)) {
            return MainActivity.handleHaierSourceButton(event);
        }
        if (!isInputKey(event.getKeyCode(), inputKeycodes)) return false;
        Intent target = new Intent(MainActivity.ACTION_VIEW_INPUTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return handleInputKey(event.getAction(), event.isCanceled(),
                () -> SystemSettings.canOpen(this, target), () -> startActivity(target));
    }

    static boolean handleInputKey(int action, boolean canceled, BooleanSupplier canOpen, Runnable launch) {
        // Probe on both edges. Firmware that owns the physical Source key needs the down event too.
        if (!canOpen.getAsBoolean()) return false;
        if (action != KeyEvent.ACTION_UP || canceled) return true;
        try {
            launch.run();
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    /** Unbound by Android: the user turned the helper off, so Home doesn't put it back (ServiceRepair). */
    @Override
    public boolean onUnbind(Intent intent) {
        clearConnection();
        if (repairRecord) ServiceRepair.disconnected(this, getClass());
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        clearConnection();
        if (gamepads != null) gamepads.stop();
        if (consumeVolumeKeys) VolumeKeys.stop();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
