package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.media.tv.TvInputManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HDMI inputs on Philips/Tencent HiSilicon TV firmware, based on Aerial TV's
 * HisiliconTpvSources (MIT, copyright 2026 pengchujin).
 */
final class PhilipsHdmiSources {
    private static final File RX_STATUS = new File("/proc/hisi/msp/hdmirx");
    private static final String RECEIVER = "com.ktcp.launcher/com.ktcp.launcher.receiver.SignalSourceReceiver";
    private static final Pattern CONTROLLER = Pattern.compile("\\bCtrl\\s+([0-9]+\\.[0-9]+)\\b");
    private static final Pattern PORT = Pattern.compile("\\bport([01])\\s*:\\s*(On|Off)\\b");
    private static final int PORT_COUNT = 3;

    private PhilipsHdmiSources() {}

    private static boolean supported(Context context) {
        // The Tencent launcher also runs on Amlogic boxes with no HDMI inputs.
        try {
            if (!RX_STATUS.exists()) return false;
            ActivityInfo info = context.getPackageManager().getReceiverInfo(ComponentName.unflattenFromString(RECEIVER), 0);
            return SystemSettings.blockedBy(context, info, info.permission, true) == null;
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return false;
        }
    }

    /** States for HDMI 1 through 3, or an empty array on other firmware. */
    static int[] states(Context context) {
        if (!supported(context)) return new int[0];
        try (BufferedReader reader = new BufferedReader(new FileReader(RX_STATUS))) {
            return readStates(reader);
        } catch (IOException | SecurityException unavailable) {
            // Switching can still work if the file exists but the firmware restricts its contents.
            return unknownStates();
        }
    }

    static boolean open(Context context, int port) {
        if (port < 1 || port > PORT_COUNT || !supported(context)) return false;
        return DeviceNativeRoutes.sendSystemBroadcast(context,
                new Intent("com.tencent.changeSignal").setComponent(ComponentName.unflattenFromString(RECEIVER))
                        .putExtra("signal", "HDMI" + port));
    }

    static int[] readStates(BufferedReader reader) throws IOException {
        int[] states = unknownStates();
        String controller = "";
        String line;
        while ((line = reader.readLine()) != null) {
            Matcher header = CONTROLLER.matcher(line);
            if (header.find()) controller = header.group(1);
            int status = line.indexOf("OffLineDetStatus:");
            if (status < 0) continue;
            Matcher ports = PORT.matcher(line.substring(status));
            while (ports.find()) {
                int offset = Integer.parseInt(ports.group(1));
                int index;
                if ("1.4".equals(controller)) index = offset;
                else if ("2.0".equals(controller) && offset == 0) index = 2;
                else continue;
                states[index] = "On".equals(ports.group(2))
                        ? TvInputManager.INPUT_STATE_CONNECTED : TvInputManager.INPUT_STATE_DISCONNECTED;
            }
        }
        return states;
    }

    private static int[] unknownStates() {
        return new int[] {-1, -1, -1};
    }
}
