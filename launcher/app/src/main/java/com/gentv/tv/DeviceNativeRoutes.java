package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Firmware entry points from Aerial TV (MIT, copyright 2026 pengchujin), adapted to GenTV's
 * component checks and existing source profiles. The exported system component is the device probe.
 */
final class DeviceNativeRoutes {
    private static final String TAG = "GenTV.DeviceRoutes";
    private static final String HISENSE_SETTINGS = "com.android.tv.settings/com.hisense.systemsettings.MainActivity";
    private static final String FENGOS_SETTINGS =
            "cn.formovie.fengos.settings/cn.formovie.fengos.settings.ui.activity.MainActivity";
    private static final String LETV_SETTINGS = "com.stv.globalsetting/com.stv.globalsetting.activity.SettingActivity";
    private static final String LETV_OLD_SETTINGS = "com.stv.t2.globalsetting/com.stv.t2.globalsetting.GlobalSettingActivity";
    private static final String LETV_INPUTS = "com.stv.signalsourcemanager/com.stv.signalsourcemanager.MainActivity";
    private static final String WHALEY_SETTINGS = "com.helios.setting/com.helios.activity.StartActivity";
    private static final String SKYWORTH_SETTINGS =
            "com.skyworthdigital.settings/com.skyworthdigital.settings.activity.MainActivity";
    private static final String CHANGHONG_SETTINGS = "com.changhong.easysetting/com.changhong.easysetting.MainService";
    private static final String XGIMI_SETTINGS = "com.android.newsettings/com.xgimi.newsettings.SettingService";
    private static final String DANGBEI_SETTINGS =
            "com.dangbei.leard.settings/com.dangbei.lerad.settings.ui.main.SettingsActivity";
    private static final String HAQU_SETTINGS = "com.dangbei.haqusetting/com.dangbei.haqusetting.ui.HomeActivity";
    static final String XIAOMI_INPUT_PLAYER =
            "com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.ExternalSourceActivity";
    static final String XIAOMI_INPUT_ACTION = "com.xiaomi.mitv.tvplayer.EXTSRC_PLAY";

    private DeviceNativeRoutes() {}

