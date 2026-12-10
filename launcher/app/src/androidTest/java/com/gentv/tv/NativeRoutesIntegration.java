package com.gentv.tv;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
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
}
