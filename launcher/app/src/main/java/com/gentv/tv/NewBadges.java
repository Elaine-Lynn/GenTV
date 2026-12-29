package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local state for versioned features and additions to remote catalogs. */
final class NewBadges {
    private static final long REFRESH_INTERVAL_MS = 4 * 60 * 60 * 1000L;
    private static NewBadges instance;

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

    final class Catalog {
        // Pending IDs are the latest catalog minus seen IDs. Merging just the pending IDs
        // on entry is equivalent to merging the full catalog and keeps the cached count cheap.
        private final String seenKey, pendingKey, checkedKey;
        private final AtomicBoolean refreshQueued = new AtomicBoolean();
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

        void refreshInBackground(Callable<Set<String>> fetch) {
            if (!refreshQueued.compareAndSet(false, true)) return;
            TvCloud.IO.execute(() -> {
                try {
                    long now = System.currentTimeMillis();
                    long checked = prefs.getLong(checkedKey, 0L);
                    if (now >= checked && now - checked < REFRESH_INTERVAL_MS) return;
                    long request = beginRequest();
                    loaded(request, fetch.call(), false);
                } catch (Exception ignored) {
                    // Cool down after failed attempts as well.
                    prefs.edit().putLong(checkedKey, System.currentTimeMillis()).apply();
                } finally {
                    refreshQueued.set(false);
                }
            });
        }
    }
}