    static boolean openSettings(Context context, String action, Consumer<Intent> start) {
        switch (action) {
            case Settings.ACTION_SETTINGS:
                boolean haierYunOs = HaierYunOs.matches(context);
                // Dangbei B3 and Haqu K3 Ultra Max answer no standard settings action. Newer Dangbei firmware does,
                // with a different page, so its own handler keeps priority there.
                boolean noStandardPage = !SystemSettings.canOpen(context, new Intent(Settings.ACTION_SETTINGS));
                return (haierYunOs && showService(context, HaierYunOs.settingsPanel(), true))
                        || showService(context, changhong(null), false)
                        || showService(context, xgimi("Settings://com.xgimi.misckey.main/mainPage"), false)
                        || openSmartisanSettings(context, start)
                        || showService(context, explicit("com.konka.settings.action.SETTING_MAIN_VIEW",
                                "com.konka.tvsettings/com.konka.service.SettingService"), false)
                        || openActivity(context, start,
                                main(FENGOS_SETTINGS),
                                main(LETV_OLD_SETTINGS),
                                explicit("com.xiaomi.mitv.settings.SETTINGS",
                                        "com.xiaomi.mitv.settings/com.xiaomi.mitv.settings.entry.MainActivity"),
                                haierYunOs ? null : HaierYunOs.legacySettings(),
                                explicit(Settings.ACTION_SETTINGS, HISENSE_SETTINGS),
                                main(LETV_SETTINGS),
                                main(SKYWORTH_SETTINGS),
                                main("com.konka.tvsettings/com.konka.settingcenter.settings.view.MainSettingsActivity"),
                                main("com.konka.systemsetting/com.konka.systemsetting.MainActivity"),
                                main("com.baofengtv.settings/com.baofengtv.settings.MainActivity"),
                                main("com.android.settings/com.asu.settings.TvMainActivity"),
                                main("com.tcl.settings/com.tcl.settings.ui.MainActivity"),
                                main("com.tcl.settings/com.tcl.settings.MainActivity"),
                                main("com.pptv.setting/com.pptv.setting.root.SettingsActivity"),
                                main("com.amazon.tv.launcher/com.amazon.tv.launcher.ui.MainSettingsActivity")
                                        .addCategory("android.intent.category.LEANBACK_SETTINGS"),
                                new Intent(Intent.ACTION_VIEW, Uri.parse("Settings://com.xgimi.misckey.main/mainPage")),
                                main("com.android.newsettings/com.xgimi.newsettings.mock.MockActivity"),
                                new Intent(Intent.ACTION_VIEW, Uri.parse("tvsetting://com.huawei.homevision.settings/main")),
                                main(WHALEY_SETTINGS),
                                noStandardPage ? main(DANGBEI_SETTINGS) : null,
                                noStandardPage ? main(HAQU_SETTINGS) : null);
            case Settings.ACTION_WIFI_SETTINGS:
                return openNetwork(context, start);
            case Settings.ACTION_DISPLAY_SETTINGS:
                return (InputSources.isOppoM632(Build.MODEL) && SystemSettings.trySystemActivity(context,
                                new Intent("android.settings.IMAGE_SETTINGS"), start))
                        || showService(context, changhong("StatusBar_to_videoset"), false)
                        || sendSystemBroadcast(context, explicit("com.xiaomi.mitv.settings.BACKLIGHT_POPUP",
                                "com.xiaomi.mitv.settings/com.xiaomi.mitv.settings.SettingsBroadcastReceiver"))
                        || SystemSettings.trySystemActivity(context,
                                explicit(action, "com.tcl.settings/com.tcl.settings.PictureActivity"), start)
                        || showService(context, new Intent("com.tcl.settings.SHOW_WINDOW")
                                .setPackage("com.tcl.settings").putExtra("Type", "Settings").putExtra("flag", "1"), false)
                        || showService(context, new Intent().setClassName(
                                "com.skyworth.setting", "com.skyworth.setting.service.HalfScreenService")
                                .putExtra("Key", "android.settings.PICTURE_SETTINGS"), false)
                        || openActivity(context, start,
                                main("com.tianci.setting/com.tianci.setting.activity.PictureSoundSetting"),
                                new Intent("android.settings.IMAGE_SETTINGS"),
                                // EUI's DisplayActivity may be private, and AOSP's brightness page
                                // crashes on some LeTV sets. Use its exported settings containing Picture.
                                main(LETV_SETTINGS),
                                main(LETV_OLD_SETTINGS),
                                explicit("com.pptv.intent.action.PICTUREAUDIO_ACTIVITY",
                                        "com.pptv.setting/com.pptv.setting.media.PictureAudioSettingActivity"));
            default:
                return false;
        }
    }

    private static boolean openSmartisanSettings(Context context, Consumer<Intent> start) {
        Intent settings = new Intent(Settings.ACTION_SETTINGS);
        ActivityInfo info = SystemSettings.systemActivity(context, settings);
        return info != null && smartisanSettingsClass(info.name)
                && SystemSettings.trySystemActivity(context,
                        settings.setComponent(new ComponentName(info.packageName, info.name)), start);
    }

    static boolean smartisanSettingsClass(String name) {
        return name != null && name.startsWith("com.smartisan.settings.");
    }

    private static boolean openNetwork(Context context, Consumer<Intent> start) {
        return sendSystemBroadcast(context, new Intent("com.letv.action.network").setPackage("com.stv.t2.globalsetting"))
                || showService(context, changhong("StatusBar_to_netset"), false)
                || showService(context, xgimi("Settings://com.xgimi.settings.net/wifi_misckey"), false)
                || SystemSettings.openNetworkCandidates(context, start, networkCandidates(context));
    }

    private static List<Intent> networkCandidates(Context context) {
        return networkCandidates(context, isEthernet(context),
                brokenMiTvEthernet(Build.DEVICE, Build.VERSION.INCREMENTAL, Build.VERSION.SDK_INT));
    }

