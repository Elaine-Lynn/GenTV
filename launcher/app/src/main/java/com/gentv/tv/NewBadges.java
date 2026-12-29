package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local state for versioned features and additions to remote catalogs. */
final class NewBadges {
    private static final long REFRESH_INTERVAL_MS = 4 * 60 * 60 * 1000L;
    private static NewBadges instance;
    private final AtomicBoolean refreshQueued = new AtomicBoolean();

    final SharedPreferences prefs;
    final Catalog wallpapers;
    final Catalog extensions;

    static synchronized NewBadges get(Context context) {
        if (instance == null) {
            instance = new NewBadges(context.getApplicationContext()
                    .getSharedPreferences("gentv-new-badges", Context.MODE_PRIVATE), TvCloud.BASE);
        }
        return instance;
    }

    NewBadges(SharedPreferences prefs, String endpoint) {
        this.prefs = prefs;
        wallpapers = new Catalog("wallpapers:" + endpoint);
        extensions = new Catalog("extensions:" + endpoint);
    }

    boolean isNew(String featureKey, int revision) {
        return prefs.getInt("feature:" + featureKey, 0) < revision;
    }

    synchronized void markRead(String featureKey, int revision) {
        if (isNew(featureKey, revision)) prefs.edit().putInt("feature:" + featureKey, revision).apply();
    }

    void refreshInBackground(boolean includeExtensions) {
        refreshInBackground(includeExtensions, WallpaperCatalogSnapshot::fetchIds, ExtensionCatalog::fetchIds);
    }

    void refreshInBackground(boolean includeExtensions, Callable<Set<String>> fetchWallpapers,
                             Callable<Set<String>> fetchExtensions) {
        if (!refreshQueued.compareAndSet(false, true)) return;
        TvCloud.IO.execute(() -> {
            try {
                long wallpaperRequest = wallpapers.beginRefresh();
                long extensionRequest = includeExtensions ? extensions.beginRefresh() : 0;
                if (wallpaperRequest == 0 && extensionRequest == 0) return;

                Set<String> wallpaperIds, extensionIds;
                try {
                    JSONObject summary = TvCloud.json("catalog-summary");
                    wallpaperIds = summaryIds(summary.getJSONArray("wallpaper_ids"));
                    extensionIds = summaryIds(summary.getJSONArray("extension_ids"));
                } catch (Exception unavailable) {
                    wallpapers.refreshFromCatalog(wallpaperRequest, fetchWallpapers);
                    extensions.refreshFromCatalog(extensionRequest, fetchExtensions);
                    return;
                }
                if (wallpaperRequest != 0) wallpapers.loaded(wallpaperRequest, wallpaperIds, false);
                if (extensionRequest != 0) extensions.loaded(extensionRequest, extensionIds, false);
            } finally {
                refreshQueued.set(false);
            }
        });
    }

    private static Set<String> summaryIds(JSONArray array) throws JSONException {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            Object id = array.get(i);
            if (!(id instanceof String) || ((String) id).isEmpty()) throw new JSONException("Invalid catalog ID");
            ids.add((String) id);
        }
        return ids;
    }

    final class Catalog {
        // Pending IDs are the latest catalog minus seen IDs. Merging just the pending IDs
        // on entry is equivalent to merging the full catalog and keeps the cached count cheap.
        private final String seenKey, pendingKey, checkedKey;
        private long requests, latestResult;

        private Catalog(String key) {
            seenKey = key + ":seen";
            pendingKey = key + ":pending";
            checkedKey = key + ":checked";
        }

        int newCount() {
            return pending().size();
        }

        private Set<String> pending() {
            return prefs.getStringSet(pendingKey, Collections.emptySet());
        }

        synchronized void markSeen() {
            Set<String> pending = pending();
            if (pending.isEmpty()) return;
            Set<String> seen = new HashSet<>(prefs.getStringSet(seenKey, Collections.emptySet()));
            seen.addAll(pending);
            prefs.edit().putStringSet(seenKey, seen).remove(pendingKey).apply();
        }

        synchronized long beginRequest() {
            return ++requests;
        }

        synchronized void loaded(long request, Set<String> ids, boolean viewed) {
            // A slow response may acknowledge IDs the user saw without replacing a newer catalog.
            boolean current = request >= latestResult;
            if (!current && !viewed) return;
            Set<String> previousSeen = prefs.getStringSet(seenKey, null);
            Set<String> seen = previousSeen;
            SharedPreferences.Editor edit = prefs.edit();
            if (viewed || seen == null) {
                seen = new HashSet<>(seen == null ? Collections.emptySet() : seen);
                seen.addAll(ids);
                if (!seen.equals(previousSeen)) edit.putStringSet(seenKey, seen);
            }
            Set<String> previousPending = pending();
            Set<String> additions = new HashSet<>(current ? ids : previousPending);
            additions.removeAll(seen);
            if (!additions.equals(previousPending)) {
                if (additions.isEmpty()) edit.remove(pendingKey);
                else edit.putStringSet(pendingKey, additions);
            }
            if (current) {
                latestResult = request;
                edit.putLong(checkedKey, System.currentTimeMillis());
            }
            edit.apply();
        }

        private synchronized long beginRefresh() {
            long now = System.currentTimeMillis();
            long checked = prefs.getLong(checkedKey, 0L);
            return now >= checked && now - checked < REFRESH_INTERVAL_MS ? 0 : beginRequest();
        }

        private void refreshFromCatalog(long request, Callable<Set<String>> fetch) {
            if (request == 0) return;
            try {
                loaded(request, fetch.call(), false);
            } catch (Exception ignored) {
                synchronized (this) {
                    // Cool down after failed attempts as well.
                    if (request >= latestResult) prefs.edit().putLong(checkedKey, System.currentTimeMillis()).apply();
                }
            }
        }
    }
}
