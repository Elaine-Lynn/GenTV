package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Owner-created remote shortcuts for this device, layered after its profile and theme mappings. */
final class RemoteKeyMappings {
    private static final String KEY = "user_remote_key_mappings";
    private static final String PROFILE = "user_remote_key_profile";
    private static final String REVISION = "user_remote_key_revision";
    private static final int LIMIT = 16;

    static final class Entry {
        final int keyCode;
        final int scanCode;
        final String packageName;
        Entry(int keyCode, int scanCode, String packageName) {
            this.keyCode = keyCode;
            this.scanCode = scanCode;
            this.packageName = packageName;
        }
        String button() {
            return scanCode > 0 ? "scan:" + scanCode : KeyEvent.keyCodeToString(keyCode);
        }
        String route() {
            return (scanCode > 0 ? "scan:" + scanCode : String.valueOf(keyCode))
                    + ":" + packageName;
        }
    }

    private RemoteKeyMappings() { }

    static String detectedModel() {
        return Build.MANUFACTURER + "/" + Build.MODEL;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    static long revision(Context context) {
        return preferences(context).getLong(REVISION, 0);
    }

    static String selectedModel(Context context) {
        return preferences(context).getString(PROFILE, detectedModel());
    }

    static boolean selectModel(Context context, String model) {
        if (model == null || model.trim().isEmpty() || model.length() > 80) return false;
        SharedPreferences prefs = preferences(context);
        return prefs.edit().putString(PROFILE, model.trim())
                .putLong(REVISION, prefs.getLong(REVISION, 0) + 1).commit();
    }

    static List<Entry> read(Context context) {
        String model = selectedModel(context);
        return parse(preferences(context).getString(KEY + ":" + model, ""), model);
    }

    static int indexOf(List<Entry> entries, int key, int scan) {
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.keyCode == key && entry.scanCode == scan) return i;
        }
        return -1;
    }

    static List<Entry> parse(String stored, String model) {
        List<Entry> result = new ArrayList<>();
        if (stored == null || stored.isEmpty()) return result;
        try {
            JSONObject object = new JSONObject(stored);
            if (!model.equals(object.optString("model"))) return result;
            JSONArray entries = object.optJSONArray("entries");
            if (entries == null) return result;
            for (int i = 0; i < entries.length() && result.size() < LIMIT; i++) {
                JSONObject item = entries.optJSONObject(i);
                if (item == null) continue;
                int key = item.optInt("key", 0);
                int scan = item.optInt("scan", 0);
                String pkg = item.optString("package", "");
                if (valid(key, scan, pkg)) result.add(new Entry(key, scan, pkg));
            }
        } catch (org.json.JSONException ignored) { }
        return result;
    }

    static boolean save(Context context, List<Entry> entries) {
        if (entries.size() > LIMIT) return false;
        JSONObject object = new JSONObject();
        JSONArray array = new JSONArray();
        try {
            String model = selectedModel(context);
            object.put("model", model);
            for (Entry entry : entries) {
                if (!valid(entry.keyCode, entry.scanCode, entry.packageName)) return false;
                JSONObject item = new JSONObject();
                item.put("key", entry.keyCode);
                item.put("scan", entry.scanCode);
                item.put("package", entry.packageName);
                array.put(item);
            }
            object.put("entries", array);
        } catch (org.json.JSONException invalid) { return false; }
        SharedPreferences prefs = preferences(context);
        return prefs.edit().putString(KEY + ":" + selectedModel(context), object.toString())
                .putLong(REVISION, prefs.getLong(REVISION, 0) + 1).commit();
    }

    static void addTo(Context context, List<String> appKeys) {
        for (Entry entry : read(context)) appKeys.add(entry.route());
    }

    static boolean valid(int key, int scan, String pkg) {
        return (scan > 0 || key > 0) && scan >= 0 && key >= 0
                && scan <= 999999 && key <= 999999
                && pkg != null && pkg.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+");
    }

    static boolean safeButton(KeyEvent event) {
        int key = event.getKeyCode();
        if (key <= 0 && event.getScanCode() <= 0) return false;
        switch (key) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SETTINGS:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
                return false;
            default:
                return true;
        }
    }
}