    static List<Intent> networkCandidates(Context context, boolean ethernet, boolean brokenMiTvEthernet) {
        List<Intent> routes = new ArrayList<>();
        if (SystemSettings.systemActivity(context, main(FENGOS_SETTINGS)) != null)
            routes.add(new Intent(Settings.ACTION_WIFI_SETTINGS));
        routes.add(main(LETV_OLD_SETTINGS));
        routes.add(explicit("com.letv.setting.NETWORK",
                "com.stv.globalsetting/com.stv.globalsetting.activity.NetworkActivity"));
        routes.add(explicit("android.settings.NETWORK_SETTINGS", HISENSE_SETTINGS));
        if (ethernet) {
            if (!brokenMiTvEthernet) {
                routes.add(new Intent("com.xiaomi.mitv.settings.ETHERNET_SETTINGS")
                        .setPackage("com.xiaomi.mitv.settings"));
            }
            routes.add(main("com.skyworthdigital.settings/com.skyworthdigital.settings.activity.EthernetSettingActivity"));
        }
        routes.add(explicit("com.xiaomi.mitv.settings.WIFI_SETTINGS",
                "com.xiaomi.mitv.settings/com.xiaomi.mitv.settings.wifi.MitvWifiActivity"));
        routes.add(main("com.android.tv.settings/com.android.tv.settings.connectivity.NetworkActivity"));
        routes.add(new Intent(Settings.ACTION_WIFI_SETTINGS));
        routes.add(explicit("com.pptv.intent.action.WIFI_ACTIVITY",
                "com.pptv.setting/com.pptv.setting.wifi.WifiWorkActivity"));
        routes.add(new Intent(Intent.ACTION_VIEW, Uri.parse("Settings://com.xgimi.settings.net/wifi_misckey")));
        routes.add(new Intent(Intent.ACTION_VIEW, Uri.parse("tvsetting://com.huawei.homevision.settings/network")));
        routes.add(main("com.baofengtv.settings/com.baofengtv.settings.MainActivity"));
        routes.add(new Intent(Settings.ACTION_SETTINGS));
        routes.add(main("com.tcl.settings/com.tcl.settings.ui.MainActivity"));
        routes.add(new Intent("android.intent.action.WIFISETTING").setPackage("com.tcl.settings"));
        routes.add(main("com.tcl.settings/com.tcl.settings.MainActivity"));
        routes.add(main(WHALEY_SETTINGS));
        return routes;
    }

    static boolean brokenMiTvEthernet(String device, String incremental, int sdk) {
        // The activity is declared but the v2.0 settings APK on this build has no implementation.
        return sdk == 23 && "xmen".equalsIgnoreCase(device)
                && ("355".equals(incremental) || "8.3.27.355".equals(incremental));
    }

