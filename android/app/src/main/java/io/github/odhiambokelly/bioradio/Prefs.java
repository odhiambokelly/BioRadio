package io.github.odhiambokelly.bioradio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Saved history, favourites and settings on this phone. */
public final class Prefs {
    private static final String FILE = "bioradio";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_FAVS = "favourites";
    private static final String KEY_DATA_SAVER = "data_saver";
    private static final String KEY_NOTIFY_OFFLINE = "notify_offline";
    private static final String KEY_AUTO_SKIP = "auto_skip";
    private static final int HISTORY_MAX = 50;

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---- History: most recent first, no repeats ----

    public static List<Integer> history(Context c) {
        List<Integer> out = new ArrayList<>();
        for (String s : p(c).getString(KEY_HISTORY, "").split(",")) {
            try { if (!s.isEmpty()) out.add(Integer.parseInt(s)); } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    public static void addHistory(Context c, int stationIndex) {
        List<Integer> list = history(c);
        list.remove(Integer.valueOf(stationIndex));
        list.add(0, stationIndex);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < HISTORY_MAX; i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        p(c).edit().putString(KEY_HISTORY, sb.toString()).apply();
    }

    public static void clearHistory(Context c) {
        p(c).edit().remove(KEY_HISTORY).apply();
    }

    // ---- Favourites ----

    public static Set<Integer> favourites(Context c) {
        Set<Integer> out = new HashSet<>();
        for (String s : p(c).getStringSet(KEY_FAVS, new HashSet<String>())) {
            try { out.add(Integer.parseInt(s)); } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    /** Returns true if the station is now a favourite. */
    public static boolean toggleFavourite(Context c, int stationIndex) {
        Set<Integer> favs = favourites(c);
        boolean nowOn = !favs.contains(stationIndex);
        if (nowOn) favs.add(stationIndex); else favs.remove(stationIndex);
        Set<String> asStrings = new HashSet<>();
        for (Integer i : favs) asStrings.add(String.valueOf(i));
        p(c).edit().putStringSet(KEY_FAVS, asStrings).apply();
        return nowOn;
    }

    // ---- Settings ----

    public static boolean dataSaver(Context c) { return p(c).getBoolean(KEY_DATA_SAVER, false); }
    public static void setDataSaver(Context c, boolean on) { p(c).edit().putBoolean(KEY_DATA_SAVER, on).apply(); }

    public static boolean notifyOffline(Context c) { return p(c).getBoolean(KEY_NOTIFY_OFFLINE, false); }
    public static void setNotifyOffline(Context c, boolean on) { p(c).edit().putBoolean(KEY_NOTIFY_OFFLINE, on).apply(); }

    /** When a station is offline, go to the next one automatically. */
    public static boolean autoSkip(Context c) { return p(c).getBoolean(KEY_AUTO_SKIP, true); }
}
