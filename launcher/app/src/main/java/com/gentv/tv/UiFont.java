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
 * points at a bundled font, or, in locales Outfit can't draw (values-vi), names a system family (#833).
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
            name = String.valueOf(value.string);
            fontId = value.resourceId;
        } catch (RuntimeException error) {
            Log.w(TAG, "Font string " + fontString + " unreadable", error);
            return Typeface.DEFAULT;
        }
        synchronized (CACHE) {
            Typeface cached = CACHE.get(name);
            if (cached != null) return cached;
        }
        Typeface typeface = load(context, name, fontId);
        synchronized (CACHE) {
            Typeface raced = CACHE.get(name);
            if (raced != null) return raced;
            CACHE.put(name, typeface);
        }
        return typeface;
    }

    private static Typeface load(Context context, String name, int fontId) {
        if (!name.startsWith("res/")) return Typeface.create(name, Typeface.NORMAL);
        try {
            Typeface font = androidx.core.content.res.ResourcesCompat.getFont(context, fontId);
            if (font != null) return font;
        } catch (RuntimeException error) {
            Log.w(TAG, "Bundled font " + name + " failed, using the system font", error);
        }
        return Typeface.create(fallbackFamily(name), Typeface.NORMAL);
    }

    /** The system family closest in weight to a bundled font file such as {@code res/font/outfit_medium.xml}. */
    static String fallbackFamily(String name) {
        String file = name.substring(name.lastIndexOf('/') + 1);
        if (file.contains("extralight")) return "sans-serif-thin";
        if (file.contains("light")) return "sans-serif-light";
        if (file.contains("medium")) return "sans-serif-medium";
        return "sans-serif";
    }
}