    @SuppressWarnings("deprecation")
    private static boolean isEthernet(Context context) {
        try {
            ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
            return network != null && network.isConnected() && network.getType() == ConnectivityManager.TYPE_ETHERNET;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean openInputPicker(Context context, Consumer<Intent> start, boolean tryLetvManager) {
        if (tryLetvManager && openLetvInputs(context, start, null)) return true;
        FirmwareInputRoutes firmware = new FirmwareInputRoutes(context);
        return firmware.openLetvActivities(start)
                || openBuiltInInputPicker(context, start)
                || firmware.openDiscoveredActivities(start)
                || firmware.openSourceInfo(start)
                || openActivity(context, start,
                        new Intent(Intent.ACTION_VIEW, Uri.parse("alliance://start_signal")),
                        explicit("com.konka.tvsettings.intent.action.RootActivity",
                                "com.konka.tvsettings/com.konka.tvsettings.RootActivity"))
                || firmware.openLetvBroadcasts()
                || (HaierYunOs.matches(context) && SystemSettings.trySystemActivity(context,
                        HaierYunOs.sourcePage(), start));
    }

    private static boolean openBuiltInInputPicker(Context context, Consumer<Intent> start) {
        if (showService(context, explicit("CH_MENU_SOURCE",
                "com.changhong.SourceMenu/com.changhong.source.SourceMenuService")
                .putExtra("MenuSource", "menuSource").putExtra("keyCode", 2001), false)
                || showService(context, xgimi("Settings://com.xgimi.settings.signalSource/hdmi_misckey"), false)
                || showService(context, explicit("com.hisense.tv.start_inputs",
                        "com.hisense.tv.inputs/com.hisense.tv.InputsUIService"), true)
                || openTclInputPicker(context)) {
            return true;
        }
        return openActivity(context, start,
                // Dangbei DBBOX5C firmware exposes no TvInputManager inputs and its documented
                // INPUTSOURCE_CHOOSER action has no registered activity. Etna's exported X1 picker is
                // the shared working entry on both the 2.2.0.1 and 3.3.0.8 firmwares.
                new Intent("com.dangbei.lerad.hdmi.browser.x1").setPackage("com.dangbei.lerad.etna.sample"),
                new Intent("com.dangbei.lerad.hdmi.browser").setPackage("com.dangbei.lerad.etna.sample"),
                new Intent("coocaa.intent.action.SOURCE_DIALOG"),
                new Intent("coocaa.intent.aigc.home.tvsource"))
                || sendSystemBroadcast(context, explicit("com.coocaa.action.SOURCE",
                        "com.tianci.movieplatform/com.ccos.cooui.homepage.receiver.LaunchSourceReceiver"))
                || openActivity(context, start,
                        new Intent("com.dangbei.action.INPUTSOURCE_CHOOSER_ACTIVITY").setPackage("com.huanglong.tvui"))
                || openActivity(context, start,
                        main(FirmwareInputRoutes.MSTAR_FOXCONN_PICKER))
                || sendSystemBroadcast(context, new Intent("com.android.sky.SendHotKey")
                        .putExtra("specialKey", KeyEvent.KEYCODE_TV_INPUT))
                || sendSystemBroadcast(context, explicit("baofengtv.action.SOURCE_SWITCH",
                        "com.baofengtv.sourceswitch/com.baofengtv.sourceswitch.receiver.TVEventReceiver"))
                || openActivity(context, start,
                        main("com.bftv.fui.biu/com.bftv.fui.biu.views.activity.FRowActivity"))
                || showService(context, explicit("coocaa.intent.action.SOURCE_SERVICE",
                        "com.tianci.movieplatform/com.coocaa.homepage.vast.service.HomeService")
                        .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TV_INPUT)), false)
                || openActivity(context, start,
                        main("com.cultraview.setting/com.cultraview.setting.SourceActivity"),
                        new Intent("com.cultraview.common.signalsource"),
                        main(FirmwareInputRoutes.MSTAR_SOURCE_LIST));
    }

    private static Intent letvInputIntent(String port) {
        Intent input = new Intent().setComponent(ComponentName.unflattenFromString(LETV_INPUTS))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        FirmwareInputRoutes.addLetvPort(port, input::putExtra);
        return input;
    }

    private static boolean canOpenLetvInputs(Context context, Intent input) {
        ActivityInfo info = SystemSettings.systemActivity(context, input);
        return info != null && info.exported && !context.getPackageName().equals(info.packageName);
    }

    static List<FirmwareInputRoutes.LetvSource> legacyLetvMenu(Context context) {
        return FirmwareInputRoutes.legacyLetvMenu(Build.VERSION.SDK_INT,
                () -> canOpenLetvInputs(context, letvInputIntent(null)));
    }

    static boolean openLetvInputs(Context context, Consumer<Intent> start, String port) {
        Intent input = letvInputIntent(port);
        // Check before touching the vendor framework; other TVs never execute this workaround.
        if (!canOpenLetvInputs(context, input)) return false;
        try { LetvDesktopTags.prime(Class.forName("letv.desktop.DesktopManager")); }
        catch (Throwable failure) {
            Log.w(TAG, "LeTV desktop tags unavailable; trying exported input activity", failure);
        }
        return SystemSettings.trySystemActivity(context, input, start);
    }

