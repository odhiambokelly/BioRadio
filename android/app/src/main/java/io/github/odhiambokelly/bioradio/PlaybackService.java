package io.github.odhiambokelly.bioradio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plays BioRadio stations in the background and exposes them to:
 * the lock screen, Bluetooth, the car's steering wheel buttons and Android Auto.
 *
 * Low power: the player keeps only a few seconds of audio buffered, asks the phone to stay
 * awake for the network only (not the whole CPU), and does no screen work while in the background.
 */
public class PlaybackService extends MediaLibraryService {

    private static final String ROOT = "root";
    private static final String FOLDER_HISTORY = "history";
    private static final String FOLDER_FAVOURITES = "favourites";
    private static final String FOLDER_COUNTRIES = "countries";
    private static final String COUNTRY_PREFIX = "country:";

    static final String CHANNEL_OFFLINE = "station_status";
    private static final int OFFLINE_NOTIFICATION_BASE = 2000;
    private static final int MAX_RETRIES = 8;   // a car can lose signal for a minute in a tunnel

    private ExoPlayer exo;
    private MediaLibrarySession session;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private volatile Station current;
    /** True while the user wants audio (set by play, cleared by pause). Saved so the car can resume it. */
    private volatile boolean wantPlaying;
    private int attempts;
    private boolean historyLogged;
    /** Stations that failed in this session. They are skipped by next/previous until they play again. */
    private final Set<String> offline = new HashSet<>();

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();

