package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The wallpaper gallery's Shuffle choices as a lasting mode: the chosen scope's online wallpapers play one after
 * another in a shuffled order, a picture for 30 minutes and a video for a day. Every round is a fresh shuffle, so
 * nothing repeats within a round. Only wallpapers already on the TV are switched to, so a change is instant and
 * works offline; while Home is on screen the next ones download quietly, and at most {@link #KEEP} of those
 * downloads are kept. Choosing any other wallpaper ends the mode.
 */
final class WallpaperShuffle {
    static final long IMAGE_INTERVAL_MS = 30L * 60 * 1000;
    static final long VIDEO_INTERVAL_MS = 24L * 60 * 60 * 1000;
    /** Shuffle's own downloads kept on the TV; older ones go, least recently shown first. */
    static final int KEEP = 8;
    /** Upcoming wallpapers kept ready on the TV ahead of the current one. */
    static final int READY_AHEAD = 2;
    private static final String TAG = "GenTV.Shuffle";
    private static final String PREFS = "wallpaper_shuffle";
    private static final ExecutorService PREFETCH = Executors.newSingleThreadExecutor();
    private static volatile boolean prefetching;
    private static final Random RANDOM = new Random();

    /** One online wallpaper of the shuffled scope. */
    static final class Item {
        final String id, kind, path, title;
        Item(String id, String kind, String path, String title) {
            this.id = id; this.kind = kind; this.path = path; this.title = title;
        }
        static Item of(JSONObject json) {
            return new Item(json.optString("id"), json.optString("kind"), json.optString("path"),
                    json.optString("title"));
        }
        boolean video() { return "video".equals(kind); }
        JSONObject json() throws JSONException {
            return new JSONObject().put("id", id).put("kind", kind).put("path", path).put("title", title);
        }
    }

    private WallpaperShuffle() { }

    // ---- Pure rules, unit tested ----

    static long interval(boolean video) { return video ? VIDEO_INTERVAL_MS : IMAGE_INTERVAL_MS; }

    static boolean due(boolean video, long switchedAt, long now) {
        return switchedAt <= 0 || now < switchedAt || now - switchedAt >= interval(video);
    }

    /** A new round: every ID once, in random order, not starting with {@code avoidFirst} when there is a choice. */
    static List<String> shuffled(List<String> ids, Random random, String avoidFirst) {
        List<String> order = new ArrayList<>(ids);
        Collections.shuffle(order, random);
        if (order.size() > 1 && order.get(0).equals(avoidFirst)) {
            Collections.swap(order, 0, 1 + random.nextInt(order.size() - 1));
        }
        return order;
    }

    /** The first position after {@code from} in this round whose wallpaper is on the TV, or -1. */
    static int nextReady(List<String> queue, int from, Predicate<String> ready) {
        for (int i = Math.max(-1, from) + 1; i < queue.size(); i++) if (ready.test(queue.get(i))) return i;
        return -1;
    }

    /** Walk once around the cursor, omitting the current item and duplicate catalogue IDs. */
    static int readyAhead(List<String> queue, int from, Predicate<String> ready) {
        int count = 0;
        Set<String> seen = new HashSet<>();
        if (from < 0 || from >= queue.size()) from = -1;
        if (from >= 0) seen.add(queue.get(from));
        for (int step = 1; step <= queue.size() && count < READY_AHEAD; step++) {
            String id = queue.get((from + step) % queue.size());
            if (seen.add(id) && ready.test(id)) count++;
        }
        return count;
    }

    static final class Ahead {
        final Set<String> ready = new HashSet<>();
        Item download;
    }

    /** Both prefetch and eviction use this window. Catalogue aliases may share a local file. */
    static Ahead readyAhead(List<Item> queue, int from, String current, Function<Item, String> local) {
        Ahead ahead = new Ahead();
        Map<String, Item> byId = new HashMap<>();
        for (Item item : queue) byId.put(item.id, item);
        int count = readyAhead(ids(queue), from, key -> {
            Item item = byId.get(key);
            String id = local.apply(item);
            if (id == null && ahead.download == null) ahead.download = item;
            return id != null && !id.equals(current) && ahead.ready.add(id);
        });
        if (count >= READY_AHEAD) ahead.download = null;
        return ahead;
    }

    private static Ahead readyAhead(Context context) {
        SharedPreferences prefs = prefs(context);
        return readyAhead(queue(context), prefs.getInt("index", -1), prefs.getString("current", ""),
                item -> WallpaperDownloads.local(context, item.id, item.path));
    }

    /**
     * Shuffle's own downloads to delete so at most {@code keep} remain: least recently shown (or downloaded)
     * first, never one in {@code protect}.
     */
    static List<String> evictions(Map<String, Long> lastUsed, Set<String> owned, Set<String> protect, int keep) {
        List<String> candidates = new ArrayList<>();
        for (String id : owned) if (!protect.contains(id)) candidates.add(id);
        int excess = owned.size() - keep;
        if (excess <= 0) return new ArrayList<>();
        Collections.sort(candidates, (a, b) -> Long.compare(value(lastUsed, a), value(lastUsed, b)));
        return new ArrayList<>(candidates.subList(0, Math.min(excess, candidates.size())));
    }

    private static long value(Map<String, Long> map, String key) {
        Long value = map.get(key);
        return value == null ? 0L : value;
    }

    // ---- State ----

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The scope being shuffled ("all", "pets", …), or "" when Shuffle is off. */
    static String scope(Context context) { return prefs(context).getString("scope", ""); }

    static boolean active(Context context) { return !scope(context).isEmpty(); }

    /** The catalogue may contain hundreds of candidates. Retain the current item and the
     * ready-to-play window used by prefetch, including the wrap at the end of a round. */
    static synchronized Set<String> requiredIds(Context context) {
        Set<String> required = new HashSet<>();
        if (!active(context)) return required;
        required.add(prefs(context).getString("current", ""));
        required.addAll(readyAhead(context).ready);
        return required;
    }

    /** Ends the mode; the wallpapers it downloaded stay on the TV and in its cache limit. */
    static synchronized void stop(Context context) {
        prefs(context).edit().remove("scope").remove("queue").remove("index").remove("current")
                .remove("currentKind").remove("switchedAt").apply();
    }

    /** Keep a proposed round in memory until its first wallpaper can actually be shown. */
    static final class Round {
        private final String scope;
        private final List<Item> queue;

        Round(String scope, List<JSONObject> pool, String avoidItemId) {
            this(scope, order(items(pool), avoidItemId));
        }

        private Round(String scope, List<Item> queue) {
            this.scope = scope;
            this.queue = queue;
        }

        Item first(Context context) {
            if (queue.isEmpty()) return null;
            int ready = nextReady(ids(queue), -1, readyTest(context, queue));
            return queue.get(ready >= 0 ? ready : 0);
        }
    }

    /** Publish a new round and its position together, or advance the existing round. */
    static synchronized void showing(Context context, Round round, Item item, String localId) {
        List<Item> queue = round == null ? queue(context) : round.queue;
        int index = ids(queue).indexOf(item.id);
        long now = System.currentTimeMillis();
        SharedPreferences.Editor edit = prefs(context).edit().putInt("index", index).putString("current", localId)
                .putString("currentKind", item.kind).putLong("switchedAt", now);
        if (round != null) saveQueue(edit.putString("scope", round.scope), queue);
        Map<String, Long> used = lastUsed(context);
        used.put(localId, now);
        edit.putString("used", new JSONObject(used).toString()).apply();
    }

    /** A missing item is needed only while the circular ready window is short. */
    static synchronized Item nextToDownload(Context context) {
        return active(context) ? readyAhead(context).download : null;
    }

    /** An explicit tap can repair a missing current download even in a one-item scope.
     * The periodic prefetcher must never request the current item. */
    static synchronized Item onDemandDownload(Context context) {
        Item next = nextToDownload(context);
        if (next != null || !active(context)) return next;
        int index = prefs(context).getInt("index", -1);
        List<Item> queue = queue(context);
        if (index < 0 || index >= queue.size()) return null;
        Item current = queue.get(index);
        return WallpaperDownloads.local(context, current.id, current.path) == null ? current : null;
    }

    /** A wallpaper the gallery downloaded for Shuffle counts towards its cache limit. */
    static synchronized void adopt(Context context, String localId) {
        SharedPreferences prefs = prefs(context);
        Set<String> owned = new HashSet<>(prefs.getStringSet("owned", new HashSet<>()));
        owned.add(localId);
        prefs.edit().putStringSet("owned", owned).apply();
    }

    /**
     * Home: when the current wallpaper's time is up, moves to the next one already on the TV and returns its
     * local ID for Home to show; null when nothing changes. A wallpaper chosen elsewhere ends the mode.
     */
    static synchronized String rotateIfDue(Context context, long now) {
        if (!active(context)) return null;
        SharedPreferences prefs = prefs(context);
        String current = prefs.getString("current", "");
        if (current.isEmpty() || !current.equals(BundledWallpapers.selected(context))) {
            stop(context);
            return null;
        }
        boolean video = "video".equals(prefs.getString("currentKind", ""));
        if (!due(video, prefs.getLong("switchedAt", 0), now)) return null;
        return advance(context);
    }

    /** The gallery's Shuffle card chosen again: the next wallpaper now. Null when no other one is on the TV. */
    static synchronized String skip(Context context) { return active(context) ? advance(context) : null; }

    private static String advance(Context context) {
        SharedPreferences prefs = prefs(context);
        String current = prefs.getString("current", "");
        List<Item> queue = queue(context);
        if (queue.isEmpty()) return null;
        Predicate<String> ready = readyOther(context, queue, current);
        int index = prefs.getInt("index", -1);
        int next = nextReady(ids(queue), index, ready);
        Round round = null;
        if (next < 0) {
            // The rest of this round is not on the TV (yet): start the next round among what is, so Shuffle keeps
            // changing offline; the downloads fill in the newer order.
            Item shown = index >= 0 && index < queue.size() ? queue.get(index) : null;
            queue = order(queue, shown == null ? "" : shown.id);
            next = nextReady(ids(queue), -1, readyOther(context, queue, current));
            if (next < 0) return null;
            round = new Round(scope(context), queue);
        }
        Item item = queue.get(next);
        String localId = WallpaperDownloads.local(context, item.id, item.path);
        if (localId == null) return null;
        showing(context, round, item, localId);
        return localId;
    }

    /** The gallery's catalogue changed: drop wallpapers that left the scope, add new ones at the end. */
    static synchronized void updatePool(Context context, String scope, List<JSONObject> pool) {
        if (!scope.equals(scope(context))) return;
        List<Item> queue = queue(context);
        List<Item> latest = items(pool);
        Set<String> latestIds = new HashSet<>(ids(latest));
        Set<String> known = new HashSet<>(ids(queue));
        String shownId = currentItemId(context, queue);
        List<Item> kept = new ArrayList<>();
        for (Item item : queue) if (latestIds.contains(item.id)) kept.add(item);
        List<Item> added = new ArrayList<>();
        for (Item item : latest) if (!known.contains(item.id)) added.add(item);
        Collections.shuffle(added, RANDOM);
        kept.addAll(added);
        if (kept.size() == queue.size() && added.isEmpty()) return;
        int index = shownId == null ? -1 : ids(kept).indexOf(shownId);
        saveQueue(prefs(context).edit().putInt("index", index), kept).apply();
    }

    // ---- Downloads ----

    /**
     * While Home is on screen: downloads the next wallpaper of the round that is not on the TV yet, when fewer
     * than {@link #READY_AHEAD} upcoming ones are ready and the network is not metered; then trims Shuffle's
     * downloads to {@link #KEEP}. One at a time, in the background.
     */
    static synchronized void prefetch(Context context) {
        Context app = context.getApplicationContext();
        if (prefetching || !active(app) || !unmetered(app)) return;
        prefetching = true;
        PREFETCH.execute(() -> {
            try { prefetchNow(app); }
            catch (Exception | OutOfMemoryError failure) { Log.w(TAG, "Prefetch failed", failure); }
            finally { prefetching = false; }
        });
    }

    private static void prefetchNow(Context context) throws Exception {
        Item target = nextToDownload(context);
        if (target == null) return;
        HttpURLConnection connection = TvCloud.open(WallpaperGalleryActivity.assetUrl(target.path));
        try (HttpResponse response = new HttpResponse(connection);
             WallpaperVideoCache.Pin pin = new WallpaperVideoCache.Pin()) {
            int status = response.status();
            if (status != 200) throw new java.io.IOException("Wallpaper HTTP " + status);
            String localId = WallpaperDownloads.importOnline(context, response.takeBody(), target.video(),
                    target.id, target.path, pin);
            trimAfterPrefetch(context, localId);
            Log.i(TAG, "Ready: " + target.id);
        } finally {
            connection.disconnect();
        }
    }

    static void trimAfterPrefetch(Context context, String localId) {
        Set<String> removed = new HashSet<>();
        synchronized (WallpaperShuffle.class) {
            SharedPreferences prefs = prefs(context);
            Set<String> owned = new HashSet<>(prefs.getStringSet("owned", new HashSet<>()));
            owned.add(localId);
            // Stale shuffle state alone is not proof that a file is safe to delete.
            owned.retainAll(WallpaperDownloads.onlineIds(context));
            owned.remove(UserWallpaper.VIDEO_ID);
            owned.remove(UserWallpaper.IMAGE_ID);
            Map<String, Long> used = lastUsed(context);
            if (!used.containsKey(localId)) used.put(localId, System.currentTimeMillis());
            Set<String> protect = WallpaperVideoCache.protectedIds(context);
            protect.add(localId);
            owned.removeIf(id -> UserWallpaper.isVideo(id) && !UserWallpaper.video(context, id).isFile());
            used.keySet().retainAll(owned);
            for (String old : evictions(used, owned, protect, KEEP)) {
                if (!UserWallpaper.delete(context, old)) continue;
                removed.add(old);
                owned.remove(old);
                used.remove(old);
            }
            prefs.edit().putStringSet("owned", owned).putString("used", new JSONObject(used).toString()).apply();
        }
        if (!removed.isEmpty()) WallpaperDownloads.forget(context, removed);
    }

    private static boolean unmetered(Context context) {
        ConnectivityManager connectivity = CompatApi.service(context, ConnectivityManager.class);
        if (connectivity == null) return false;
        NetworkInfo network = connectivity.getActiveNetworkInfo();
        return network != null && network.isConnected() && !connectivity.isActiveNetworkMetered();
    }

    // ---- Storage helpers ----

    private static List<Item> items(List<JSONObject> pool) {
        List<Item> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JSONObject json : pool) {
            Item item = Item.of(json);
            if (!item.id.isEmpty() && !item.path.isEmpty() && seen.add(item.id)) items.add(item);
        }
        return items;
    }

    private static List<Item> order(List<Item> items, String avoidFirst) {
        Map<String, Item> byId = new HashMap<>();
        for (Item item : items) byId.put(item.id, item);
        List<Item> ordered = new ArrayList<>();
        for (String id : shuffled(ids(items), RANDOM, avoidFirst)) ordered.add(byId.get(id));
        return ordered;
    }

    private static List<String> ids(List<Item> items) {
        List<String> ids = new ArrayList<>();
        for (Item item : items) ids.add(item.id);
        return ids;
    }

    private static List<Item> queue(Context context) {
        List<Item> items = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString("queue", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null) items.add(Item.of(json));
            }
        } catch (JSONException ignored) { }
        return items;
    }

    private static SharedPreferences.Editor saveQueue(SharedPreferences.Editor edit, List<Item> queue) {
        JSONArray array = new JSONArray();
        for (Item item : queue) {
            try { array.put(item.json()); } catch (JSONException ignored) { }
        }
        return edit.putString("queue", array.toString());
    }

    private static String currentItemId(Context context, List<Item> queue) {
        int index = prefs(context).getInt("index", -1);
        return index >= 0 && index < queue.size() ? queue.get(index).id : null;
    }

    private static Map<String, Long> lastUsed(Context context) {
        Map<String, Long> used = new HashMap<>();
        try {
            JSONObject json = new JSONObject(prefs(context).getString("used", "{}"));
            for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
                String key = keys.next();
                used.put(key, json.optLong(key));
            }
        } catch (JSONException ignored) { }
        return used;
    }

    private static Predicate<String> readyTest(Context context, List<Item> queue) {
        Map<String, Item> byId = new HashMap<>();
        for (Item item : queue) byId.put(item.id, item);
        return id -> {
            Item item = byId.get(id);
            return item != null && WallpaperDownloads.local(context, item.id, item.path) != null;
        };
    }

    /** On the TV and not the wallpaper already on screen. */
    private static Predicate<String> readyOther(Context context, List<Item> queue, String currentLocal) {
        Map<String, Item> byId = new HashMap<>();
        for (Item item : queue) byId.put(item.id, item);
        return id -> {
            Item item = byId.get(id);
            if (item == null) return false;
            String local = WallpaperDownloads.local(context, item.id, item.path);
            return local != null && !local.equals(currentLocal);
        };
    }
}