    static boolean sendSystemBroadcast(Context context, Intent target) {
        try {
            for (ResolveInfo resolved : context.getPackageManager().queryBroadcastReceivers(target, 0)) {
                android.content.pm.ActivityInfo info = resolved.activityInfo;
                if (SystemSettings.blockedBy(context, info, info == null ? null : info.permission, true) != null) continue;
                Intent checked = new Intent(target).setComponent(new ComponentName(info.packageName, info.name));
                DesktopGuard.allowIntent(context, checked);
                context.sendBroadcast(checked);
                Log.i(TAG, "Broadcast accepted " + checked.getAction() + " " + checked.getComponent());
                return true;
            }
        } catch (RuntimeException failure) {
            Log.w(TAG, "Broadcast launch failed " + target.getAction(), failure);
        }
        return false;
    }

    static boolean xiaomiSettingsPopup(Context context) {
        return sendSystemBroadcast(context, new Intent("com.xiaomi.intent.action.show.globalsetting")
                .setPackage("com.xiaomi.mitv.settings"));
    }

    static boolean openXgimiHdmi(Context context, String inputId, Consumer<Intent> start) {
        if (Build.VERSION.SDK_INT < 34 || inputId == null) return false;
        java.util.regex.Matcher port = java.util.regex.Pattern.compile(
                "^com\\.xgimi\\.tvinput/\\.inputservice\\.Hdmi([0-9])TvInputService/HW[0-9]+$").matcher(inputId);
        if (!port.matches()) return false;
        return SystemSettings.trySystemActivity(context, explicit("com.xgimi.action.hdmiPlayer",
                "com.xgimi.xhplayer/com.xgimi.xhplayer.InputActivity").putExtra("sw", "HDMI" + port.group(1)), start);
    }

    private static boolean openTclInputPicker(Context context) {
        try {
            if (context.getPackageManager().hasSystemFeature("com.tcl.software.systemui_custom_tv_source")
                    && showService(context, new Intent("com.tcl.tvstatusbar.action.SHOW_WINDOW")
                            .setPackage("com.android.systemui").putExtra("TvStatusBar_Type", "Source")
                            .putExtra("TvStatusBar_StartFrom", "input"), false)) return true;
        } catch (RuntimeException unavailable) {
            Log.d(TAG, "TCL SystemUI feature unavailable", unavailable);
        }
        return tryTclSourcePackages(pkg -> showService(context,
                new Intent("com.tcl.insrc.SHOW_WINDOW").setPackage(pkg), false));
    }

    static boolean tryTclSourcePackages(Predicate<String> start) {
        return start.test("com.tcl.settings") || start.test("com.tcl.tv");
    }

