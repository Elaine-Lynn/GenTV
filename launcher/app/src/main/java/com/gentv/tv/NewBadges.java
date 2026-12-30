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
    private static final long RETRY_INTERVAL_MS = 5 * 60 * 1000L;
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
                    wallpaperIds = summaryIds(summary, "wallpaper");
                    extensionIds = summaryIds(summary, "extension");
                } catch (Exception unavailable) {
                    wallpapers.refreshFromCatalog(wallpaperRequest, fetchWallpapers);
                    extensions.refreshFromCatalog(extensionRequest, fetchExtensions);
                    return;
                }
                if (wallpaperRequest != 0) wallpapers.loaded(wallpaperRequest, wallpaperIds);
                if (extensionRequest != 0) extensions.loaded(extensionRequest, extensionIds);
            } finally {
                refreshQueued.set(false);
            }
        });
    }

    private static Set<String> summaryIds(JSONObject summary, String name) throws JSONException {
        JSONArray array = summary.getJSONArray(name + "_ids");
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            Object id = array.get(i);
            if (!(id instanceof String) || ((String) id).isEmpty()) throw new JSONException("Invalid catalog ID");
            ids.add((String) id);
        }
        if (summary.has(name + "_count") && summary.getInt(name + "_count") != ids.size())
            throw new JSONException("Inconsistent catalog count");
        return ids;
    }

    final class Catalog {
        private final String seenKey, pendingKey, checkedKey, failedKey;
        private long requests, latestResult;

        private Catalog(String key) {
            seenKey = key + ":seen";
            pendingKey = key + ":pending";
            checkedKey = key + ":checked";
            failedKey = key + ":failed";
        }

        int newCount() {
            return pending().size();
        }

        private Set<String> pending() {
            return prefs.getStringSet(pendingKey, Collections.emptySet());
        }

        /** An older or cached page can acknowledge only the IDs it actually presented. */
        synchronized void markSeen(Set<String> displayed) {
            if (displayed.isEmpty()) return;
            Set<String> seen = new HashSet<>(prefs.getStringSet(seenKey, Collections.emptySet()));
            if (!seen.addAll(displayed)) return;
            Set<String> remaining = new HashSet<>(pending());
            remaining.removeAll(displayed);
            SharedPreferences.Editor edit = prefs.edit().putStringSet(seenKey, seen);
            if (remaining.isEmpty()) edit.remove(pendingKey);
            else edit.putStringSet(pendingKey, remaining);
            edit.apply();
        }

        synchronized long beginRequest() {
            return ++requests;
        }

        /** A page fetch alone must not establish a first seen set before the page is displayed. */
        synchronized void pageLoaded(long request, Set<String> ids) {
            if (!ids.isEmpty() && !prefs.contains(seenKey)) {
                // A slower background response must not seed an older baseline either.
                latestResult = Math.max(latestResult, request);
                return;
            }
            loaded(request, ids);
        }

        /** The first background snapshot establishes the baseline, including a confirmed empty list. */
        synchronized void loaded(long request, Set<String> ids) {
            if (request <= latestResult) return;
            Set<String> seen = prefs.getStringSet(seenKey, null);
            SharedPreferences.Editor edit = prefs.edit();
            if (seen == null) {
                seen = new HashSet<>(ids);
                edit.putStringSet(seenKey, seen);
            }
            Set<String> previousPending = pending();
            Set<String> additions = new HashSet<>(ids);
            additions.removeAll(seen);
            if (!additions.equals(previousPending)) {
                if (additions.isEmpty()) edit.remove(pendingKey);
                else edit.putStringSet(pendingKey, additions);
            }
            latestResult = request;
            edit.remove(failedKey).putLong(checkedKey, System.currentTimeMillis()).apply();
        }

        private synchronized long beginRefresh() {
            long now = System.currentTimeMillis();
            boolean failed = prefs.contains(failedKey);
            long checked = prefs.getLong(failed ? failedKey : checkedKey, 0L);
            long interval = failed ? RETRY_INTERVAL_MS : REFRESH_INTERVAL_MS;
            return checked > 0 && now >= checked && now - checked < interval ? 0 : beginRequest();
        }

        private void refreshFromCatalog(long request, Callable<Set<String>> fetch) {
            if (request == 0) return;
            try {
                // Older servers may return an empty array for an unreadable directory. After
                // summary failure that response is ambiguous, so wait for a confirmed snapshot.
                Set<String> ids = fetch.call();
                if (ids != null && !ids.isEmpty()) {
                    loaded(request, ids);
                    return;
                }
            } catch (Exception ignored) {
                // Keep both the baseline and pending additions through an outage.
            }
            failed(request);
        }

        synchronized void failed(long request) {
            if (request <= latestResult) return;
            // A late success must not replace the short retry window with a full refresh interval.
            latestResult = request;
            prefs.edit().putLong(failedKey, System.currentTimeMillis()).apply();
        }
    }
}
