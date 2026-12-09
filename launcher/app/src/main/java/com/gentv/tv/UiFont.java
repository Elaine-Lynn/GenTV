package com.gentv.tv;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.util.Log;
import android.util.TypedValue;

import java.util.HashMap;
import java.util.Map;

/**
 * The typeface behind one of the font_* strings in res/values/fonts.xml, for views built in code. The string
 * names a system family on Android 4.x and in Vietnamese (#833), and can point at a bundled font elsewhere.
 *
 * Each typeface is built once per process. A bundled font that fails to load falls back to the system family of
 * the same weight instead of throwing: ResourcesCompat.getFont throws Resources.NotFoundException when it gets
 * no typeface, which crashed Home in a loop on some TVs (app_crash at UiFont.get, December 2026).
 */
final class UiFont {
    private static final String TAG = "GenTV/UiFont";
    private static final Map<String, Typeface> CACHE = new HashMap<>();

    private UiFont() {}

    static Typeface get(Context context, int fontString) {
        Resources res = context.getResources();
        TypedValue value = new TypedValue();
        String name;
        int fontId;
        try {
            res.getValue(fontString, value, true);
            name = value.string == null ? fallbackFamily(fontString) : value.string.toString();
            fontId = value.resourceId;
        } catch (RuntimeException error) {
            Log.w(TAG, "Font string " + fontString + " unreadable", error);
            return Typeface.create(fallbackFamily(fontString), Typeface.NORMAL);
        }
        // Different font roles can resolve to the same file but still need different fallback weights.
        String key = fontString + ":" + name;
        synchronized (CACHE) {
            Typeface cached = CACHE.get(key);
            if (cached != null) return cached;
        }
        Typeface typeface = load(context, name, fontId, fontString);
        synchronized (CACHE) {
            Typeface raced = CACHE.get(key);
            if (raced != null) return raced;
            CACHE.put(key, typeface);
        }
        return typeface;
    }

    private static Typeface load(Context context, String name, int fontId, int fontString) {
        if (!name.startsWith("res/")) return Typeface.create(name, Typeface.NORMAL);
        try {
            Typeface font = androidx.core.content.res.ResourcesCompat.getFont(context, fontId);
            if (font != null) return font;
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w(TAG, "Bundled font " + name + " failed, using the system font", error);
        }
        return Typeface.create(fallbackFamily(fontString), Typeface.NORMAL);
    }

    /** Use the requested role because the release resource optimizer renames bundled font paths. */
    static String fallbackFamily(int fontString) {
        if (fontString == R.string.font_extralight) return "sans-serif-thin";
        if (fontString == R.string.font_light) return "sans-serif-light";
        if (fontString == R.string.font_medium) return "sans-serif-medium";
        return "sans-serif";
    }
}
