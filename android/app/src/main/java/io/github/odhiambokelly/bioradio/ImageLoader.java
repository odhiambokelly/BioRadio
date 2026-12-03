package io.github.odhiambokelly.bioradio;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloads station logos (about 4 KB each) in the background and keeps them in memory. */
public final class ImageLoader {

    public interface Callback {
        void onImage(Bitmap bitmap);
    }

    private static final ImageLoader INSTANCE = new ImageLoader();

    public static ImageLoader get() {
        return INSTANCE;
    }

    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private ImageLoader() {}

    /** Calls back on the main thread. Does nothing if the logo cannot be loaded (the initials stay). */
    public void load(final String url, final Callback callback) {
        Bitmap hit = cache.get(url);
        if (hit != null) {
            callback.onImage(hit);
            return;
        }
        pool.execute(() -> {
            Bitmap bitmap = fetch(url);
            if (bitmap != null) {
                cache.put(url, bitmap);
                main.post(() -> callback.onImage(bitmap));
            }
        });
    }

    private static Bitmap fetch(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(true);
            try (InputStream in = c.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