        exo = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), /* handleAudioFocus= */ true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(15000, 30000, 2500, 5000)   // ~15 s cushion so short signal drops do not pause the car radio
                        .build())
                .build();

        exo.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                Station s = current;
                if (state == Player.STATE_READY && s != null) {
                    attempts = 0;
                    offline.remove(s.key);
                    if (!historyLogged) {
                        Prefs.addHistory(PlaybackService.this, s.key);
                        historyLogged = true;
                    }
                }
                // A live stream that closes cleanly reports "ended", not an error. Reconnect while the user still wants audio.
                if (state == Player.STATE_ENDED && s != null && exo.getPlayWhenReady() && attempts < MAX_RETRIES) {
                    attempts++;
                    handler.postDelayed(() -> {
                        if (current == s) {
                            exo.prepare();
                            exo.play();
                        }
                    }, Math.min(2000L * attempts, 15000L));
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                final Station failed = current;
                if (failed == null) return;
                if (attempts < MAX_RETRIES) {
                    attempts++;
                    handler.postDelayed(() -> {
                        if (current == failed) {
                            exo.prepare();
                            exo.play();
                        }
                    }, Math.min(2000L * attempts, 15000L));
                    return;
                }
                offline.add(failed.key);
                if (Prefs.notifyOffline(PlaybackService.this)) notifyOffline(failed);
                if (Prefs.autoSkip(PlaybackService.this)) {
                    handler.postDelayed(() -> { if (current == failed) step(1); }, 1500);
                }
            }
        });

        // The session sees this wrapper. Next/previous (steering wheel, lock screen, Android Auto)
        // move between stations instead of between items in a playlist.
        Player sessionPlayer = new ForwardingPlayer(exo) {
            @Override public void play() { wantPlaying = true; super.play(); saveLast(); }
             public void pause() { wantPlaying = false; super.pause(); saveLast(); }
             public void seekToNext() { step(1); }
            @Override public void seekToNextMediaItem() { step(1); }
            @Override public void seekToPrevious() { step(-1); }
            @Override public void seekToPreviousMediaItem() { step(-1); }
            @Override public boolean hasNextMediaItem() { return true; }
            @Override public boolean hasPreviousMediaItem() { return true; }

            @Override
            public Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon()
                        .add(COMMAND_SEEK_TO_NEXT).add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                        .add(COMMAND_SEEK_TO_PREVIOUS).add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .build();
            }

            @Override
            public boolean isCommandAvailable(int command) {
                if (command == COMMAND_SEEK_TO_NEXT || command == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                        || command == COMMAND_SEEK_TO_PREVIOUS || command == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) {
                    return true;
                }
                return super.isCommandAvailable(command);
            }
        };

        session = new MediaLibrarySession.Builder(this, sessionPlayer, new LibraryCallback())
                .setId("bioradio")
                .build();
    }

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onDestroy() {
        saveLast();
        handler.removeCallbacksAndMessages(null);
        session.release();
        exo.release();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- playback

    /** Moves to the next (+1) or previous (-1) station that is not known to be offline. */
    void step(int direction) {
        List<Station> all = Catalog.all(this);
        if (all.isEmpty()) return;
        int start = 0;
        for (int i = 0; current != null && i < all.size(); i++) {
            if (all.get(i).key.equals(current.key)) { start = i; break; }
        }
        for (int i = 1; i <= all.size(); i++) {
            int idx = ((start + direction * i) % all.size() + all.size()) % all.size();
            if (!offline.contains(all.get(idx).key)) {
                play(all.get(idx));
                return;
            }
        }
    }

    private void play(Station s) {
        current = s;
        attempts = 0;
        historyLogged = false;
        wantPlaying = true;
        saveLast();
        exo.setMediaItem(itemFor(s));
        exo.prepare();
        exo.play();
    }

    private MediaItem itemFor(Station s) {
        String uri = (Prefs.dataSaver(this) && s.low != null) ? s.low : s.url;
        return new MediaItem.Builder()
                .setMediaId(s.mediaId())
                .setUri(uri)
                .setMediaMetadata(metadata(s, true))
                .build();
    }

    private static MediaMetadata metadata(Station s, boolean playable) {
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .setTitle(s.name)
                .setArtist(s.country + (s.freq != null ? " · " + s.freq : ""))
                .setGenre(s.genre)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .setIsPlayable(playable)
                .setIsBrowsable(false);
        // Bundled 512 x 512 artwork: sharp and bright on car screens, works offline, and Android Auto
        // can show it in its lists (it only loads content:// pictures there). Web logo as a fallback.
        if (s.art != null) b.setArtworkUri(ArtProvider.uriFor(s.art));
        else if (s.logo != null) b.setArtworkUri(Uri.parse(s.logo));
        return b.build();
    }

    private static MediaItem folder(String id, String title, int type) {
        return new MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(title)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(type)
                        .build())
                .build();
    }

    // ------------------------------------------------------- Android Auto menu

    private ImmutableList<MediaItem> children(String parentId) {
        List<Station> all = Catalog.all(this);
        List<MediaItem> out = new ArrayList<>();
        if (ROOT.equals(parentId)) {
            out.add(folder(FOLDER_HISTORY, "Recently played", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS));
            out.add(folder(FOLDER_FAVOURITES, "Favourites", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS));
            out.add(folder(FOLDER_COUNTRIES, "All countries", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED));
        } else if (FOLDER_HISTORY.equals(parentId)) {
            for (String k : Prefs.history(this)) {
                Station s = Catalog.byKey(this, k);
                if (s != null) out.add(stationItem(s));
            }
        } else if (FOLDER_FAVOURITES.equals(parentId)) {
            Set<String> favs = Prefs.favourites(this);
            for (Station s : all) {
                if (favs.contains(s.key)) out.add(stationItem(s));
            }
        } else if (FOLDER_COUNTRIES.equals(parentId)) {
            Map<String, String> countries = new LinkedHashMap<>();
            for (Station s : all) countries.putIfAbsent(s.cc, s.country);
            for (Map.Entry<String, String> e : countries.entrySet()) {
                out.add(folder(COUNTRY_PREFIX + e.getKey(), e.getValue(), MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS));
            }
        } else if (parentId != null && parentId.startsWith(COUNTRY_PREFIX)) {
            String cc = parentId.substring(COUNTRY_PREFIX.length());
            for (Station s : all) {
                if (s.cc.equals(cc)) out.add(stationItem(s));
            }
        }
        return ImmutableList.copyOf(out);
    }

    private static MediaItem stationItem(Station s) {
        return new MediaItem.Builder()
                .setMediaId(s.mediaId())
                .setMediaMetadata(metadata(s, true))
                .build();
    }

    private void saveLast() {
        Station s = current;
        if (s != null) Prefs.saveLastStation(this, s, wantPlaying);
    }

    private final class LibraryCallback implements MediaLibraryService.MediaLibrarySession.Callback {

        /** Android Auto asks for the last station when the car starts. Resume it only if it was playing. */
        
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                MediaSession mediaSession, MediaSession.ControllerInfo controller) {
            Station last = Prefs.lastStation(PlaybackService.this);
            if (last == null || !Prefs.wasPlaying(PlaybackService.this)) {
                return Futures.immediateFailedFuture(new UnsupportedOperationException("nothing to resume"));
            }
            current = last;
            attempts = 0;
            historyLogged = false;
            wantPlaying = true;
            return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                    Collections.singletonList(itemFor(last)), 0, 0L));
        }


        @Override
        public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(
                MediaLibrarySession session, MediaSession.ControllerInfo browser,
                @Nullable MediaLibraryService.LibraryParams params) {
            return Futures.immediateFuture(LibraryResult.ofItem(
                    folder(ROOT, "BioRadio", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED), params));
        }

        @Override
        public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
                MediaLibrarySession session, MediaSession.ControllerInfo browser, String parentId,
                int page, int pageSize, @Nullable MediaLibraryService.LibraryParams params) {
            return Futures.immediateFuture(LibraryResult.ofItemList(children(parentId), params));
        }

        @Override
        public ListenableFuture<List<MediaItem>> onAddMediaItems(
                MediaSession mediaSession, MediaSession.ControllerInfo controller, List<MediaItem> mediaItems) {
            List<MediaItem> resolved = new ArrayList<>();
            for (MediaItem m : mediaItems) {
                Station s = Catalog.byMediaId(PlaybackService.this, m.mediaId);
                resolved.add(s == null ? m : itemFor(s));
            }
            return Futures.immediateFuture(resolved);
        }

        @Override
        public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
                MediaSession mediaSession, MediaSession.ControllerInfo controller,
                List<MediaItem> mediaItems, int startIndex, long startPositionMs) {
            List<MediaItem> resolved = new ArrayList<>();
            for (MediaItem m : mediaItems) {
                Station s = Catalog.byMediaId(PlaybackService.this, m.mediaId);
                if (s != null) {
                    current = s;
                    attempts = 0;
                    historyLogged = false;
                    resolved.add(itemFor(s));
                } else {
                    resolved.add(m);
                }
            }
            return Futures.immediateFuture(
                    new MediaSession.MediaItemsWithStartPosition(resolved, startIndex, startPositionMs));
        }
    }

    // ------------------------------------------------------------ notifications

    private void createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL_OFFLINE,
                getString(R.string.channel_offline), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.channel_offline_desc));
        nm.createNotificationChannel(ch);
    }

    private void notifyOffline(Station s) {
        Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new NotificationCompat.Builder(this, CHANNEL_OFFLINE)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(getString(R.string.offline_title))
                .setContentText(s.name + " is not playing right now" + (Prefs.autoSkip(this) ? ". Moving to the next station." : "."))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE))
                .notify(OFFLINE_NOTIFICATION_BASE + s.key.hashCode() % 1000, n);
    }
}
