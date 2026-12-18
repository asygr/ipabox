// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persists virtual GPS location settings, active coordinate, map tile preference, and saved
 * favorite locations for iOS CLLocationManager bridging.
 */
public final class MockLocationStore {
    public static final int MAP_AMAP = 0;
    public static final int MAP_OSM = 1;

    private static final String PREFS = "ipabox_mock_location";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_LAT = "latitude";
    private static final String KEY_LNG = "longitude";
    private static final String KEY_ALT = "altitude";
    private static final String KEY_LABEL = "label";
    private static final String KEY_JITTER = "jitter";
    private static final String KEY_MAP_PROVIDER = "map_provider";
    private static final String KEY_FAVORITES = "favorites_json";
    private static final String KEY_FAVORITES_SEEDED = "favorites_seeded";

    public static final class SavedPlace {
        public final String name;
        public final double lat;
        public final double lng;
        public final float alt;

        public SavedPlace(String name, double lat, double lng, float alt) {
            this.name = name != null ? name : "";
            this.lat = clampLat(lat);
            this.lng = clampLng(lng);
            this.alt = Float.isNaN(alt) ? 0f : alt;
        }
    }

    private MockLocationStore() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static double clampLat(double lat) {
        if (Double.isNaN(lat) || Double.isInfinite(lat)) return 39.9042;
        return Math.max(-90.0, Math.min(90.0, lat));
    }

    public static double clampLng(double lng) {
        if (Double.isNaN(lng) || Double.isInfinite(lng)) return 116.4074;
        return Math.max(-180.0, Math.min(180.0, lng));
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static double getLatitude(Context c) {
        return clampLat(Double.longBitsToDouble(
                prefs(c).getLong(KEY_LAT, Double.doubleToRawLongBits(39.9042))));
    }

    public static double getLongitude(Context c) {
        return clampLng(Double.longBitsToDouble(
                prefs(c).getLong(KEY_LNG, Double.doubleToRawLongBits(116.4074))));
    }

    public static float getAltitude(Context c) {
        return prefs(c).getFloat(KEY_ALT, 43.0f);
    }

    public static String getLabel(Context c) {
        String s = prefs(c).getString(KEY_LABEL, null);
        if (s != null && !s.trim().isEmpty()) return s;
        return c.getString(R.string.mock_loc_default_label);
    }

    public static void setLocation(Context c, double lat, double lng, float alt, String label) {
        prefs(c).edit()
                .putLong(KEY_LAT, Double.doubleToRawLongBits(clampLat(lat)))
                .putLong(KEY_LNG, Double.doubleToRawLongBits(clampLng(lng)))
                .putFloat(KEY_ALT, Float.isNaN(alt) ? 0f : alt)
                .putString(KEY_LABEL, label != null ? label.trim() : "")
                .apply();
    }

    public static boolean isJitterEnabled(Context c) {
        return prefs(c).getBoolean(KEY_JITTER, true);
    }

    public static void setJitterEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(KEY_JITTER, enabled).apply();
    }

    public static int getMapProvider(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains(KEY_MAP_PROVIDER)) {
            int val = p.getInt(KEY_MAP_PROVIDER, MAP_AMAP);
            return val == MAP_OSM ? MAP_OSM : MAP_AMAP;
        }
        String lang = Locale.getDefault().getLanguage();
        return "zh".equalsIgnoreCase(lang) ? MAP_AMAP : MAP_OSM;
    }

    public static void setMapProvider(Context c, int provider) {
        prefs(c).edit().putInt(KEY_MAP_PROVIDER, provider == MAP_OSM ? MAP_OSM : MAP_AMAP).apply();
    }

    public static synchronized List<SavedPlace> getFavorites(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(KEY_FAVORITES_SEEDED, false)) {
            List<SavedPlace> seeds = defaultFavorites();
            saveFavoritesLocked(p, seeds);
            p.edit().putBoolean(KEY_FAVORITES_SEEDED, true).apply();
            return seeds;
        }
        String raw = p.getString(KEY_FAVORITES, "[]");
        List<SavedPlace> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                list.add(new SavedPlace(
                        o.optString("name", ""),
                        o.optDouble("lat", 0.0),
                        o.optDouble("lng", 0.0),
                        (float) o.optDouble("alt", 15.0)
                ));
            }
        } catch (JSONException ignored) { }
        return list;
    }

    public static synchronized void addFavorite(Context c, SavedPlace place) {
        if (place == null || place.name.trim().isEmpty()) return;
        List<SavedPlace> list = getFavorites(c);
        list.add(0, place);
        saveFavoritesLocked(prefs(c), list);
    }

    public static synchronized void removeFavorite(Context c, int index) {
        List<SavedPlace> list = getFavorites(c);
        if (index < 0 || index >= list.size()) return;
        list.remove(index);
        saveFavoritesLocked(prefs(c), list);
    }

    private static void saveFavoritesLocked(SharedPreferences p, List<SavedPlace> list) {
        JSONArray arr = new JSONArray();
        for (SavedPlace sp : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", sp.name);
                o.put("lat", sp.lat);
                o.put("lng", sp.lng);
                o.put("alt", sp.alt);
                arr.put(o);
            } catch (JSONException ignored) { }
        }
        p.edit().putString(KEY_FAVORITES, arr.toString()).apply();
    }

    private static List<SavedPlace> defaultFavorites() {
        List<SavedPlace> seeds = new ArrayList<>();
        seeds.add(new SavedPlace("北京 · 天安门", 39.9087, 116.3975, 43f));
        seeds.add(new SavedPlace("上海 · 外滩", 31.2397, 121.4900, 12f));
        seeds.add(new SavedPlace("深圳 · 市民中心", 22.5431, 114.0579, 20f));
        seeds.add(new SavedPlace("香港 · 中环", 22.2819, 114.1583, 18f));
        seeds.add(new SavedPlace("台北 · 101", 25.0339, 121.5645, 25f));
        seeds.add(new SavedPlace("Tokyo · Shibuya", 35.6595, 139.7004, 35f));
        seeds.add(new SavedPlace("Singapore · Marina Bay", 1.2868, 103.8545, 10f));
        seeds.add(new SavedPlace("Cupertino · Apple Park", 37.3346, -122.0090, 62f));
        return seeds;
    }
}
