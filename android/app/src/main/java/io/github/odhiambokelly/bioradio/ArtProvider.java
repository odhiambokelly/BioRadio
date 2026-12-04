package io.github.odhiambokelly.bioradio;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Serves the station artwork bundled in assets/art/ (bright 512 x 512 images made for car screens)
 * as content:// addresses. Android Auto only shows browse-list pictures from content:// or
 * android.resource:// addresses, and bundled files show instantly, even with no signal.
 * Read-only: it only hands out these public station logos.
 */
public final class ArtProvider extends ContentProvider {

    static final String AUTHORITY = "io.github.odhiambokelly.bioradio.art";

    /** The content:// address of a bundled artwork file, such as "ke-mayian-fm.webp". */
    static Uri uriFor(String file) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(file).build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public AssetFileDescriptor openAssetFile(@NonNull Uri uri, @NonNull String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || !name.matches("[a-z0-9-]+\\.webp")) throw new FileNotFoundException(String.valueOf(uri));
        try {
            //noinspection ConstantConditions
            return getContext().getAssets().openFd("art/" + name);
        } catch (IOException e) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return "image/webp";
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        return 0;
    }
}
