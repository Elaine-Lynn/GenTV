package com.gentv.tv;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Reads framework inputs behind the API 21 boundary. */
@RequiresApi(21)
final class ModernInputs {
    final List<InputShelfSnapshot.Port> ports = new ArrayList<>();
    String tunerId;

    static ModernInputs scan(Context context, List<String> mappings, String liveTvInputId) {
        ModernInputs result = new ModernInputs();
        TvInputManager manager;
        List<TvInputInfo> inputs;
        try {
            manager = (TvInputManager) context.getSystemService(Context.TV_INPUT_SERVICE);
            if (manager == null) return result;
            inputs = manager.getTvInputList();
        } catch (RuntimeException noBackend) {
            // Android 5–8 can return a manager with no TV input service behind it.
            return result;
        }
        if (inputs == null) return result;

        boolean anyTuner = liveTvInputId.isEmpty() || TvContract.Channels.CONTENT_URI.toString().equals(liveTvInputId);
        for (TvInputInfo info : inputs) {
            String id = info.getId();
            if (info.getType() == TvInputInfo.TYPE_TUNER
                    && (info.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (anyTuner || liveTvInputId.equals(id))
                    && prefersTuner(id, result.tunerId)) {
                result.tunerId = id;
            }
            if (!info.isPassthroughInput()) continue;
            try {
                boolean hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
                CharSequence label = info.loadLabel(context);
                if (hdmi && id.startsWith("com.droidlogic.tvinput/")) {
                    Integer mapped = DeviceNativeRoutes.xiaomiDroidLogicSource(context, id, label);
                    if (mapped != null) label = InputSources.xiaomiHdmiLabel(mapped);
                }
                CharSequence custom = Build.VERSION.SDK_INT >= 24 ? info.loadCustomLabel(context) : null;
                boolean hidden = (Build.VERSION.SDK_INT >= 24 && info.isHidden(context))
                        || InputSources.hiddenByFirmware(Build.MODEL, id)
                        || Integer.valueOf(-1).equals(InputSources.mapped(mappings, id));
                result.ports.add(new InputShelfSnapshot.Port(id, info.getParentId(),
                        label == null ? null : label.toString(), custom == null ? null : custom.toString(),
                        hdmi ? InputShelfSnapshot.Kind.HDMI : InputShelfSnapshot.Kind.AV, state(manager, id), hidden));
            } catch (RuntimeException unavailable) {
                // A port can disappear between listing and loading its metadata during hotplug.
            }
        }
        return result;
    }

    private static int state(TvInputManager manager, String id) {
        try {
            return manager.getInputState(id);
        } catch (RuntimeException unavailable) {
            return -1;
        }
    }

    /** Keep hardware and digital tuners ahead of software and analog, respectively. */
    private static boolean prefersTuner(String candidate, String current) {
        if (current == null) return true;
        boolean hardware = candidate.matches(".*/HW\\d+$");
        boolean currentHardware = current.matches(".*/HW\\d+$");
        if (hardware != currentHardware) return hardware;
        boolean analog = candidate.toLowerCase(Locale.ROOT).contains("analog");
        boolean currentAnalog = current.toLowerCase(Locale.ROOT).contains("analog");
        if (analog != currentAnalog) return !analog;
        return candidate.compareTo(current) < 0;
    }
}
