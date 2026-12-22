package com.gentv.weather;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Local SharedPreferences persistence for saved global cities, active city, units, and cached weather. */
final class WeatherStore {
    static final String PREFS = "gen_weather_store";
    static final String KEY_CITIES = "cities";
    static final String KEY_ACTIVE_ID = "active_city_id";
    static final String KEY_FAHRENHEIT = "use_fahrenheit";
    static final String KEY_AUTO_LOCATED_ONCE = "auto_located_once";
    static final String KEY_REVISION = "snapshot_revision";

    private static final int MAX_CITIES = 8;

    private WeatherStore() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized List<WeatherModels.City> cities(Context context) {
        String raw = prefs(context).getString(KEY_CITIES, null);
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONArray array = new JSONArray(raw);
                List<WeatherModels.City> out = new ArrayList<>();
                for (int i = 0; i < array.length(); i++) {
                    out.add(WeatherModels.City.fromJson(array.getJSONObject(i)));
                }
                if (!out.isEmpty()) {
                    repairActiveId(prefs(context), out);
                    return out;
                }
            } catch (Exception ignored) {
                // Fall back to curated defaults.
            }
        }
        boolean zh = WeatherModels.isChinese(context.getResources().getConfiguration().getLocales().get(0));
        List<WeatherModels.City> defaults = WeatherModels.defaultCities(zh);
        saveCities(context, defaults, activeId(defaults, prefs(context).getString(KEY_ACTIVE_ID, "")));
        return defaults;
    }

    private static void saveCities(Context context, List<WeatherModels.City> cities, String activeId) {
        try {
            JSONArray array = new JSONArray();
            for (WeatherModels.City city : cities) array.put(city.toJson());
            prefs(context).edit()
                    .putString(KEY_CITIES, array.toString())
                    .putString(KEY_ACTIVE_ID, activeId)
                    .putLong(KEY_REVISION, System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private static void repairActiveId(SharedPreferences prefs, List<WeatherModels.City> cities) {
        String stored = prefs.getString(KEY_ACTIVE_ID, "");
        String active = activeId(cities, stored);
        if (!active.equals(stored)) prefs.edit().putString(KEY_ACTIVE_ID, active).apply();
    }

    static String activeId(List<WeatherModels.City> cities, String requested) {
        for (WeatherModels.City city : cities) if (city.id.equals(requested)) return requested;
        return cities.get(0).id;
    }

    static synchronized WeatherModels.City activeCity(Context context) {
        List<WeatherModels.City> all = cities(context);
        String activeId = prefs(context).getString(KEY_ACTIVE_ID, "");
        for (WeatherModels.City city : all) if (city.id.equals(activeId)) return city;
        return all.get(0);
    }

    static synchronized void setActiveCity(Context context, String cityId) {
        SharedPreferences prefs = prefs(context);
        String selected = activeId(cities(context), cityId);
        if (!selected.equals(cityId)) return;
        prefs.edit()
                .putString(KEY_ACTIVE_ID, selected)
                .putLong(KEY_REVISION, System.currentTimeMillis())
                .apply();
    }

    static synchronized void addOrPromoteCity(Context context, WeatherModels.City city, boolean prepend) {
        List<WeatherModels.City> saved = cities(context);
        String active = prefs(context).getString(KEY_ACTIVE_ID, "");
        saveCities(context, withCity(saved, active, city, prepend), city.id);
    }

    static List<WeatherModels.City> withCity(List<WeatherModels.City> saved, String active,
                                            WeatherModels.City city, boolean prepend) {
        List<WeatherModels.City> list = new ArrayList<>(saved);
        list.removeIf(existing -> existing.id.equals(city.id)
                || Math.abs(existing.lat - city.lat) < 0.08 && Math.abs(existing.lon - city.lon) < 0.08);
        // Keep the new city and the current city. At capacity, replace the last other saved city.
        while (list.size() >= MAX_CITIES) {
            int last = list.size() - 1;
            list.remove(list.get(last).id.equals(active) ? last - 1 : last);
        }
        if (prepend) list.add(0, city);
        else list.add(city);
        return list;
    }

    static synchronized void removeCity(Context context, String cityId) {
        List<WeatherModels.City> list = new ArrayList<>(cities(context));
        if (list.size() <= 1 || !list.removeIf(city -> city.id.equals(cityId))) return;
        saveCities(context, list, activeId(list, prefs(context).getString(KEY_ACTIVE_ID, "")));
    }

    static boolean useFahrenheit(Context context) {
        if (!prefs(context).contains(KEY_FAHRENHEIT)) {
            String country = Locale.getDefault().getCountry();
            return "US".equalsIgnoreCase(country);
        }
        return prefs(context).getBoolean(KEY_FAHRENHEIT, false);
    }

    static void setUseFahrenheit(Context context, boolean fahrenheit) {
        prefs(context).edit()
                .putBoolean(KEY_FAHRENHEIT, fahrenheit)
                .putLong(KEY_REVISION, System.currentTimeMillis())
                .apply();
    }

    static boolean hasAutoLocatedOnce(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_LOCATED_ONCE, false);
    }

    static void markAutoLocated(Context context) {
        prefs(context).edit().putBoolean(KEY_AUTO_LOCATED_ONCE, true).apply();
    }

    static WeatherModels.WeatherData cachedWeather(Context context, String cityId) {
        String raw = prefs(context).getString("cache_" + cityId, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return WeatherModels.WeatherData.fromJson(new JSONObject(raw));
        } catch (Exception ignored) {
            return null;
        }
    }

    static void saveWeather(Context context, WeatherModels.WeatherData data) {
        try {
            prefs(context).edit()
                    .putString("cache_" + data.cityId, data.toJson().toString())
                    .putLong(KEY_REVISION, System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) {
        }
    }
}
