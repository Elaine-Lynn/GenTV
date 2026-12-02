package com.gentv.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The system apps folder GenTV keeps on Home: which of the TV's firmware apps it collects, and the owner's own
 * choices, which always win over the automatic rule. The choices live in DesktopStore's state under {@link #FIELD};
 * they are the TV's own and not part of the phone's desktop profile, so an older phone app can never drop them.
 */
final class SystemFolder {
    private SystemFolder() {}

    /** Class name of the folder's key: no activity, and not a user folder (DesktopExtras.folder). */
    static final String CLASS_NAME = "SystemFolder";
    static final String FIELD = "systemFolder";
    /** Opens from the folder within {@link #HINT_WINDOW_MS} before the folder suggests putting the app on Home. */
    static final int OPENS_FOR_HINT = 3;
    static final long HINT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000;
    /** Bounds for the stored sets, like DesktopStore's 500 apps. */
    private static final int MAX_KEYS = 500;
    private static final String USAGE = "system_folder_usage";
    private static final String HINTED = "hinted";

    /** The folder's key on Home, e.g. com.gentv.tv/SystemFolder. */
    static String key(Context ctx) {
        return new ComponentName(ctx, CLASS_NAME).flattenToShortString();
    }

    static boolean is(Context ctx, String key) {
        return key != null && key.equals(key(ctx));
    }

    /** Installed with the TV's firmware, updated since or not. */
    static boolean systemApp(ApplicationInfo info) {
        return info != null && (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    /** The same test for a tile's key, false when the activity is gone. */
    static boolean systemApp(Context ctx, String key) {
        ComponentName component = key == null ? null : ComponentName.unflattenFromString(key);
        if (component == null) return false;
        try {
            return systemApp(ctx.getPackageManager().getActivityInfo(component, 0).applicationInfo);
        } catch (PackageManager.NameNotFoundException | RuntimeException missing) {
            return false;
        }
    }

    /** An app component key as DesktopStore stores them (DesktopStore.validKey, without Android's parser). */
    static boolean validKey(String key) {
        return key != null && key.length() <= 256 && key.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+");
    }

    /** The owner's choices for the folder. */
    static final class Choices {
        /** Collect nothing: every system app is on Home like any other app (Launcher settings turns it back on). */
        boolean off;
        /** The owner moved the folder: it keeps its saved place instead of the last one. */
        boolean placed;
        /** Content apps (config.xml unfolded_system_apps) stay on Home; set for new installs only. */
        boolean smart;
        /** Apps the owner put on Home. */
        final Set<String> out = new LinkedHashSet<>();
        /** Apps the owner put back in the folder, over the dock and content-app rules. */
        final Set<String> in = new LinkedHashSet<>();

        static Choices of(JSONObject state) {
            Choices c = new Choices();
            JSONObject json = state == null ? null : state.optJSONObject(FIELD);
            if (json == null) return c;
            c.off = json.optBoolean("off");
            c.placed = json.optBoolean("placed");
            c.smart = json.optBoolean("smart");
            read(json.optJSONArray("out"), c.out);
            read(json.optJSONArray("in"), c.in);
            c.in.removeAll(c.out);
            return c;
        }

        private static void read(JSONArray array, Set<String> into) {
            for (int i = 0; array != null && i < array.length() && into.size() < MAX_KEYS; i++) {
                String key = array.optString(i, "");
                if (validKey(key)) into.add(key);
            }
        }

        JSONObject json() throws Exception {
            JSONObject json = new JSONObject().put("off", off).put("placed", placed).put("smart", smart);
            json.put("out", array(out)).put("in", array(in));
            return json;
        }

        private static JSONArray array(Collection<String> keys) {
            JSONArray array = new JSONArray();
            for (String key : keys) if (array.length() < MAX_KEYS) array.put(key);
            return array;
        }

        /**
         * Whether a system app's tile goes into the folder. The owner's choice for this app comes first; then dock
         * apps (config.xml dock_apps) and, on new installs, well-known content apps stay on Home.
         */
        boolean collects(String key, boolean dockApp, boolean contentApp) {
            if (off || out.contains(key)) return false;
            if (in.contains(key)) return true;
            return !dockApp && !(smart && contentApp);
        }

        void showOnHome(String key) {
            in.remove(key);
            out.add(key);
        }

        void collect(String key) {
            out.remove(key);
            in.add(key);
        }
    }

    /** The choices in a desktop state, or the defaults when it has none or cannot be read. */
    static Choices choices(Context ctx) {
        return Choices.of(DesktopStore.inputSettings(ctx));
    }

    /** Takes an app out of every user folder in a desktop state (its "folders" object). */
    static void leaveFolders(JSONObject state, String key) throws Exception {
        JSONObject folders = state.optJSONObject("folders");
        if (folders == null) return;
        for (java.util.Iterator<String> it = folders.keys(); it.hasNext();) {
            JSONObject folder = folders.getJSONObject(it.next());
            JSONArray apps = folder.optJSONArray("apps"), kept = new JSONArray();
            for (int i = 0; apps != null && i < apps.length(); i++) if (!key.equals(apps.getString(i))) kept.put(apps.getString(i));
            folder.put("apps", kept);
        }
    }

    // ---- "opened often" hint --------------------------------------------------------------------

    /** An app opened from the folder: one more recent open for the hint. Usage stays on the TV, in preferences. */
    static void recordOpen(Context ctx, String key, long now) {
        SharedPreferences usage = ctx.getSharedPreferences(USAGE, Context.MODE_PRIVATE);
        if (hinted(usage).contains(key)) return;
        List<Long> opens = recent(usage.getString(key, ""), now);
        opens.add(now);
        usage.edit().putString(key, encode(opens)).apply();
    }

    /**
     * The first of these folder apps opened often lately and never suggested before, or null. Returning one counts
     * as suggesting it: the hint shows once per app and never comes back, whatever the owner does with it.
     */
    static String suggestion(Context ctx, List<String> keys, long now) {
        SharedPreferences usage = ctx.getSharedPreferences(USAGE, Context.MODE_PRIVATE);
        Set<String> hinted = hinted(usage);
        for (String key : keys) {
            if (hinted.contains(key) || !frequent(recent(usage.getString(key, ""), now))) continue;
            Set<String> next = new HashSet<>(hinted);
            next.add(key);
            usage.edit().putStringSet(HINTED, next).remove(key).apply();
            return key;
        }
        return null;
    }

    private static Set<String> hinted(SharedPreferences usage) {
        Set<String> stored = usage.getStringSet(HINTED, null);
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    /** Opens within the hint window, oldest first; anything unreadable or in the future is dropped. */
    static List<Long> recent(String encoded, long now) {
        List<Long> opens = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) return opens;
        for (String part : encoded.split(",")) {
            try {
                long at = Long.parseLong(part.trim());
                if (at <= now && now - at < HINT_WINDOW_MS) opens.add(at);
            } catch (NumberFormatException ignored) {
            }
        }
        java.util.Collections.sort(opens);
        // Only the last few matter.
        while (opens.size() > OPENS_FOR_HINT) opens.remove(0);
        return opens;
    }

    static boolean frequent(List<Long> recentOpens) {
        return recentOpens.size() >= OPENS_FOR_HINT;
    }

    static String encode(List<Long> opens) {
        StringBuilder text = new StringBuilder();
        for (Long at : opens) {
            if (text.length() > 0) text.append(',');
            text.append(at);
        }
        return text.toString();
    }
}
