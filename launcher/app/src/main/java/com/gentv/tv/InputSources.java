package com.gentv.tv;

import java.util.List;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vendor source numbers for passthrough inputs, such as Xiaomi's EXTSRC_PLAY route. */
final class InputSources {
    private static final Pattern DROIDLOGIC_PORT = Pattern.compile("com\\.droidlogic\\.tvinput/[^/]+/HW[0-9]+");
    private static final Pattern HDMI_LABEL = Pattern.compile("\\bHDMI\\s*([1-3])\\b", Pattern.CASE_INSENSITIVE);

    private InputSources() {
    }

    static Integer droidLogicPort(String inputId) {
        if (inputId == null || !DROIDLOGIC_PORT.matcher(inputId).matches()) return null;
        try {
            return Integer.valueOf(inputId.substring(inputId.lastIndexOf('/') + 3));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    /** Returns the mapped source, -1 for a hidden input, or null when the input is not mapped. */
    static Integer mapped(List<String> mappings, String inputId) {
        if (inputId == null || mappings == null) return null;
        String input = inputId.substring(inputId.lastIndexOf('/') + 1);
        for (String mapping : mappings) {
            if (mapping == null) continue;
            int equals = mapping.indexOf('=');
            if (equals <= 0 || !mapping.substring(0, equals).trim().equals(input)) continue;
            String value = mapping.substring(equals + 1).trim();
            if (value.equals("-")) return -1;
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** Xiaomi's firmware maps the framework HDMI label to the physical port's player source. */
    static Integer xiaomiHdmiSource(String inputId, CharSequence label, IntFunction<String> order) {
        if (inputId == null || label == null || !DROIDLOGIC_PORT.matcher(inputId).matches()) return null;
        Matcher port = HDMI_LABEL.matcher(label);
        if (!port.find()) return null;
        return parseXiaomiHdmiOrder(order.apply(Integer.parseInt(port.group(1))));
    }

    static Integer parseXiaomiHdmiOrder(String source) {
        if (source == null) return null;
        switch (source.trim()) {
            case "23": return 23;
            case "24": return 24;
            case "25": return 25;
            default: return null;
        }
    }

    static String xiaomiHdmiLabel(int source) {
        return "HDMI " + (source - 22);
    }

    static boolean inputButtonVisible(boolean compact, boolean any, boolean connected, boolean legacyPicker) {
        return legacyPicker || (compact ? connected : any);
    }

    static boolean isOppoM632(String model) {
        return "OPPOCNM632".equalsIgnoreCase(model);
    }

    static boolean hiddenByFirmware(String model, String inputId) {
        return isOppoM632(model) && inputId != null && inputId.startsWith("com.mediatek.tvinput/")
                && (inputId.endsWith("/HW3") || inputId.endsWith("/HW4"));
    }
}
