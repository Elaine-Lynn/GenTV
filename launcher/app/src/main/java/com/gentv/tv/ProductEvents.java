package com.gentv.tv;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Product events for Umeng: fixed event ids and fixed enum values only. App names, typed text, addresses and raw
 * error messages never go in; numbers are counts, sizes or durations. The catalogue is in docs/analytics-events.md.
 */
final class ProductEvents {
    private static final String TAG = "GenTV/Events";
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private static final Pattern VALUE = Pattern.compile("[a-z0-9][a-z0-9_.]{0,47}");

    private ProductEvents() { }

    /** {@code pairs}: key, value, key, value… Values are enum strings, ints or longs; anything else drops the event. */
    static void send(Context context, String id, Object... pairs) {
        Map<String, Object> attributes = attributes(id, pairs);
        if (attributes == null) {
            Log.w(TAG, "Dropped malformed event " + id);
            return;
        }
        UmengMetrics.event(context, id, attributes);
    }

    /** The validated attribute map, or null when the id, a key or a value is outside the fixed vocabulary shape. */
    static Map<String, Object> attributes(String id, Object... pairs) {
        if (id == null || !ID.matcher(id).matches() || pairs.length % 2 != 0) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            Object key = pairs[i], value = pairs[i + 1];
            if (!(key instanceof String) || !ID.matcher((String) key).matches() || out.containsKey(key)) return null;
            if (value instanceof String) {
                if (!VALUE.matcher((String) value).matches()) return null;
            } else if (value instanceof Integer || value instanceof Long) {
                if (((Number) value).longValue() < 0) return null;
            } else return null;
            out.put((String) key, value);
        }
        return out;
    }

    /**
     * The TV's brand and model, for events about what its firmware lacks: "dangbei.dbb3_pro". Not the manufacturer:
     * boxes often name the chip platform there (Droidlogic).
     */
    static String model() { return model(Build.BRAND, Build.MODEL); }

    static String model(String brand, String model) {
        return CrashRecorder.token((brand == null ? "" : brand) + "." + (model == null ? "" : model));
    }

    /** Size in whole MiB, for byte counts. */
    static long mib(long bytes) { return Math.max(0, bytes) / (1024 * 1024); }

    /** Coarse failure reason from an exception, without its message. */
    static String reason(Throwable error) {
        if (error == null) return "other";
        if (error instanceof java.net.SocketTimeoutException) return "timeout";
        if (error instanceof java.net.UnknownHostException || error instanceof java.net.ConnectException
                || error instanceof javax.net.ssl.SSLException) return "network";
        if (error instanceof SecurityException) return "permission";
        if (error instanceof InterruptedException || error instanceof java.io.InterruptedIOException) return "cancelled";
        if (error instanceof java.io.IOException) return "io";
        return "other";
    }
}
