package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import java.util.function.Consumer;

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
    private static final String SKYWORTH_SETTINGS =
            "com.skyworthdigital.settings/com.skyworthdigital.settings.activity.MainActivity";
    private static final String CHANGHONG_SETTINGS = "com.changhong.easysetting/com.changhong.easysetting.MainService";
    private static final String XGIMI_SETTINGS = "com.android.newsettings/com.xgimi.newsettings.SettingService";

    private DeviceNativeRoutes() {}

    static boolean openSettings(Context context, String action, Consumer<Intent> start) {
        switch (action) {
            case Settings.ACTION_SETTINGS:
                return showService(context, changhong(null), false)
                        || showService(context, xgimi("Settings://com.xgimi.misckey.main/mainPage"), false)
                        || showService(context, explicit("com.konka.settings.action.SETTING_MAIN_VIEW",
                                "com.konka.tvsettings/com.konka.service.SettingService"), false)
                        || openActivity(context, start,
                                main(FENGOS_SETTINGS),
                                main("com.haier.tv.menusetting/com.haier.tv.menusetting.RootActivity"),
                                explicit(Settings.ACTION_SETTINGS, HISENSE_SETTINGS),
                                main(LETV_SETTINGS),
                                main(SKYWORTH_SETTINGS),
                                main("com.konka.tvsettings/com.konka.settingcenter.settings.view.MainSettingsActivity"),
                                main("com.konka.systemsetting/com.konka.systemsetting.MainActivity"),
                                main("com.baofengtv.settings/com.baofengtv.settings.MainActivity"),
                                main("com.android.settings/com.asu.settings.TvMainActivity"),
                                main("com.tcl.settings/com.tcl.settings.MainActivity"),
                                main("com.pptv.setting/com.pptv.setting.root.SettingsActivity"),
                                main("com.amazon.tv.launcher/com.amazon.tv.launcher.ui.MainSettingsActivity")
                                        .addCategory("android.intent.category.LEANBACK_SETTINGS"));
            case Settings.ACTION_WIFI_SETTINGS:
                return openNetwork(context, start);
            case Settings.ACTION_DISPLAY_SETTINGS:
                return showService(context, changhong("StatusBar_to_videoset"), false)
                        || SystemSettings.trySystemActivity(context,
                                explicit(action, "com.tcl.settings/com.tcl.settings.PictureActivity"), start)
                        || showService(context, new Intent("com.tcl.settings.SHOW_WINDOW")
                                .setPackage("com.tcl.settings").putExtra("Type", "Settings").putExtra("flag", "1"), false)
                        || showService(context, new Intent().setClassName(
                                "com.skyworth.setting", "com.skyworth.setting.service.HalfScreenService")
                                .putExtra("Key", "android.settings.PICTURE_SETTINGS"), false)
                        || openActivity(context, start,
                                main("com.tianci.setting/com.tianci.setting.activity.PictureSoundSetting"),
                                new Intent("android.settings.IMAGE_SETTINGS").setPackage("com.android.tv.settings"),
                                explicit("com.pptv.intent.action.PICTUREAUDIO_ACTIVITY",
                                        "com.pptv.setting/com.pptv.setting.media.PictureAudioSettingActivity"));
            default:
                return false;
        }
    }

    private static boolean openNetwork(Context context, Consumer<Intent> start) {
        if (isEthernet(context) && openActivity(context, start,
                new Intent("com.xiaomi.mitv.settings.ETHERNET_SETTINGS").setPackage("com.xiaomi.mitv.settings"),
                main("com.skyworthdigital.settings/com.skyworthdigital.settings.activity.EthernetSettingActivity"))) {
            return true;
        }
        return showService(context, changhong("StatusBar_to_netset"), false)
                || showService(context, xgimi("Settings://com.xgimi.settings.net/wifi_misckey"), false)
                || openActivity(context, start,
                        new Intent(Settings.ACTION_WIFI_SETTINGS).setPackage("cn.formovie.fengos.settings"),
                        explicit("com.letv.setting.NETWORK",
                                "com.stv.globalsetting/com.stv.globalsetting.activity.NetworkActivity"),
                        explicit("android.settings.NETWORK_SETTINGS", HISENSE_SETTINGS),
                        main("com.android.tv.settings/com.android.tv.settings.connectivity.NetworkActivity"),
                        new Intent("android.intent.action.WIFISETTING").setPackage("com.tcl.settings"),
                        explicit("com.pptv.intent.action.WIFI_ACTIVITY",
                                "com.pptv.setting/com.pptv.setting.wifi.WifiWorkActivity"),
                        explicit("com.xiaomi.mitv.settings.WIFI_SETTINGS",
                                "com.xiaomi.mitv.settings/com.xiaomi.mitv.settings.wifi.MitvWifiActivity"));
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

    static boolean openInputPicker(Context context, Consumer<Intent> start) {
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
                new Intent("coocaa.intent.aigc.home.tvsource"),
                new Intent("com.dangbei.action.INPUTSOURCE_CHOOSER_ACTIVITY").setPackage("com.huanglong.tvui"),
                main("com.cultraview.setting/com.cultraview.setting.SourceActivity"),
                main("com.mstar.tvsetting/com.foxconn.etvg.inputsource.FxcInputSourceActitvity"),
                main("com.mstar.tvsetting/com.mstar.tvsetting.hotkey.InputSourceListViewActivity"),
                new Intent(Intent.ACTION_VIEW, Uri.parse("alliance://start_signal")));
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
        return showService(context, new Intent("com.tcl.insrc.SHOW_WINDOW").setPackage("com.tcl.settings"), false);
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

    private static Intent main(String component) {
        return explicit(Intent.ACTION_MAIN, component);
    }

    private static Intent explicit(String action, String component) {
        return new Intent(action).setComponent(ComponentName.unflattenFromString(component));
    }
}
