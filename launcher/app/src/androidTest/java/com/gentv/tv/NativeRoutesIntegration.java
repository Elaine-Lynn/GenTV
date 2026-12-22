package com.gentv.tv;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Real Android resolution and safety gates, without opening vendor hardware panels. */
public final class NativeRoutesIntegration extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context ctx = getTargetContext();
            check(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"), "Emulator only");
            Intent missing = new Intent().setComponent(new ComponentName("com.stv.signalsourcemanager",
                    "com.stv.signalsourcemanager.MainActivity"));
            check(SystemSettings.systemActivity(ctx, missing) == null, "absent LeTV input app cannot be selected");
            List<Intent> accepted = new ArrayList<>();
            check(!SystemSettings.trySystemActivity(ctx, missing, accepted::add), "missing explicit activity rejected");
            check(accepted.isEmpty(), "missing route never dispatched");
            ActivityInfo info = new ActivityInfo();
            info.name = "firmware.Panel"; info.packageName = "firmware"; info.enabled = true; info.exported = true;
            info.applicationInfo = new ApplicationInfo(); info.applicationInfo.enabled = true;
            info.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM;
            check(SystemSettings.blockedBy(ctx, info, null, true) == null, "system panel allowed");
            info.exported = false;
            check(SystemSettings.blockedBy(ctx, info, null, true) != null, "private display page rejected");
            info.exported = true; info.applicationInfo.flags = 0;
            check(SystemSettings.blockedBy(ctx, info, null, true) != null, "third-party panel rejected");
            info.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM;
            check(SystemSettings.blockedBy(ctx, info, "com.gentv.test.UNGRANTED", true) != null, "permission enforced");
            checkDeviceRoutes(ctx);
            checkLegacyXiaomiIntents();

            Intent settings = new Intent(Settings.ACTION_SETTINGS), network = new Intent(Settings.ACTION_WIFI_SETTINGS);
            ActivityInfo settingsInfo = SystemSettings.systemActivity(ctx, settings);
            ActivityInfo networkInfo = SystemSettings.systemActivity(ctx, network);
            check(settingsInfo != null && networkInfo != null, "two system fixture pages present");
            check(!settingsInfo.name.equals(networkInfo.name), "fixture pages distinct");
            Throwable[] failure = new Throwable[1];
            runOnMainSync(() -> {
                try {
                    List<Intent> attempts = new ArrayList<>();
                    boolean opened = SystemSettings.openNetworkCandidates(ctx, target -> {
                        attempts.add(target);
                        if (attempts.size() == 1) throw new IllegalStateException("simulated OEM launch rejection");
                        accepted.add(target);
                    }, Arrays.asList(missing, settings, new Intent(settings), network));
                    check(opened && attempts.size() == 2, "missing and duplicate pages skipped; rejected launch falls back");
                    check(accepted.size() == 1 && accepted.get(0).getComponent().getClassName().equals(networkInfo.name),
                            "fallback pinned to checked network activity");
                    check(!SystemSettings.onResume(ctx), "no repeated fallback after queue exhausted");
                    check(!DeviceNativeRoutes.sendSystemBroadcast(ctx, new Intent("com.letv.action.source")
                            .setPackage("com.stv.t2.globalsetting")), "absent EUI receiver does not report success");
                } catch (Throwable error) { failure[0] = error; }
            });
            if (failure[0] != null) throw new AssertionError(failure[0]);
            result.putString("result", "PASS native route resolution, permission gates, deduplication and fallback");
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("error", error.toString()); finish(0, result);
        }
    }

    private static void checkDeviceRoutes(Context ctx) {
        String ethernet = "com.xiaomi.mitv.settings.ETHERNET_SETTINGS";
        String wifi = "com.xiaomi.mitv.settings.WIFI_SETTINGS";
        List<Intent> normal = DeviceNativeRoutes.networkCandidates(ctx, true, false);
        List<Intent> affected = DeviceNativeRoutes.networkCandidates(ctx, true, true);
        check(positionOf(normal, ethernet) >= 0 && positionOf(normal, ethernet) < positionOf(normal, wifi),
                "working wired firmware retains Ethernet priority");
        check(positionOf(affected, ethernet) < 0 && positionOf(affected, wifi) >= 0,
                "affected wired firmware can reach Xiaomi Wi-Fi without opening the broken page");
        check(positionOf(DeviceNativeRoutes.networkCandidates(ctx, false, false), ethernet) < 0,
                "Wi-Fi connections never try the wired Activity");

        Intent settings = HaierYunOs.settingsPanel();
        check("com.haier.tv.menusetting.ui.SettingsService".equals(settings.getComponent().getClassName())
                && "com.haier.settings.intent.action.SettingsService".equals(settings.getAction())
                && settings.getIntExtra("command", -1) == 0, "Haier settings overlay command");
        ServiceInfo haier = new ServiceInfo();
        haier.name = settings.getComponent().getClassName();
        haier.packageName = settings.getComponent().getPackageName();
        haier.enabled = true;
        haier.exported = true;
        haier.applicationInfo = new ApplicationInfo();
        haier.applicationInfo.enabled = true;
        haier.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM;
        check(SystemSettings.blockedBy(ctx, haier, "com.gentv.test.UNGRANTED", true) != null,
                "signature-protected Haier service is rejected");
        haier.exported = false;
        check(SystemSettings.blockedBy(ctx, haier, null, true) != null, "private Haier service is rejected");

        Intent source = HaierYunOs.sourcePage();
        Intent hdmi = HaierYunOs.hdmi("com.droidlogic.tvinput/.services.HdmiInputService/HW6");
        check(source.getComponent().equals(hdmi.getComponent()), "source page and HDMI use the same player");
        check((source.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TASK) == 0, "source page keeps its task");
        check((hdmi.getFlags() & (Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK))
                == (Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK), "HDMI starts a fresh task");
        check(hdmi.getIntExtra("sourceid", -1) == 6 && hdmi.getIntExtra("isNewSource", 0) == 1, "HDMI integer extras");
    }

    private static void checkLegacyXiaomiIntents() {
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP;
        List<LegacyXiaomiInputs.Source> sources = LegacyXiaomiInputs.menu(true, port -> null, () -> true);
        int[] numbers = {23, 24, 25, 2, 1};
        for (int index = 0; index < numbers.length; index++) {
            Intent intent = sources.get(index).intent();
            check("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY".equals(intent.getAction()), "Xiaomi source action");
            check(("com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.ExternalSourceActivity")
                    .equals(intent.getComponent().flattenToString()), "Xiaomi external source component");
            check(intent.getIntExtra("input", -1) == numbers[index], "Xiaomi source integer extra");
            check(intent.getFlags() == flags, "Xiaomi flags for repeated source switching");
        }
        Intent digital = sources.get(numbers.length).intent();
        check("com.xiaomi.mitv.tvplayer.DTMB_PLAY".equals(digital.getAction())
                && "com.xiaomi.mitv.tvplayer.dtmb.DTMBActivity".equals(digital.getComponent().getClassName())
                && digital.getFlags() == flags && !digital.hasExtra("input"), "Xiaomi DTMB separate route");
    }

    private static int positionOf(List<Intent> pages, String action) {
        for (int i = 0; i < pages.size(); i++) {
            if (action.equals(pages.get(i).getAction())) return i;
        }
        return -1;
    }
}
