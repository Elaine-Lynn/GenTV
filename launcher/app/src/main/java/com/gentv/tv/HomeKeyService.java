package com.gentv.tv;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserManager;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.IntPredicate;
import java.io.FileDescriptor;
import java.io.PrintWriter;

/**
 * Sends the remote's Home button to this launcher on remotes that emit KEYCODE_ALL_APPS for Home
 * (Xiaomi sticks and boxes). Android TV 9 routes that key only to the system-image launcher, so once
 * the stock launcher is disabled the button does nothing. Also handles configured remote shortcuts and Settings.
 *
 * With stock_home_redirect set, it also sends the stock launcher's home screen back here, for firmware that turns
 * that launcher on again after it was disabled (XGIMI's xrmservice does, on its own remote keys), or that cannot be
 * disabled at all, and a short press of Home opens this launcher even when the stock home is already on screen.
 *
 * With power_on_home set, a Live TV window (live_tv_package) that the firmware opens by itself at power-on is sent
 * back here too, until the first key press after boot or after the screen turns on (Changhong / Homwee boards).
 * With power_on_home_always set, Home comes up at every power-on whatever is in front, for TVs that resume their
 * last source: a Philips back on an HDMI input sends no window event until the input has a picture.
 *
 * With home_long_press_home set, it takes every Home press, so one held past the long-press timeout opens this launcher
 * instead of Android's ALL_APPS action, which nothing answers once the stock launcher is disabled (Philips TPM191E).
 *
 * Enable over adb:
 *   settings put secure enabled_accessibility_services com.gentv.tv/.HomeKeyService
 *   settings put secure accessibility_enabled 1
 */
public class HomeKeyService extends AccessibilityService {
    static final String ACTION_RETURN_HOME = "com.gentv.tv.action.RETURN_HOME";

    /** restore_key_services was on when the config was read: this helper is noted for ServiceRepair. */
    private boolean repairRecord;
    private SettingsKey settingsKey;
    /** consume_volume_keys: Volume Up/Down go to VolumeKeys instead of on to the firmware. */
    private boolean consumeVolumeKeys;
    /** app_keys, the same maps InputKeyService reads, for setups that run only this service. */
    private Map<Integer, String> appKeys = Collections.emptyMap();
    private Map<Integer, String> appScancodes = Collections.emptyMap();
    private Map<Integer, String> holdAppKeys = Collections.emptyMap();
    private Map<Integer, String> holdAppScancodes = Collections.emptyMap();
    private long userMappingRevision;
    private boolean configReady, destroyed;

    boolean userUnlocked() {
        return CompatApi.userUnlocked(CompatApi.service(this, UserManager.class));
    }

    private boolean configurationAvailable() { return !destroyed && configReady && userUnlocked(); }

    /** Waits for the user to unlock when Android binds this service at boot; null once the config is read. */
    private BroadcastReceiver unlockReceiver;
    private BroadcastReceiver homeDialogs;
    private long homeBroadcastAt;
    private int homeKeyEvents, homeBroadcasts, homeWindows, homeLaunches, rejectedHomeLaunches;
    private String pendingReturnSource;
    private final Runnable returnHome = () -> {
        String source = pendingReturnSource;
        pendingReturnSource = null;
        openHome(source);
    };
    private final Runnable lookAgain = this::lookAgain;
    /** The stock launcher's HOME activities (stock_home_redirect), disabled ones included. */
    private final Set<String> stockHome = new HashSet<>();
    /** stock_home_redirect, the stock launcher's package. */
    private String stockHomePackage = "";
    /** power_on_home: the Live TV package to send back to Home, empty when off; armed until this uptime or a key. */
    private String powerOnLiveTv = "";
    private long powerOnUntil;
    /** home_long_press_home: this service takes every Home press, held ones included. */
    private boolean homeLongPressHome;
    /** app_keys "front:" entries, and the package of the activity in front, from window changes while there are any. */
    private Map<Integer, String> frontAppKeys = Collections.emptyMap();
    private Map<Integer, String> frontAppScancodes = Collections.emptyMap();
    private String frontPackage = "";
    /** power_on_home_always: Home at every power-on, not only over Live TV. */
    private boolean powerOnAlways;
    /** power_on_home: re-arms after the screen turns on; null unless the key is on. */
    private BroadcastReceiver screenOnReceiver;
    /** Stops key filtering while a game controller is connected; null unless gamepad_passthrough and key_filter, or before the unlock. */
    private GamepadPassthrough gamepads;
    /** Screen-off receiver while guard_off_in_standby is set; null otherwise. */
    private BroadcastReceiver standbyExit;
    /** disableSelf is how this service leaves for standby, not the user turning it off. */
    private boolean steppingOut;
    /** The bound helper, so the opt-in broadcast can arm it without waiting for a new connection. */
    private static volatile HomeKeyService running;
    private static final Set<Runnable> connectionListeners = new CopyOnWriteArraySet<>();
    private DesktopGuardTargets guardTargets = DesktopGuardTargets.NONE;
    /** The last window reported, and the package guardTargets was last looked up for. */
    private ComponentName latestWindow;
    private String targetsFor = "";
    private long targetsAt, latestWindowAt;
    /** A key was pressed since boot: from then on the owner chose what is on screen. */
    private boolean touched;
    private final DesktopGuardHomeGesture homeGesture = new DesktopGuardHomeGesture();
    private boolean ownsHomeGesture, homeHidden, doubleHomeRecents;
    private DesktopGuardUsageProbe usageProbe;