    static boolean openPassthrough(Context context, Intent target, Consumer<Intent> start) {
        try {
            for (ResolveInfo resolved : context.getPackageManager()
                    .queryIntentActivities(target, PackageManager.MATCH_DEFAULT_ONLY)) {
                if (!SystemSettings.isSystemComponent(resolved.activityInfo)) continue;
                ComponentName panel = new ComponentName(resolved.activityInfo.packageName, resolved.activityInfo.name);
                if (SystemSettings.trySystemActivity(context, new Intent(target).setComponent(panel), start)) return true;
            }
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "TV passthrough handlers unavailable", unavailable);
        }
        return false;
    }

    static boolean openDroidLogicHdmi(Context context, String inputId, Consumer<Intent> start) {
        Intent target = main("com.droidlogic.tvsource/com.droidlogic.tvsource.DroidLogicTv")
                .putExtra("id", inputId);
        return SystemSettings.trySystemActivity(context, target, start);
    }

    /** A tuner URI can also resolve to a file manager. Accept only a unique system package. */
    static Intent systemTuner(Context context, Uri channels) {
        Intent target = new Intent(Intent.ACTION_VIEW, channels);
        String systemPackage = null;
        try {
            for (ResolveInfo resolved : context.getPackageManager()
                    .queryIntentActivities(target, PackageManager.MATCH_DEFAULT_ONLY)) {
                ActivityInfo info = resolved.activityInfo;
                if (SystemSettings.blockedBy(context, info, info == null ? null : info.permission, true) != null) continue;
                if (systemPackage != null && !systemPackage.equals(info.packageName)) return null;
                systemPackage = info.packageName;
            }
        } catch (RuntimeException unavailable) {
            return null;
        }
        return systemPackage == null ? null : target.setPackage(systemPackage);
    }

    static Integer xiaomiDroidLogicSource(Context context, String inputId, CharSequence label) {
        return InputSources.xiaomiHdmiSource(inputId, label, port -> {
            if (SystemSettings.systemActivity(context, explicit(XIAOMI_INPUT_ACTION, XIAOMI_INPUT_PLAYER)) == null) {
                return null;
            }
            return xiaomiHdmiOrder("hdmi" + port + "_order");
        });
    }

    static String xiaomiHdmiOrder(String key) {
        try {
            Class<?> configuration = Class.forName("mitv.common.ConfigurationManager");
            Object manager = configuration.getMethod("getInstance").invoke(null);
            if (manager == null) return null;
            Object order = configuration.getMethod("queryTvConfigByKey", String.class).invoke(manager, key);
            return order instanceof String ? (String) order : null;
        } catch (Exception | LinkageError unavailable) {
            return null;
        }
    }

    static boolean openXiaomiHdmi(Context context, int source, Consumer<Intent> start) {
        return SystemSettings.trySystemActivity(context,
                explicit(XIAOMI_INPUT_ACTION, XIAOMI_INPUT_PLAYER).putExtra("input", source), start);
    }

    private static boolean openActivity(Context context, Consumer<Intent> start, Intent... targets) {
        for (Intent target : targets) {
            if (SystemSettings.trySystemActivity(context, target, start)) return true;
        }
        return false;
    }

    static boolean showService(Context context, Intent target, boolean foreground) {
        try {
            PackageManager pm = context.getPackageManager();
            ComponentName component = target.getComponent();
            ServiceInfo info;
            if (component != null) {
                info = pm.getServiceInfo(component, 0);
            } else {
                ResolveInfo resolved = pm.resolveService(target, 0);
                info = resolved == null ? null : resolved.serviceInfo;
            }
            String reason = SystemSettings.blockedBy(context, info, info == null ? null : info.permission, true);
            if (reason != null) {
                Log.d(TAG, "Skipped service " + target.getAction() + " " + component + ": " + reason);
                return false;
            }
            Intent service = new Intent(target).setComponent(new ComponentName(info.packageName, info.name));
            ComponentName accepted = foreground && Build.VERSION.SDK_INT >= 26
                    ? context.startForegroundService(service) : context.startService(service);
            if (accepted != null) Log.i(TAG, "Service accepted " + service.getAction() + " " + accepted);
            return accepted != null;
        } catch (PackageManager.NameNotFoundException missing) {
            Log.d(TAG, "Service missing " + target.getComponent());
            return false;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Service launch failed for " + target.getAction() + " " + target.getComponent(), failure);
            return false;
        }
    }

    private static Intent changhong(String page) {
        Intent intent = explicit("Changhong.EasySetting", CHANGHONG_SETTINGS);
        return page == null ? intent : intent.putExtra(page, true);
    }

    private static Intent xgimi(String page) {
        return explicit("com.xgimi.settings.SETTINGS", XGIMI_SETTINGS).putExtra("data", page)
                .putExtra("packageName", "com.xgimi.misckey").putExtra("unlocked", false);
    }

    static Intent main(String component) {
        return explicit(Intent.ACTION_MAIN, component);
    }

    private static Intent explicit(String action, String component) {
        return new Intent(action).setComponent(ComponentName.unflattenFromString(component));
    }
}
