package com.gentv.tv;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntFunction;

/** Direct input switching for Xiaomi TVs from before TvInputManager. */
final class LegacyXiaomiInputs {
    static final String INPUT_EXTRA = "input";
    static final int FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP;

    // MiTV2-49 source IDs and DTMB entry are documented by Aerial TV #1094 (MIT, pengchujin).
    private static final Source DIGITAL_TV = new Source(R.string.source_digital_tv, null,
            "com.xiaomi.mitv.tvplayer.DTMB_PLAY",
            "com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.dtmb.DTMBActivity", null);
    private static final Source ANALOG_TV = external(R.string.source_analog_tv, null, 1);

    static final class Source {
        final int labelRes;
        final String label;
        final String action;
        final String component;
        final Integer input;

        Source(int labelRes, String label, String action, String component, Integer input) {
            this.labelRes = labelRes;
            this.label = label;
            this.action = action;
            this.component = component;
            this.input = input;
        }

        Intent intent() {
            Intent target = new Intent(action).setComponent(ComponentName.unflattenFromString(component)).addFlags(FLAGS);
            return input == null ? target : target.putExtra(INPUT_EXTRA, input.intValue());
        }
    }

    static boolean available(Context context) {
        return available(Build.VERSION.SDK_INT,
                () -> isTelevision(Build.MANUFACTURER, Build.BRAND, Build.MODEL,
                        Build.DEVICE, Build.PRODUCT, characteristics()),
                () -> SystemSettings.systemActivity(context, ANALOG_TV.intent()) != null);
    }

    static boolean available(int sdk, BooleanSupplier television, BooleanSupplier player) {
        return sdk >= Build.VERSION_CODES.JELLY_BEAN_MR1 && sdk < Build.VERSION_CODES.LOLLIPOP
                && television.getAsBoolean() && player.getAsBoolean();
    }

    static boolean isTelevision(String manufacturer, String brand, String model, String device,
                                String product, String characteristics) {
        boolean tvModel = false;
        for (String identity : new String[]{model, device, product, characteristics}) {
            String name = normalize(identity);
            if (name.contains("box") || name.contains("stb") || name.contains("mbx") || name.contains("stick")) {
                return false;
            }
            tvModel |= name.startsWith("mitv") || name.startsWith("xiaomitv") || name.startsWith("redmitv");
        }
        if (tvModel) return true;
        if (!"xiaomi".equals(normalize(manufacturer)) && !"xiaomi".equals(normalize(brand))) return false;
        for (String trait : normalize(characteristics).split(",")) {
            if ("tv".equals(trait) || "television".equals(trait)) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace(" ", "").replace("-", "").replace("_", "");
    }

    private static String characteristics() {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                    .invoke(null, "ro.build.characteristics");
        } catch (Exception | LinkageError unavailable) {
            return "";
        }
    }

    static List<Source> menu(Context context) {
        return menu(available(context), port -> {
            ContentResolver settings = context.getContentResolver();
            return firstValidHdmiOrder("hdmi" + port + "_order", DeviceNativeRoutes::xiaomiHdmiOrder,
                    key -> Settings.System.getString(settings, key),
                    key -> Settings.Global.getString(settings, key),
                    key -> Settings.Secure.getString(settings, key));
        }, () -> SystemSettings.systemActivity(context, DIGITAL_TV.intent()) != null);
    }

    @SafeVarargs
    static Integer firstValidHdmiOrder(String key, Function<String, String>... readers) {
        for (Function<String, String> read : readers) {
            try {
                Integer order = InputSources.parseXiaomiHdmiOrder(read.apply(key));
                if (order != null) return order;
            } catch (RuntimeException unavailable) {
                // A settings provider can reject a read on vendor firmware.
            }
        }
        return null;
    }

    static List<Source> menu(boolean available, IntFunction<Integer> hdmiOrder, BooleanSupplier digitalTv) {
        if (!available) return Collections.emptyList();
        List<Source> sources = new ArrayList<>(6);
        for (int port = 1; port <= 3; port++) {
            Integer input = hdmiOrder.apply(port);
            sources.add(external(0, "HDMI " + port, input == null ? 22 + port : input));
        }
        sources.add(external(0, "AV", 2));
        sources.add(ANALOG_TV);
        if (digitalTv.getAsBoolean()) sources.add(DIGITAL_TV);
        return sources;
    }

    private static Source external(int labelRes, String label, int input) {
        return new Source(labelRes, label, DeviceNativeRoutes.XIAOMI_INPUT_ACTION,
                DeviceNativeRoutes.XIAOMI_INPUT_PLAYER, input);
    }
}
