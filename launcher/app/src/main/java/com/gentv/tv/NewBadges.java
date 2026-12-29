package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local state for versioned features and additions to remote catalogs. */
final class NewBadges {
    private static final String FEATURE_CONFIG = "feature_new_badges.json";
    private static final String FEATURE_PREF_PREFIX = "feature:";
    private static final long REFRESH_INTERVAL_MS = 4 * 60 * 60 * 1000L;
    private static NewBadges instance;
    private final AtomicBoolean refreshQueued = new AtomicBoolean();
    private final Map<String, Integer> featureVersions;

    final SharedPreferences prefs;
    final Catalog wallpapers;
    final Catalog extensions;

    static synchronized NewBadges get(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            instance = new NewBadges(app.getSharedPreferences("gentv-new-badges", Context.MODE_PRIVATE),
                    TvCloud.BASE, loadFeatureVersions(app));
        }
        return instance;
    }

    NewBadges(SharedPreferences prefs, String endpoint, Map<String, Integer> featureVersions) {
        this.prefs = prefs;
        this.featureVersions = new HashMap<>(featureVersions);
        wallpapers = new Catalog("wallpapers:" + endpoint);
        extensions = new Catalog("extensions:" + endpoint);
    }

    private static Map<String, Integer> loadFeatureVersions(Context context) {
        try {
            byte[] config = TvCloud.read(context.getAssets().open(FEATURE_CONFIG), 64 * 1024);
            return parseFeatureVersions(new String(config, Charset.forName("UTF-8")));
        } catch (IOException unreadable) {
            return Collections.emptyMap();
        }
    }

    /** Disabled or invalid entries have no active version. */
    static Map<String, Integer> parseFeatureVersions(String json) {
        try {
            JSONObject config = new JSONObject(json);
            if (!Integer.valueOf(1).equals(config.opt("schema_version"))) return Collections.emptyMap();
            JSONObject items = config.getJSONObject("items");
            Map<String, Integer> versions = new HashMap<>();
            for (Iterator<String> keys = items.keys(); keys.hasNext(); ) {
                String key = keys.next();
                JSONObject item = items.optJSONObject(key);
                if (item == null) continue;
                Object version = item.opt("version");
                int activeVersion = Boolean.TRUE.equals(item.opt("enabled")) && version instanceof Integer
                        ? Math.max(0, (Integer) version) : 0;
                versions.put(key, activeVersion);
            }
            return versions;
        } catch (JSONException invalid) {
            return Collections.emptyMap();
        }
    }

    boolean isNew(String featureKey) {
        Integer version = featureVersions.get(featureKey);
        return version != null && version > 0 && seenVersion(featureKey) < version;
    }

    synchronized void markRead(String featureKey) {
        if (isNew(featureKey)) {
            prefs.edit().putInt(FEATURE_PREF_PREFIX + featureKey, featureVersions.get(featureKey)).apply();
        }
    }

    private int seenVersion(String featureKey) {
        return prefs.getInt(FEATURE_PREF_PREFIX + featureKey, 0);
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