    static boolean isRunning() { return running != null; }
    static void addConnectionListener(Runnable listener) { connectionListeners.add(listener); }
    static void removeConnectionListener(Runnable listener) { connectionListeners.remove(listener); }

    /** Both accessibility key services publish their binding changes on the main thread. */
    static void keyServiceConnectionChanged() {
        for (Runnable listener : connectionListeners) listener.run();
    }

    private void clearConnection() {
        if (running == this) {
            running = null;
            keyServiceConnectionChanged();
        }
    }

    static void refreshDesktopGuard() { if (running != null) running.loadConfig(); }
    static void disableOwnedWatchdog() {
        if (running != null && Build.VERSION.SDK_INT >= 24) running.disableSelf();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        boolean connected = isRunning();
        running = this;
        if (!connected) keyServiceConnectionChanged();
        // The service is directBootAware: Android 11 skips a service that is not while the user is still
        // locked at boot, writes accessibility_enabled=0 and, on TCL G03 firmware, never binds it after the
        // unlock. Config.load reads credential-protected storage, so wait for the unlock before reading it.
        UserManager users = CompatApi.service(this, UserManager.class);
        if (CompatApi.userUnlocked(users)) {
            loadConfig();
            return;
        }
        unlockReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                stopWaitingForUnlock();
                loadConfig();
            }
        };
        registerReceiver(unlockReceiver, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        // The unlock may have happened between the check and the registration.
        if (CompatApi.userUnlocked(users)) {
            stopWaitingForUnlock();
            loadConfig();
        }
    }

    private void stopWaitingForUnlock() {
        if (unlockReceiver == null) return;
        unregisterReceiver(unlockReceiver);
        unlockReceiver = null;
    }

    /** The opt-in broadcast: arm this binding now, or drop the receiver if the opt-in was turned off. */
    static void applyStandbyOptIn() {
        HomeKeyService service = running;
        if (service == null || !service.configurationAvailable()) return;
        if (GuardKeep.offInStandby(service)) service.armStandbyExit();
        else service.disarmStandbyExit();
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        configReady = false;
        clearConnection();
        stopWaitingForUnlock();
        watchHomeDialogs(false);
        if (usageProbe != null) { usageProbe.stop(); usageProbe = null; }
        if (screenOnReceiver != null) unregisterReceiver(screenOnReceiver);
        if (standbyExit != null) {
            try {
                unregisterReceiver(standbyExit);
            } catch (RuntimeException ignored) {
            }
            standbyExit = null;
        }
        if (gamepads != null) gamepads.stop();
        handler.removeCallbacksAndMessages(null);
        if (consumeVolumeKeys) VolumeKeys.stop();
        super.onDestroy();
    }

    /** Some TCL boards never wake from the remote while this helper stays bound with the screen off. */
    private void armStandbyExit() {
        if (standbyExit != null || !GuardKeep.offInStandby(this)) return;
        standbyExit = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
                leaveForStandby();
            }
        };
        registerReceiver(standbyExit, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        PowerManager power = CompatApi.service(this, PowerManager.class);
        if (power != null && !CompatApi.interactive(power)) leaveForStandby();
    }

    private void disarmStandbyExit() {
        if (standbyExit == null) return;
        try {
            unregisterReceiver(standbyExit);
        } catch (RuntimeException ignored) {
        }
        standbyExit = null;
    }

    private void leaveForStandby() {
        steppingOut = true;
        GuardKeep.stepOut(this);
    }

    private void loadConfig() {
        if (destroyed || !userUnlocked()) { configReady = false; return; }
        configReady = false;
        // Keycodes and the panel choice can also come from a theme; theme.sh restarts this service.
        Config config = Config.load(this);
        // restore_key_services: note that this helper runs, so Home can put it back after a force stop. Here, not
        // in onServiceConnected: the note is in credential-protected storage too, readable only after the unlock.
        repairRecord = config.restoreKeyServices || DesktopGuard.enabled(this);
        if (repairRecord) ServiceRepair.connected(this, getClass());
        settingsKey = new SettingsKey(this, config);
        consumeVolumeKeys = config.consumeVolumeKeys;
        appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        appScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        userMappingRevision = RemoteKeyMappings.revision(this);
        RemoteKeys.applyKeyFilter(this, config.keyFilter || DesktopGuard.enabled(this));
        watchHomeDialogs(DesktopGuard.enabled(this));
        guardTargets = DesktopGuard.enabled(this) ? DesktopGuard.homeTargets(this) : DesktopGuardTargets.NONE;
        if (Build.VERSION.SDK_INT >= 21 && DesktopGuard.enabled(this) && usageProbe == null) {
            usageProbe = new DesktopGuardUsageProbe(this, (component, eventAt) -> {
                if (observeSonyTvInput(component.getPackageName())) return;
                latestWindow = component;
                latestWindowAt = eventAt;
                returnFrom(component, eventAt);
            });
        } else if (!DesktopGuard.enabled(this) && usageProbe != null) { usageProbe.stop(); usageProbe = null; }
        int longHome = homeBehavior("config_longPressOnHomeBehavior");
        int doubleHome = homeBehavior("config_doubleTapOnHomeBehavior");
        doubleHomeRecents = doubleHome == 1;
        // Native Home can force-stop this app on firmware that excludes third-party HOME handlers.
        // Unknown/voice-assistant/quick-settings gestures retain their existing system handling.
        ownsHomeGesture = DesktopGuard.enabled(this) && DesktopGuardHomeGesture.supported(longHome, doubleHome);
        homeHidden = new Intent(Intent.ACTION_MAIN).setPackage(getPackageName()).addCategory(Intent.CATEGORY_HOME)
                .resolveActivity(getPackageManager()) == null;
        homeLongPressHome = config.homeLongPressHome;
        frontAppKeys = RemoteKeys.parseFrontAppKeys(config.appKeys);
        frontAppScancodes = RemoteKeys.parseFrontAppScancodes(config.appKeys);
        boolean watchFront = !frontAppKeys.isEmpty() || !frontAppScancodes.isEmpty();
        stockHome.clear();
        stockHomePackage = config.stockHomeRedirect;
        if (!config.stockHomeRedirect.isEmpty()) {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(config.stockHomeRedirect);
            for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)) {
                if (ri.activityInfo == null || DesktopGuardPolicy.firmwareSetup(ri.priority,
                        ri.activityInfo.packageName, ri.activityInfo.name + "/" + ri.activityInfo.targetActivity)) continue;
                stockHome.add(ri.activityInfo.name);
            }
        }
        // power_on_home, off by default. Not with boot_to_live_tv, or with Live TV picked as the Open on start app:
        // those open Live TV on purpose at boot.
        String openOnStart = config.openOnStartChoice
                ? getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).getString(OpenOnStart.KEY, "") : "";
        powerOnLiveTv = config.powerOnHome && !config.bootToLiveTv && !config.liveTvPackage.equals(openOnStart)
                ? config.liveTvPackage : "";
        powerOnAlways = config.powerOnHomeAlways && !config.bootToLiveTv && openOnStart.isEmpty();
        if (!powerOnLiveTv.isEmpty() || powerOnAlways) {
            armPowerOnHome();
        } else if (screenOnReceiver != null) {
            unregisterReceiver(screenOnReceiver);
            screenOnReceiver = null;
            powerOnUntil = 0;
        }
        // home_key_service.xml subscribes to no events, so the redirects ask for window changes only when one is on.
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            boolean observe = !stockHome.isEmpty() || !powerOnLiveTv.isEmpty() || watchFront || DesktopGuard.enabled(this)
                    || (powerOnAlways && "sony".equalsIgnoreCase(Build.MANUFACTURER));
            if (observe) info.eventTypes |= AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            else info.eventTypes &= ~AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
            setServiceInfo(info);
        }
        if (needsBootProbe(DesktopGuard.enabled(this), !stockHome.isEmpty(), !powerOnLiveTv.isEmpty()))
            probeAtBoot("probe_boot");
        armStandbyExit();
        // Firmware that withholds BOOT_COMPLETED from installed apps still binds this helper after the unlock.
        if (!DesktopGuard.homeAfterBoot(this)) DesktopGuard.recoverHome(this);
        holdAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        holdAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        // gamepad_passthrough, off by default. Only with key_filter on: off, the service never filters keys.
        if (Build.VERSION.SDK_INT >= 18 && config.gamepadPassthrough && config.keyFilter && gamepads == null) {
            gamepads = new GamepadPassthrough(this);
            gamepads.start();
        }
        configReady = true;
    }

    /** The guard's answer to a screen that came to the front: back to GenTV when it is another app's Home. */
    private boolean returnFrom(ComponentName window, long eventAt) {
        handler.removeCallbacks(lookAgain);
        if (!DesktopGuard.enabled(this)) return false;
        boolean own = window.getPackageName().equals(getPackageName());
        long now = SystemClock.elapsedRealtime();
        // Launchers are installed, removed and chosen as the default while this service stays bound for weeks. Right
        // after the unlock Android may not list all of them yet, so at boot the list is not kept for long either.
        if (!own && (!window.getPackageName().equals(targetsFor)
                || now < BOOT_WINDOW_MS && now - targetsAt >= LOOK_AGAIN_MS)) {
            targetsFor = window.getPackageName();
            targetsAt = now;
            guardTargets = DesktopGuard.homeTargets(this, targetsFor);
        }
        boolean untouchedBoot = !touched && now < BOOT_WINDOW_MS;
        if (DesktopGuard.onHomeComponent(this, window, guardTargets, eventAt, untouchedBoot)) {
            homeWindows++;
            openHome(untouchedBoot ? "window_boot" : "window");
            // The other launcher may open itself once more, over a GenTV that is still loading.
            if (untouchedBoot) handler.postDelayed(lookAgain, LOOK_AGAIN_MS);
            return true;
        }
        long retry = DesktopGuard.retryAfter();
        if (retry > 0) handler.postDelayed(lookAgain, retry);
        else if (untouchedBoot && !own) handler.postDelayed(lookAgain, LOOK_AGAIN_MS);
        return false;
    }

    /** How long until the same screen is looked at again, at boot. */
    private static final long LOOK_AGAIN_MS = 2000;

    /** The last window reported may still be in front although nothing new was reported about it. */
    private void lookAgain() {
        ComponentName window = latestWindow;
        if (!configurationAvailable() || window == null || window.getPackageName().equals(getPackageName())) return;
        if (!DesktopGuard.homeVisibleThisBoot(this)) returnFrom(window, latestWindowAt);
        else if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) handler.postDelayed(lookAgain, LOOK_AGAIN_MS);
    }

    /**
     * Whether this service answers a Home press itself. Only where the firmware has no other use for the key, and
     * where letting Android have it is no good: it can't find GenTV, or it would show its chooser first.
     */
    private boolean takesHomeKey(KeyEvent event) {
        if (!ownsHomeGesture || event.getAction() != KeyEvent.ACTION_DOWN || !DesktopGuard.enabled(this)
                || !DesktopGuard.interactive(this)) return false;
        if (event.getRepeatCount() == 0) guardTargets = DesktopGuard.homeTargets(this);
        return homeHidden || guardTargets.choosing();
    }

    /** A tap's target: the "front:" entry while the button's own app is already in front, else the usual one. */
    private String inFront(Map<Integer, String> keys, Map<Integer, String> front, int code) {
        String target = keys.get(code);
        String alt = front.get(code);
        return alt != null && RemoteKeys.inFront(target, frontPackage) ? alt : target;
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        // Direct Boot can deliver keys before the unlock broadcast/config load. Let Android handle them.
        if (!configurationAvailable()) return false;
        if (event.getKeyCode() == KeyEvent.KEYCODE_HOME && event.getAction() == KeyEvent.ACTION_UP) homeKeyEvents++;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getKeyCode() != KeyEvent.KEYCODE_POWER
                && event.getKeyCode() != KeyEvent.KEYCODE_WAKEUP) touched = true;
        if (RemoteKeyCapture.handle(event)) return true;
        if (userMappingRevision != RemoteKeyMappings.revision(this)) {
            Config updated = Config.load(this);
            appKeys = RemoteKeys.parseAppKeys(updated.appKeys);
            appScancodes = RemoteKeys.parseAppScancodes(updated.appKeys);
            holdAppKeys = RemoteKeys.parseHoldAppKeys(updated.appKeys);
            holdAppScancodes = RemoteKeys.parseHoldAppScancodes(updated.appKeys);
            frontAppKeys = RemoteKeys.parseFrontAppKeys(updated.appKeys);
            frontAppScancodes = RemoteKeys.parseFrontAppScancodes(updated.appKeys);
            userMappingRevision = RemoteKeyMappings.revision(this);
        }
        // power_on_home: the first key after power-on hands the TV to the user (power and wake keys don't count).
        if (powerOnUntil != 0 && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() != KeyEvent.KEYCODE_POWER && event.getKeyCode() != KeyEvent.KEYCODE_WAKEUP) {
            powerOnUntil = 0;
        }
        if (consumeVolumeKeys && VolumeKeys.handle(this, event)) return true;
        int scanCode = event.getScanCode(), keyCode = event.getKeyCode();
        if (settingsKey.matches(event)) {
            SettingsKey.Mapping mapping = SettingsKey.Mapping.choose(
                    inFront(appScancodes, frontAppScancodes, scanCode), holdAppScancodes.get(scanCode),
                    inFront(appKeys, frontAppKeys, keyCode), holdAppKeys.get(keyCode));
            return settingsKey.handle(this, event, mapping, true);
        }
        // A scancode entry is more specific than any keycode, so it goes first.
        if (RemoteKeys.handle(this, event, inFront(appScancodes, frontAppScancodes, scanCode),
                holdAppScancodes.get(scanCode))) return true;
        if (RemoteKeys.handle(this, event, inFront(appKeys, frontAppKeys, keyCode),
                holdAppKeys.get(keyCode))) return true;
        if (HaierYunOs.sourceButton(keyCode, scanCode) && HaierYunOs.matches(this)) {
            return MainActivity.handleHaierSourceButton(event);
        }
        // home_long_press_home: Android never sees the Home key, so a held press cannot turn into ALL_APPS.
        if (homeLongPressHome && event.getKeyCode() == KeyEvent.KEYCODE_HOME) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openHome();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_HOME
                && (homeGesture.held() || takesHomeKey(event))) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                homeGesture.down(event.getEventTime(), doubleHomeRecents, ViewConfiguration.getDoubleTapTimeout());
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                DesktopGuardHomeGesture.Action action = homeGesture.up(event.getEventTime(), event.isCanceled());
                if (DesktopGuard.enabled(this) && !event.isCanceled()) {
                    DesktopGuard.homePressed(this);
                    if (action == DesktopGuardHomeGesture.Action.HOME) openHome("home_key");
                    else if (action == DesktopGuardHomeGesture.Action.RECENTS) {
                        openGuardRecents(this::performGlobalAction);
                    }
                }
            }
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_HOME && (!stockHome.isEmpty() || DesktopGuard.enabled(this))) {
            DesktopGuard.homePressed(this);
            redirectHomeKey(event);
            return false;
        }
        if (event.getKeyCode() != KeyEvent.KEYCODE_ALL_APPS) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openHome();
        return true;
    }

    /** Unbound by Android: the user turned the helper off, so Home doesn't put it back (ServiceRepair). */
    @Override
    public boolean onUnbind(Intent intent) {
        clearConnection();
        if (repairRecord && !steppingOut) ServiceRepair.disconnected(this, getClass());
        return super.onUnbind(intent);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!configurationAvailable()) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        boolean sonyInput = observeSonyTvInput(event.getPackageName());
        if (event.getPackageName() != null && event.getClassName() != null) {
            latestWindow = new ComponentName(event.getPackageName().toString(), event.getClassName().toString());
            latestWindowAt = event.getEventTime();
            if (returnFrom(latestWindow, latestWindowAt)) return;
        }
        // app_keys "front:" entries: only activities count, so a toast or the volume bar doesn't change the app in front.
        if ((!frontAppKeys.isEmpty() || !frontAppScancodes.isEmpty())
                && event.getPackageName() != null && event.getClassName() != null) {
            try {
                ComponentName window = new ComponentName(event.getPackageName().toString(), event.getClassName().toString());
                getPackageManager().getActivityInfo(window, 0);
                frontPackage = window.getPackageName();
            } catch (PackageManager.NameNotFoundException notAnActivity) {
                // a dialog, panel or overlay: the app under it is still in front
            }
        }
        if (sonyInput) return;
        // power_on_home: the firmware opened Live TV by itself at power-on, before anyone pressed a key.
        if (powerOnRedirect(powerOnLiveTv, event.getPackageName(), SystemClock.elapsedRealtime(), powerOnUntil)) {
            openHome();
            return;
        }
        // stock_home_redirect: the firmware turned the stock launcher back on and its home screen came up.
        CharSequence cls = event.getClassName();
        if (!stockHome.isEmpty() && cls != null && stockHome.contains(cls.toString())) openHome();
    }

    private long sonyInputSeenAt = -3000;

    private boolean observeSonyTvInput(CharSequence packageName) {
        if (!DesktopGuardPolicy.sonyTvInput(Build.MANUFACTURER, packageName)) return false;
        // The TV player opening on CEC wake is foreground evidence. Leave the Home key itself usable.
        sonyInputSeenAt = SystemClock.elapsedRealtime();
        powerOnUntil = 0;
        return true;
    }

    /** How long power_on_home stays armed after the screen turns on without a reboot. */
    static final long SCREEN_ON_WINDOW_MS = 60 * 1000L;

    /** power_on_home: armed for the boot window (if this bind is part of the boot) and after every screen-on. */
    private void armPowerOnHome() {
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) {
            powerOnUntil = BOOT_WINDOW_MS;
            if (powerOnAlways) handler.postDelayed(this::homeAtPowerOn, POWER_ON_ALWAYS_DELAY_MS);
        }
        if (screenOnReceiver != null) return;
        screenOnReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                powerOnUntil = SystemClock.elapsedRealtime() + SCREEN_ON_WINDOW_MS;
                if (powerOnAlways) handler.postDelayed(HomeKeyService.this::homeAtPowerOn, POWER_ON_ALWAYS_DELAY_MS);
            }
        };
        registerReceiver(screenOnReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    /** power_on_home_always: after the firmware has brought its last source back (Philips: within 0.5 s). */
    static final long POWER_ON_ALWAYS_DELAY_MS = 800L;

    /** power_on_home_always: Home, unless a key was pressed since the screen came on (the user has the TV). */
    private void homeAtPowerOn() {
        long now = SystemClock.elapsedRealtime();
        if (stillArmed(now, powerOnUntil) && now - sonyInputSeenAt >= 3000) openHome();
    }

    static boolean stillArmed(long now, long armedUntil) {
        return now < armedUntil;
    }

    /** The settings menu offers Restart only while this helper is bound: it opens the system power menu. */
    static boolean canOpenPowerMenu() {
        return running != null;
    }

    /** The system power menu (Restart, and Power off where the firmware has it); the TV asks before it acts. */
    static void openPowerMenu() {
        HomeKeyService service = running;
        if (service != null) service.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
    }

    static boolean powerOnRedirect(String liveTv, CharSequence pkg, long now, long armedUntil) {
        return !liveTv.isEmpty() && pkg != null && liveTv.contentEquals(pkg) && now < armedUntil;
    }

    /** How long after boot the first bind still counts as "at boot" for probeAtBoot. */
    static final long BOOT_WINDOW_MS = 3 * 60 * 1000L;

    /** The stock Home may already be visible when this service binds, so no window event reaches the guard.
     *  ProbeActivity closes immediately; only a returned stock Home window triggers the existing redirect.
     *  A second check after BOOT_COMPLETED covers firmwares that open Home later than the service. */
    private void probeAtBoot(String marker) {
        if (!DesktopGuard.interactive(this) || !DesktopGuard.unlocked(this)) return;
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (boot < 0) boot = DesktopGuard.bootNumber(this);   // Android 6 and earlier keep no count
        SharedPreferences prefs = getSharedPreferences("boot", MODE_PRIVATE);
        if (!firstBindAfterBoot(boot, prefs.getInt(marker, -1), SystemClock.elapsedRealtime())) return;
        prefs.edit().putInt(marker, boot).apply();
        try {
            startActivity(new Intent(this, ProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException ignored) {   // As in openHome.
        }
    }

    static boolean needsBootProbe(boolean guard, boolean stockRedirect, boolean liveTvRedirect) {
        return guard || stockRedirect || liveTvRedirect;
    }

    /** BOOT_COMPLETED may follow the first accessibility bind. Recheck only while Home guard is active. */
    static void checkBootHome() {
        HomeKeyService service = running;
        if (service == null || !service.configurationAvailable()) return;
        service.handler.postDelayed(() -> {
            if (!service.configurationAvailable() || !DesktopGuard.enabled(service) || service.guardTargets.isEmpty()
                    || DesktopGuard.homeVisibleThisBoot(service)) return;
            service.probeAtBoot("guard_complete_probe_boot");
        }, 1500);
    }

    static boolean firstBindAfterBoot(int boot, int lastBoot, long uptimeMs) {
        return boot >= 0 && boot != lastBoot && uptimeMs < BOOT_WINDOW_MS;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** stock_home_redirect on the Home key: when the stock home is already on screen (it came up at boot, before
     *  Android bound this service), Home brings it up again with no window change, so the redirect above never
     *  fires and the TV stays on the stock home until another app opens (#1116). A short press opens this
     *  launcher shortly after the system has handled the key; a long press (Google TV's quick settings) is left
     *  alone. Held time, not repeats: key repeats are made after accessibility filtering, so none arrive here. */
    private void redirectHomeKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                && isShortPress(event.getDownTime(), event.getEventTime(), ViewConfiguration.getLongPressTimeout())) {
            scheduleHomeReturn(DesktopGuardPolicy.HOME_DELAY_MS, DesktopGuard.enabled(this) ? "home_key" : null);
        }
    }

    static boolean isShortPress(long downTime, long upTime, long longPressTimeout) {
        return upTime - downTime < longPressTimeout;
    }

    private void openHome() { openHome(null); }

    private void openHome(String guardSource) {
        if (!configurationAvailable()) return;
        handler.removeCallbacks(returnHome);
        pendingReturnSource = null;
        homeLaunches++;
        DesktopGuard.requestHomeReturn(this);
        Intent home = new Intent(Intent.ACTION_MAIN).setPackage(getPackageName()).addCategory(Intent.CATEGORY_HOME);
        Intent direct = new Intent(this, MainActivity.class).setAction(ACTION_RETURN_HOME);
        // Some Android 9 TV firmware hides third-party HOME handlers even though their Activity is enabled.
        Intent open = homeNeedsExplicitComponent(stockHomeStays(), home.resolveActivity(getPackageManager()) != null)
                ? direct : home;
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED;
        try {
            startActivity(open.addFlags(flags));
            if (guardSource != null) {
                DesktopGuard.noteReturnDispatched(guardSource);
                ProductEvents.send(this, "desktop_guard", "action", "return_home",
                        "source", guardSource, "result", "requested");
            }
        } catch (RuntimeException refused) {
            // Not only a missing Activity or permission: a fault inside the system's own launch code is rethrown
            // here (a Letv with Android 5.0 gives a NullPointerException), and it must not end this service.
            rejectedHomeLaunches++;
            // Resolution and launch can disagree after a firmware/Home-role change. Retry only the explicit Activity.
            if (open.getComponent() == null) {
                try {
                    startActivity(direct.addFlags(flags));
                    if (guardSource != null) {
                        DesktopGuard.noteReturnDispatched(guardSource);
                        ProductEvents.send(this, "desktop_guard", "action", "return_home",
                                "source", guardSource, "result", "retry_requested");
                    }
                } catch (RuntimeException unavailable) {
                    if (guardSource != null) {
                        ProductEvents.send(this, "desktop_guard", "action", "return_home",
                                "source", guardSource, "result", "fail");
                    }
                    android.util.Log.w("GenTV.Guard", "System declined the explicit Home Activity", unavailable);
                }
            } else {
                if (guardSource != null) {
                    ProductEvents.send(this, "desktop_guard", "action", "return_home",
                            "source", guardSource, "result", "fail");
                }
                android.util.Log.w("GenTV.Guard", "System declined the explicit Home Activity", refused);
            }
        }
    }

    static boolean homeNeedsExplicitComponent(boolean keepStockHomeTask, boolean homeResolves) {
        return keepStockHomeTask || !homeResolves;
    }

    static boolean isHomeReturn(boolean homeCategory, String action) {
        return homeCategory || ACTION_RETURN_HOME.equals(action);
    }

    static boolean isHomeDialogReason(String reason) { return "homekey".equals(reason); }

    @android.annotation.SuppressLint("DiscouragedApi")
    private int homeBehavior(String name) {
        try {
            int id = getResources().getIdentifier(name, "integer", "android");
            return id == 0 ? -1 : getResources().getInteger(id);
        } catch (RuntimeException unavailable) { return -1; }
    }

    static void openGuardRecents(IntPredicate performAction) {
        try {
            performAction.test(GLOBAL_ACTION_RECENTS);
        } catch (RuntimeException unavailable) {
            // A rejected action or an unavailable system service must end only this gesture.
        }
    }

    private void scheduleHomeReturn(long delay, String guardSource) {
        // Persist before returning the key to Android: some TV Home handlers kill this process immediately.
        DesktopGuard.requestHomeReturn(this);
        pendingReturnSource = guardSource;
        handler.removeCallbacks(returnHome);
        handler.postDelayed(returnHome, delay);
    }

    private void watchHomeDialogs(boolean watch) {
        if (!watch && homeDialogs != null) {
            try { unregisterReceiver(homeDialogs); } catch (RuntimeException ignored) { }
            homeDialogs = null;
        } else if (watch && homeDialogs == null) {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (!configurationAvailable() || !DesktopGuard.enabled(context) || !DesktopGuard.interactive(context)
                            || !isHomeDialogReason(intent.getStringExtra("reason"))) return;
                    homeBroadcasts++;
                    DesktopGuard.homePressed(context);
                    long now = SystemClock.elapsedRealtime();
                    scheduleHomeReturn(DesktopGuardPolicy.homeDelay(homeBroadcastAt == 0 ? -1 : now - homeBroadcastAt,
                            guardTargets.contested()), "home_broadcast");
                    homeBroadcastAt = now;
                }
            };
            try {
                registerHomeDialogs(receiver);
                homeDialogs = receiver;
            } catch (RuntimeException refused) {
                android.util.Log.w("GenTV.Guard", "Home broadcast observation unavailable", refused);
            }
        }
    }

    // API 17-32 use a signature sender permission; explicit not-exported flags are available on API 33+.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerHomeDialogs(BroadcastReceiver receiver) {
        IntentFilter filter = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, filter, getPackageName() + ".permission.GUARD_HOME_BROADCAST", null);
    }

    @Override protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        AccessibilityServiceInfo info = getServiceInfo();
        writer.println("GenTV home helper: guard=" + DesktopGuard.enabled(this)
                + " keyFilter=" + (info != null && (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0)
                + " directHome=" + (ownsHomeGesture && (homeHidden || guardTargets.choosing())) + " doubleHomeRecents=" + doubleHomeRecents
                + " usageFallback=" + (usageProbe != null && DesktopGuardUsageProbe.allowed(this))
                + " homeKeys=" + homeKeyEvents + " homeBroadcasts=" + homeBroadcasts + " homeWindows=" + homeWindows
                + " launches=" + homeLaunches + " rejected=" + rejectedHomeLaunches);
    }

    /** stock_home_redirect while Android's Home is still the stock launcher (launcherx on Google TV outranks this
     *  one). A Home intent would then put this launcher in the home task and make it the home process, and from
     *  Android 10 the stock launcher, no longer exempt from the limits on background activity starts, can't open
     *  apps for the remote's YouTube and Netflix buttons (#1274). openHome starts it like an app instead:
     *  our explicit return action avoids firmware HOME filtering and resets MainActivity to its first tile.
     *  A MainActivity already in the home task, as the install scripts' first start leaves it, is reused as it is
     *  until that task goes (a restart or a reinstall). With this launcher or Android's chooser as Home, openHome
     *  keeps the Home intent. */
    private boolean stockHomeStays() {
        if ((stockHome.isEmpty() && !DesktopGuard.enabled(this)) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        ResolveInfo home = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && home.activityInfo != null && (stockHomePackage.equals(home.activityInfo.packageName)
                || DesktopGuard.enabled(this) && !getPackageName().equals(home.activityInfo.packageName));
    }

    @Override
    public void onInterrupt() {
    }
}
