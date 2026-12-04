package io.github.odhiambokelly.bioradio;

import android.content.Context;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The station list. It starts from the copy built into the app and is replaced by the
 * latest list from the website when the user taps Refresh (or when the app opens).
 */
public final class Catalog {

    /** The latest list, published by the website next to index.html. */
    static final String LIST_URL = "https://odhiambokelly.github.io/BioRadio/app-stations.json";
    private static final String CACHE_FILE = "stations.json";
    private static final int MIN_STATIONS = 50;   // refuse a list that looks broken

    private static List<Station> stations;
    private static Map<String, Station> byKey;

    private Catalog() {}

    public interface RefreshCallback {
        /** count = number of stations now in use; error = null when it worked. */
        void done(int count, String error);
    }

    public static synchronized List<Station> all(Context context) {
        if (stations == null) {
            List<Station> loaded = null;
            File cache = new File(context.getFilesDir(), CACHE_FILE);
            if (cache.exists()) {
                try (InputStream in = new java.io.FileInputStream(cache)) {
                    loaded = parse(in);
                } catch (IOException | RuntimeException e) {
                    loaded = null;   // damaged cache: fall back to the built-in list
                }
            }
            if (loaded == null || loaded.size() < MIN_STATIONS) loaded = bundled(context);
            setList(loaded);
        }
        return stations;
    }

    /** The list built into the app (used for one-time migration of saved favourites). */
    public static List<Station> bundled(Context context) {
        try (InputStream in = context.getAssets().open("stations.json")) {
            return parse(in);
        } catch (IOException e) {
            throw new RuntimeException("Could not read stations.json", e);
        }
    }

    private static synchronized void setList(List<Station> list) {
        stations = Collections.unmodifiableList(list);
        Map<String, Station> map = new HashMap<>();
        for (Station s : list) map.put(s.key, s);
        byKey = map;
    }

    public static Station byKey(Context context, String key) {
        all(context);
        return byKey.get(key);
    }

    /** Finds a station from its media id ("st:<key>"). Returns null if unknown. */
    public static Station byMediaId(Context context, String mediaId) {
        if (mediaId == null || !mediaId.startsWith("st:")) return null;
        return byKey(context, mediaId.substring(3));
    }

    /** Downloads the latest list in the background, then calls back on the main thread. */
    public static void refresh(final Context context, final Handler main, final RefreshCallback callback) {
        new Thread(() -> {
            int count = 0;
            String error = null;
            try {
                byte[] body = download(LIST_URL);
                List<Station> fresh = parse(new java.io.ByteArrayInputStream(body));
                if (fresh.size() < MIN_STATIONS) throw new IOException("list too short");
                File cache = new File(context.getFilesDir(), CACHE_FILE);
                try (OutputStream out = new FileOutputStream(cache)) {
                    out.write(body);
                }
                setList(fresh);
                count = fresh.size();
            } catch (IOException | RuntimeException e) {
                error = "No connection, or the list could not be read. Your current list is still in use.";
            }
            final int c = count;
            final String err = error;
            main.post(() -> callback.done(c, err));
        }).start();
    }

    private static byte[] download(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return buf.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static List<Station> parse(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
        }
        List<Station> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Station(
                        o.getString("country"), o.getString("cc"), o.getString("name"),
                        str(o, "genre"), str(o, "freq"), o.getString("url"),
                        str(o, "low"), str(o, "logo"), str(o, "art"),
                        o.isNull("kbps") ? 0 : o.optInt("kbps", 0)));
            }
        } catch (JSONException e) {
            throw new IOException("bad station list", e);
        }
        return out;
    }

    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? null : o.optString(key, null);
    }
}
