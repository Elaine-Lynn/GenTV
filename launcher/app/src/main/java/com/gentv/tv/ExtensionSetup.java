package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Whether a Gen extension actually shows its content on Home. That takes two things besides installing it: the
 * owner's consent (HomeContentRegistry) and an icon in Home's first row, the only row whose focus asks for content.
 * Home records which tiles its first row holds each time it lays them out, so Gen Extensions can say which step is
 * still missing instead of calling an app "active" that never shows anything.
 */
final class ExtensionSetup {
    static final String PREFS = "home-first-row";
    private static final String KEYS = "keys";

    private ExtensionSetup() {}

    /** Steps an installed extension still needs: consent, a first-row place, or both. */
    static int stepsLeft(boolean allowed, boolean onFirstRow) {
        return (allowed ? 0 : 1) + (onFirstRow ? 0 : 1);
    }

    static boolean active(boolean installed, boolean allowed, boolean onFirstRow) {
        return installed && stepsLeft(allowed, onFirstRow) == 0;
    }

    /** The first row of these tiles in Home order: every tile on a single-row Home, else the first {@code columns}. */
    static List<String> firstRow(List<String> tiles, int columns, boolean singleRow) {
        int n = singleRow ? tiles.size() : Math.min(Math.max(columns, 0), tiles.size());
        List<String> row = new ArrayList<>(n);
        for (int i = 0; i < n; i++) if (tiles.get(i) != null) row.add(tiles.get(i));
        return row;
    }

    static String encode(List<String> keys) {
        StringBuilder value = new StringBuilder();
        for (String key : keys) {
            if (value.length() > 0) value.append('\n');
            value.append(key);
        }
        return value.toString();
    }

    static List<String> decode(String value) {
        return value == null || value.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(value.split("\n")));
    }

    /** Saves the first row Home just laid out; unchanged rows are not written again. */
    static void record(Context context, List<String> keys) {
        SharedPreferences prefs = prefs(context);
        String value = encode(keys);
        if (!value.equals(prefs.getString(KEYS, null))) prefs.edit().putString(KEYS, value).apply();
    }

    static boolean onFirstRow(Context context, String key) {
        return key != null && firstRowKeys(context).contains(key);
    }

    static List<String> firstRowKeys(Context context) {
        return decode(prefs(context).getString(KEYS, ""));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
