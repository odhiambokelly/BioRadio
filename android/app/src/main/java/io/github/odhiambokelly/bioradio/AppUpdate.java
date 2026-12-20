package io.github.odhiambokelly.bioradio;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds a newer BioRadio on GitHub, downloads it and opens Android's installer.
 * Android always asks the user to confirm an install; the app cannot install silently.
 * Each release is tagged apk-1.0.N, where N is the same number as the app's version code.
 */
public final class AppUpdate {

    static final String LATEST_API = "https://api.github.com/repos/odhiambokelly/BioRadio/releases/latest";
    static final String APK_URL = "https://github.com/odhiambokelly/BioRadio/releases/latest/download/BioRadio.apk";
    private static final Pattern TAG = Pattern.compile("\"tag_name\"\\s*:\\s*\"apk-1\\.0\\.(\\d+)\"");

    private AppUpdate() {}

    public interface CheckCallback {
        /** newer = true when a newer version is available; error = null when the check worked. */
        void result(int latestCode, boolean newer, String error);
    }

    public interface DownloadCallback {
        void done(File apk, String error);
    }

    public static int installedCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    public static void check(final Context c, final Handler main, final CheckCallback cb) {
        new Thread(() -> {
            int latest = 0;
            String error = null;
            try {
                Matcher m = TAG.matcher(readText(LATEST_API));
                if (m.find()) latest = Integer.parseInt(m.group(1));
                else error = "Could not read the latest version.";
            } catch (IOException | RuntimeException e) {
                error = "No connection, so the update check could not run.";
            }
            final int found = latest;
            final String err = error;
            final boolean newer = err == null && found > installedCode(c);
            main.post(() -> cb.result(found, newer, err));
        }).start();
    }

    public static void download(final Context c, final Handler main, final DownloadCallback cb) {
        new Thread(() -> {
            File dir = new File(c.getCacheDir(), "updates");
            File out = new File(dir, "BioRadio.apk");
            String error = null;
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder");
                HttpURLConnection conn = open(APK_URL);
                try (InputStream in = conn.getInputStream(); OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                } finally {
                    conn.disconnect();
                }
            } catch (IOException | RuntimeException e) {
                error = "The download did not finish. Check your connection and try again.";
            }
            final String err = error;
            main.post(() -> cb.done(err == null ? out : null, err));
        }).start();
    }

    /**
     * Opens the installer. Returns false if the user first has to allow installs from BioRadio
     * (Android opens that setting for them); they then tap Update again.
     */
    public static boolean install(Activity a, File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return false;
        }
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".updates", apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        a.startActivity(i);
        return true;
    }

    private static HttpURLConnection open(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "BioRadio-app");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        return c;
    }

    private static String readText(String address) throws IOException {
        HttpURLConnection c = open(address);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), "UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
