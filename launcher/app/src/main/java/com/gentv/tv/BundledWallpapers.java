package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

/** The default still stays bundled. Retired or missing selections safely return to it. */
final class BundledWallpapers {
    static final String KEY = "bundled_wallpaper";

    private BundledWallpapers() { }

    static String selected(Context context) {
        String selected = normalizeSelection(context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(KEY, ""));
        if (UserWallpaper.isImage(selected)) return selectedFileOrDefault(selected, UserWallpaper.image(context, selected));
        if (UserWallpaper.isVideo(selected)) return selectedFileOrDefault(selected, UserWallpaper.video(context, selected));
        return selected;
    }

    static String normalizeSelection(String selected) {
        if (selected == null) return "";
        switch (selected) {
            case "cobalt": case "teal": case "indigo":
            case "motion_blue": case "motion_teal": case "motion_indigo":
            case "motion_cat": case "motion_aquarium": return "classic";
            default: return selected;
        }
    }

    static String selectedFileOrDefault(String selected, File file) {
        return file != null && file.isFile() && file.length() > 0 ? selected : "classic";
    }

    static int resource(Context context) {
        return "classic".equals(selected(context)) ? R.raw.wallpaper_default : 0;
    }

    static void select(Context context, String id) {
        SharedPreferences preferences = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        synchronized (WallpaperShuffle.class) {
            preferences.edit().putString(KEY, id)
                    .putLong(Config.SETTINGS_REVISION_KEY,
                            preferences.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
            WallpaperDownloads.selected(context, id);
        }
        WallpaperVideoCache.schedule(context);
        // The Control Center shows the new pick's thumbnail without waiting to render it.
        WallpaperThumbnail.prepare(context);
    }
}
