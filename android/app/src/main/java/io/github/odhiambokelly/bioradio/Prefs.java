package io.github.odhiambokelly.bioradio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Saved history, favourites and settings on this phone. Stations are saved by their key. */
public final class Prefs {
    private static final String FILE = "bioradio";
    private static final String KEY_HISTORY = "history_keys";
    private static final String KEY_FAVS = "favourite_keys";
    private static final String KEY_MIGRATED = "keys_migrated";
    // older versions saved station numbers under these names
    private static final String OLD_HISTORY = "history";
    private static final String OLD_FAVS = "favourites";
    private static final String KEY_DATA_SAVER = "data_saver";
    private static final String KEY_NOTIFY_OFFLINE = "notify_offline";
    private static final String KEY_AUTO_SKIP = "auto_skip";
    private static final int HISTORY_MAX = 50;

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Converts saved station numbers to station keys, once, using the list built into the app. */
    private static void migrateIfNeeded(Context c) {
        SharedPreferences sp = p(c);
        if (sp.getBoolean(KEY_MIGRATED, false)) return;
        List<Station> bundled = Catalog.bundled(c);
        List<String> hist = new ArrayList<>();
        for (String s : sp.getString(OLD_HISTORY, "").split(",")) {
            try {
                int i = Integer.parseInt(s);
                if (i >= 0 && i < bundled.size()) hist.add(bundled.get(i).key);
            } catch (NumberFormatException ignored) {}
        }
        Set<String> favs = new HashSet<>();
        for (String s : sp.getStringSet(OLD_FAVS, new HashSet<String>())) {
            try {
                int i = Integer.parseInt(s);
                if (i >= 0 && i < bundled.size()) favs.add(bundled.get(i).key);
            } catch (NumberFormatException ignored) {}
        }
        sp.edit()
                .putString(KEY_HISTORY, join(hist))
                .putStringSet(KEY_FAVS, favs)
                .putBoolean(KEY_MIGRATED, true)
                .apply();
    }

    private static String join(List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size() && i < HISTORY_MAX; i++) {
            if (i > 0) sb.append(',');
            sb.append(keys.get(i));
        }
        return sb.toString();
    }

    // ---- History: most recent first, no repeats ----

    public static List<String> history(Context c) {
        migrateIfNeeded(c);
        List<String> out = new ArrayList<>();
        for (String s : p(c).getString(KEY_HISTORY, "").split(",")) {
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public static void addHistory(Context c, String stationKey) {
        List<String> list = history(c);
        list.remove(stationKey);
        list.add(0, stationKey);
        p(c).edit().putString(KEY_HISTORY, join(list)).apply();
    }

    public static void clearHistory(Context c) {
        p(c).edit().remove(KEY_HISTORY).apply();
    }

    // ---- Favourites ----

    public static Set<String> favourites(Context c) {
        migrateIfNeeded(c);
        return new HashSet<>(p(c).getStringSet(KEY_FAVS, new HashSet<String>()));
    }

    /** Returns true if the station is now a favourite. */
    public static boolean toggleFavourite(Context c, String stationKey) {
        Set<String> favs = favourites(c);
        boolean nowOn = !favs.contains(stationKey);
        if (nowOn) favs.add(stationKey); else favs.remove(stationKey);
        p(c).edit().putStringSet(KEY_FAVS, favs).apply();
        return nowOn;
    }

    // ---- Last station, so the car can resume it ----
    public static void saveLastStation(Context c, Station s, boolean wasPlaying) {
        p(c).edit()
                .putString("last_key", s.key)
                .putString("last_name", s.name)
                .putString("last_url", s.url)
                .putString("last_logo", s.logo)
                .putBoolean("was_playing", wasPlaying)
                .putLong("last_played_at", System.currentTimeMillis())
                .apply();
    }

    /** The last station played, or null if none. Uses the current list when the station is still there. */
    public static Station lastStation(Context c) {
        SharedPreferences sp = p(c);
        String key = sp.getString("last_key", null);
        if (key == null) return null;
        Station now = Catalog.byKey(c, key);
        if (now != null) return now;
        String url = sp.getString("last_url", null);
        if (url == null) return null;
        return new Station("", "", sp.getString("last_name", "BioRadio"), null, null, url, null,
                sp.getString("last_logo", null), null, 0);
    }

    public static boolean wasPlaying(Context c) { return p(c).getBoolean("was_playing", false); }

    // ---- Settings ----

    public static boolean dataSaver(Context c) { return p(c).getBoolean(KEY_DATA_SAVER, false); }
    public static void setDataSaver(Context c, boolean on) { p(c).edit().putBoolean(KEY_DATA_SAVER, on).apply(); }

    public static boolean notifyOffline(Context c) { return p(c).getBoolean(KEY_NOTIFY_OFFLINE, false); }
    public static void setNotifyOffline(Context c, boolean on) { p(c).edit().putBoolean(KEY_NOTIFY_OFFLINE, on).apply(); }

    /** When a station is offline, go to the next one automatically. */
    public static boolean autoSkip(Context c) { return p(c).getBoolean(KEY_AUTO_SKIP, true); }
}
