package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Which online gallery wallpapers are already on the TV: catalogue item ID to the user wallpaper it was imported
 * as, keyed on the item's asset path so a renamed or replaced asset downloads again. An entry whose file was
 * removed (for example from the custom wallpaper row) counts as not downloaded.
 */
final class WallpaperDownloads {
    private static final String PREFS = "wallpaper_downloads";
    /** Every local ID ever imported from the gallery, kept even after its catalogue entry is replaced. */
    private static final String IMPORTED_PREFS = "wallpaper_downloads_imported";
    private static final String IMPORTED_KEY = "ids";

    private WallpaperDownloads() { }

    /** The local wallpaper ID for this catalogue item, or null when it has to be downloaded. */
    static String local(Context context, String itemId, String path) {
        String raw = prefs(context).getString(itemId, null);
        if (raw == null || path == null || path.isEmpty()) return null;
        try {
            JSONObject entry = new JSONObject(raw);
            String id = entry.optString("id");
            if (!path.equals(entry.optString("path"))) return null;
            File file = UserWallpaper.isVideo(id) ? UserWallpaper.video(context, id)
                    : UserWallpaper.isImage(id) ? UserWallpaper.image(context, id) : null;
            return file != null && file.isFile() && file.length() > 0 ? id : null;
        } catch (JSONException | IllegalArgumentException e) {
            return null;
        }
    }

    /** Publish only after both the origin and the catalogue lookup are durable. Only this call
     * owns the newly generated UUID and may roll back its files on a storage failure. */
    static String importOnline(Context context, InputStream input, boolean video, String itemId,
                               String path, WallpaperVideoCache.Pin pin) throws IOException {
        String id = UserWallpaper.importDownload(context, input, video);
        boolean saved = false;
        try {
            pin.hold(context, id);
            remember(context, itemId, path, id);
            saved = true;
            return id;
        } finally {
            if (!saved) UserWallpaper.delete(context, id);
        }
    }

    static synchronized void remember(Context context, String itemId, String path, String localId) throws IOException {
        if (itemId == null || itemId.isEmpty() || path == null || path.isEmpty() || localId == null)
            throw new IOException("Missing wallpaper download identity");
        String entry;
        try {
            entry = new JSONObject().put("id", localId).put("path", path).toString();
        } catch (JSONException invalid) {
            throw new IOException(invalid);
        }
        SharedPreferences downloads = prefs(context);
        SharedPreferences imported = context.getSharedPreferences(IMPORTED_PREFS, Context.MODE_PRIVATE);
        String previous = downloads.getString(itemId, null);
        Set<String> original = imported.getStringSet(IMPORTED_KEY, java.util.Collections.emptySet());
        Set<String> ids = new HashSet<>(original);
        ids.add(localId);
        // A failed commit can still publish its in-memory edit. Restore both the previous lookup
        // and the origin set so a failed replacement cannot hide an existing working download.
        if (!imported.edit().putStringSet(IMPORTED_KEY, ids).commit()
                || !downloads.edit().putString(itemId, entry).commit()) {
            imported.edit().putStringSet(IMPORTED_KEY, original).apply();
            downloads.edit().putString(itemId, previous).apply();
            throw new IOException("Cannot persist wallpaper download");
        }
        if (UserWallpaper.isVideo(localId)) WallpaperVideoCache.schedule(context);
    }

    /** A catalogue probe is not a use. Keep playback times separate from the thumbnail's file revision. */
    static void selected(Context context, String id) {
        if (!UserWallpaper.isVideo(id)) return;
        SharedPreferences imported = context.getSharedPreferences(IMPORTED_PREFS, Context.MODE_PRIVATE);
        if (imported.getStringSet(IMPORTED_KEY, java.util.Collections.emptySet()).contains(id))
            imported.edit().putLong("used:" + id, System.currentTimeMillis()).apply();
    }

    static long lastUsed(Context context, String id, long downloaded) {
        return context.getSharedPreferences(IMPORTED_PREFS, Context.MODE_PRIVATE).getLong("used:" + id, downloaded);
    }

    /** Drop only mappings still pointing to evicted files. A newer download may reuse the catalogue ID. */
    static synchronized void forget(Context context, Set<String> removed) {
        SharedPreferences downloads = prefs(context);
        SharedPreferences.Editor edit = downloads.edit();
        for (Map.Entry<String, ?> entry : downloads.getAll().entrySet()) {
            if (!(entry.getValue() instanceof String)) continue;
            try {
                if (removed.contains(new JSONObject((String) entry.getValue()).optString("id"))) edit.remove(entry.getKey());
            } catch (JSONException ignored) { }
        }
        edit.apply();
        SharedPreferences imported = context.getSharedPreferences(IMPORTED_PREFS, Context.MODE_PRIVATE);
        Set<String> ids = new HashSet<>(imported.getStringSet(IMPORTED_KEY, java.util.Collections.emptySet()));
        ids.removeAll(removed);
        edit = imported.edit().putStringSet(IMPORTED_KEY, ids);
        for (String id : removed) edit.remove("used:" + id);
        edit.apply();
    }

    /**
     * Local wallpaper IDs that came from the online gallery, so the custom wallpaper row shows only what the
     * user added from a file or over the LAN.
     */
    static Set<String> onlineIds(Context context) {
        Set<String> ids = new HashSet<>(context.getSharedPreferences(IMPORTED_PREFS, Context.MODE_PRIVATE)
                .getStringSet(IMPORTED_KEY, new HashSet<>()));
        for (Map.Entry<String, ?> entry : prefs(context).getAll().entrySet()) {
            if (!(entry.getValue() instanceof String)) continue;
            try {
                String id = new JSONObject((String) entry.getValue()).optString("id");
                if (!id.isEmpty()) ids.add(id);
            } catch (JSONException ignored) {
            }
        }
        return ids;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
