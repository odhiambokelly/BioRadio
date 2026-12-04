package io.github.odhiambokelly.bioradio;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The full station list, read once from the app's assets. */
public final class Catalog {
    private static List<Station> stations;

    private Catalog() {}

    public static synchronized List<Station> all(Context context) {
        if (stations != null) return stations;
        List<Station> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                context.getAssets().open("stations.json"), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Station(i,
                        o.getString("country"), o.getString("cc"), o.getString("name"),
                        str(o, "genre"), str(o, "freq"), o.getString("url"),
                        str(o, "low"), str(o, "logo"), o.isNull("kbps") ? 0 : o.optInt("kbps", 0), str(o, "art")));
            }
        } catch (IOException | JSONException e) {
            throw new RuntimeException("Could not read stations.json", e);
        }
        stations = Collections.unmodifiableList(out);
        return stations;
    }

    /** Finds a station from its media id ("st:12"). Returns null if unknown. */
    public static Station byMediaId(Context context, String mediaId) {
        if (mediaId == null || !mediaId.startsWith("st:")) return null;
        try {
            int i = Integer.parseInt(mediaId.substring(3));
            List<Station> all = all(context);
            return i >= 0 && i < all.size() ? all.get(i) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? null : o.optString(key, null);
    }
}
