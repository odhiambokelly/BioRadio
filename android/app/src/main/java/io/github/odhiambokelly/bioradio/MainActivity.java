package io.github.odhiambokelly.bioradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.app.ActivityCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Phone screen: countries with flags, stations with logos, a player bar that opens a full player, settings and sharing. */
public class MainActivity extends Activity {

    private static final int BG = 0xFF0D0F17;
    private static final int CARD = 0xFF171A29;
    private static final int ACCENT = 0xFF7ED321;
    private static final int TEXT = 0xFFF4F5F8;
    private static final int MUTED = 0xFF737889;
    private static final int[] BADGE_COLOURS = {0xFFE74C3C, 0xFF3498DB, 0xFF9B59B6, 0xFF16A085, 0xFFE67E22, 0xFF2C3E50, 0xFFD35400, 0xFF27AE60};
    private static final String SITE = "https://odhiambokelly.github.io/BioRadio/";

    private static final int ROW_HEADER = 0, ROW_STATION = 1, ROW_COUNTRY = 2, ROW_BACK = 3;

    private enum Filter { ALL, COUNTRIES, SLOW_2G, HISTORY, FAVOURITES }

    private static final class Row {
        final int type;
        final String title;
        final String cc;
        final int count;
        final Station station;

        Row(int type, String title, String cc, int count, Station station) {
            this.type = type;
            this.title = title;
            this.cc = cc;
            this.count = count;
            this.station = station;
        }
    }

    private static final class CountryInfo {
        final String name;
        int count;

        CountryInfo(String name) {
            this.name = name;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Bitmap> flags = new HashMap<>();
    private List<Station> all;
    private final List<Row> rows = new ArrayList<>();
    private Set<String> favs = Collections.emptySet();
    private Filter filter = Filter.ALL;
    private String openCountry;

    private ListView list;
    private RowAdapter adapter;
    private final TextView[] filterButtons = new TextView[Filter.values().length];
    private TextView clearHistory;
    private MediaController controller;

    // player bar at the bottom
    private FrameLayout miniLogo;
    private TextView miniName, miniSub, miniPlay;

    // full player, opened from the bar
    private FrameLayout fullView;
    private FrameLayout fullLogo;
    private TextView fullName, fullSub, fullPlay, fullMute, volumePercent;
    private SeekBar volumeBar;
    private float lastVolume = 1f;
    private boolean updatingVolume;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onMediaMetadataChanged(MediaMetadata metadata) {
            updateNow();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updateNow();
        }

        @Override
        public void onVolumeChanged(float volume) {
            showVolume(volume);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        all = Catalog.all(this);

        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(BG);

        LinearLayout root = column();
        root.setPadding(dp(14), dp(14), dp(14), dp(8));

        // header: title and settings button
        LinearLayout header = row();
        LinearLayout titles = column();
        titles.addView(text("BioRadio", 24, ACCENT, true));
        titles.addView(text(all.size() + " free live English radio stations", 13, MUTED, false));
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView settings = pill("⚙");
        settings.setTextSize(18);
        settings.setOnClickListener(v -> showSettings());
        TextView refreshBtn = pill("⟳");
        refreshBtn.setTextSize(18);
        refreshBtn.setOnClickListener(v -> { refreshStations(false); checkForUpdate(false); });
        header.addView(refreshBtn);
        header.addView(settings);
        root.addView(header);

        LinearLayout filters = row();
        filters.setPadding(0, dp(10), 0, dp(6));
        for (Filter f : Filter.values()) {
            TextView t = pill(label(f));
            final Filter chosen = f;
            t.setOnClickListener(v -> {
                filter = chosen;
                if (chosen != Filter.COUNTRIES) openCountry = null;
                refresh();
            });
            filterButtons[f.ordinal()] = t;
            filters.addView(t, weighted());
        }
        root.addView(filters);

        clearHistory = pill("Clear history");
        clearHistory.setOnClickListener(v -> {
            Prefs.clearHistory(this);
            refresh();
        });
        LinearLayout historyRow = row();
        historyRow.setPadding(0, 0, 0, dp(4));
        historyRow.addView(clearHistory);
        root.addView(historyRow);

        adapter = new RowAdapter();
        list = new ListView(this);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        list.setBackgroundColor(BG);
        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> onRowClick(rows.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(miniPlayer());
        screen.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fullView = fullPlayer();
        fullView.setVisibility(View.GONE);
        screen.addView(fullView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(screen);
        refresh();
        connect();
        refreshStations(true);   // quiet check for new stations each time the app opens
        checkForUpdate(true);    // and for a newer app version

        if (Build.VERSION.SDK_INT >= 33) {
            ActivityCompat.requestPermissions(this, new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    @Override
    public void onBackPressed() {
        if (fullView.getVisibility() == View.VISIBLE) {
            fullView.setVisibility(View.GONE);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (controller != null) {
            controller.removeListener(playerListener);
            controller.release();
        }
        super.onDestroy();
    }

    // ----------------------------------------------------------- settings

    private void showSettings() {
        LinearLayout box = column();
        box.setPadding(dp(18), dp(14), dp(18), dp(18));

        LinearLayout top = row();
        top.addView(text("Settings", 18, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        TextView close = text("✕", 20, TEXT, true);
        close.setPadding(dp(10), 0, 0, 0);
        close.setOnClickListener(v -> dialog.dismiss());
        top.addView(close);
        box.addView(top);

        CheckBox dataSaver = new CheckBox(this);
        dataSaver.setText("Data saver: lighter streams where available");
        dataSaver.setTextColor(TEXT);
        dataSaver.setChecked(Prefs.dataSaver(this));
        dataSaver.setOnCheckedChangeListener((CompoundButton b, boolean on) -> Prefs.setDataSaver(this, on));
        box.addView(dataSaver);

        CheckBox notify = new CheckBox(this);
        notify.setText("Tell me when a station goes offline");
        notify.setTextColor(TEXT);
        notify.setChecked(Prefs.notifyOffline(this));
        notify.setOnCheckedChangeListener((CompoundButton b, boolean on) -> {
            Prefs.setNotifyOffline(this, on);
            if (on && Build.VERSION.SDK_INT >= 33) {
                ActivityCompat.requestPermissions(this, new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            }
        });
        box.addView(notify);

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(roundRect(CARD, 16));
        }
    }

    // ----------------------------------------------------------- player link

    private void connect() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        ListenableFuture<MediaController> future = new MediaController.Builder(this, token).buildAsync();
        future.addListener(() -> {
            try {
                controller = future.get();
                controller.addListener(playerListener);
                updateNow();
                showVolume(controller.getVolume());
            } catch (Exception e) {
                miniName.setText("Playback service unavailable");
            }
        }, main::post);
    }

    private void play(Station s) {
        if (controller == null) return;
        controller.setMediaItem(new MediaItem.Builder().setMediaId(s.mediaId()).build());
        controller.prepare();
        controller.play();
    }

    /** The station that is playing (or selected), or null. */
    private Station current() {
        if (controller == null || controller.getCurrentMediaItem() == null) return null;
        return Catalog.byMediaId(this, controller.getCurrentMediaItem().mediaId);
    }

    private void updateNow() {
        if (controller == null) return;
        Station s = current();
        boolean playing = controller.isPlaying();
        if (s == null) {
            miniName.setText("Choose a station");
            miniSub.setText("Tap a station to start listening");
            miniLogo.removeAllViews();
            miniLogo.addView(badge("BR", null, 46));
            fullName.setText("Nothing playing");
            fullSub.setText("Pick a station from the list");
            fullLogo.removeAllViews();
            fullLogo.addView(badge("BR", null, 230));
        } else {
            String sub = s.country + (s.freq != null ? " · " + s.freq : "");
            miniName.setText(s.name);
            miniSub.setText(sub);
            miniLogo.removeAllViews();
            miniLogo.addView(logoView(s, 46));
            fullName.setText(s.name);
            fullSub.setText(sub);
            fullLogo.removeAllViews();
            fullLogo.addView(logoView(s, 230));
        }
        miniPlay.setText(playing ? "❚❚" : "▶");
        fullPlay.setText(playing ? "❚❚" : "▶");
    }

    private void showVolume(float volume) {
        if (volumeBar == null) return;
        int pct = Math.round(volume * 100);
        updatingVolume = true;
        volumeBar.setProgress(pct);
        updatingVolume = false;
        volumePercent.setText(pct + "%");
        fullMute.setText(pct == 0 ? "🔇" : "🔊");
    }

    // ---------------------------------------------------------- player bar

    private LinearLayout miniPlayer() {
        LinearLayout bar = row();
        bar.setBackground(roundRect(CARD, 14));
        bar.setPadding(dp(10), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, 0);
        bar.setLayoutParams(lp);
        bar.setOnClickListener(v -> fullView.setVisibility(View.VISIBLE));

        miniLogo = new FrameLayout(this);
        miniLogo.addView(badge("BR", null, 46));
        bar.addView(miniLogo, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout mid = column();
        mid.setPadding(dp(10), 0, dp(6), 0);
        miniName = text("Choose a station", 14, TEXT, true);
        miniName.setSingleLine(true);
        miniName.setEllipsize(TextUtils.TruncateAt.END);
        miniSub = text("Tap a station to start listening", 12, MUTED, false);
        miniSub.setSingleLine(true);
        miniSub.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(miniName);
        mid.addView(miniSub);
        bar.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniPlay = pill("▶");
        miniPlay.setOnClickListener(v -> togglePlay());
        bar.addView(miniPlay);
        TextView next = pill("⏭");
        next.setOnClickListener(v -> {
            if (controller != null) playRelative(1);
        });
        bar.addView(next);
        return bar;
    }

    /** Next (+1) or previous (-1) station in the catalogue. The app picks the station itself, so this
     *  does not depend on the player reporting that "next" is available. */
    private void playRelative(int direction) {
        if (controller == null || all.isEmpty()) return;
        Station s = current();
        int n = all.size();
        int base = 0;
        if (s != null) for (int i = 0; i < n; i++) if (all.get(i).key.equals(s.key)) { base = i; break; }
        play(all.get(((base + direction) % n + n) % n));
    }

    /** Gets the latest station list. Playback and the list keep their place; only new data is shown. */
    private void refreshStations(boolean quiet) {
        Catalog.refresh(this, main, (int count, String error) -> {
            if (error != null) {
                if (!quiet) android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            all = Catalog.all(this);
            refresh();
            if (!quiet) android.widget.Toast.makeText(this, "Stations up to date: " + count, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    /** Looks for a newer app. Quiet checks (on open) only speak up when there is something to install. */
    private void checkForUpdate(boolean quiet) {
        AppUpdate.check(this, main, (int latest, boolean newer, String error) -> {
            if (error != null) {
                if (!quiet) android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            if (!newer) {
                if (!quiet) android.widget.Toast.makeText(this, "BioRadio is up to date", android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("Update available")
                    .setMessage("A new version of BioRadio is ready. Your favourites and history are kept.")
                    .setPositiveButton("Update", (d, w) -> downloadUpdate())
                    .setNegativeButton("Later", null)
                    .show();
        });
    }

    private void downloadUpdate() {
        android.widget.Toast.makeText(this, "Downloading the update…", android.widget.Toast.LENGTH_SHORT).show();
        AppUpdate.download(this, main, (java.io.File apk, String error) -> {
            if (error != null) {
                android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            if (!AppUpdate.install(this, apk)) {
                android.widget.Toast.makeText(this, "Allow installs for BioRadio, then tap Update again.", android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private void togglePlay() {
        if (controller == null) return;
        if (controller.isPlaying()) controller.pause(); else controller.play();
    }

    // ---------------------------------------------------------- full player

    private FrameLayout fullPlayer() {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(BG);
        f.setClickable(true);
        LinearLayout c = column();
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(22), dp(16), dp(22), dp(22));

        LinearLayout top = row();
        TextView down = pill("⌄");
        down.setTextSize(20);
        down.setOnClickListener(v -> fullView.setVisibility(View.GONE));
        top.addView(down);
        top.addView(text("Now playing", 14, MUTED, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(top);

        fullLogo = new FrameLayout(this);
        fullLogo.addView(badge("BR", null, 230));
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(230), dp(230));
        artLp.setMargins(0, dp(22), 0, dp(22));
        c.addView(fullLogo, artLp);

        fullName = text("Nothing playing", 22, TEXT, true);
        fullName.setGravity(Gravity.CENTER);
        fullName.setSingleLine(true);
        fullName.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(fullName);
        fullSub = text("Pick a station from the list", 14, ACCENT, false);
        fullSub.setGravity(Gravity.CENTER);
        c.addView(fullSub);

        // volume: mute button, slider, percentage
        LinearLayout vol = row();
        vol.setPadding(0, dp(26), 0, dp(8));
        fullMute = pill("🔊");
        fullMute.setOnClickListener(v -> toggleMute());
        vol.addView(fullMute);
        volumeBar = new SeekBar(this);
        volumeBar.setMax(100);
        volumeBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        volumeBar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser || updatingVolume) return;
                if (controller != null) controller.setVolume(progress / 100f);
                volumePercent.setText(progress + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {}

            @Override
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.setMargins(dp(8), 0, dp(8), 0);
        vol.addView(volumeBar, sbLp);
        volumePercent = text("100%", 14, TEXT, true);
        volumePercent.setMinWidth(dp(46));
        volumePercent.setGravity(Gravity.CENTER);
        vol.addView(volumePercent);
        c.addView(vol);

        // transport controls
        LinearLayout transport = row();
        transport.setGravity(Gravity.CENTER);
        TextView prev = pill("⏮");
        prev.setTextSize(20);
        prev.setOnClickListener(v -> {
            if (controller != null) playRelative(-1);
        });
        fullPlay = pill("▶");
        fullPlay.setTextSize(26);
        fullPlay.setPadding(dp(26), dp(14), dp(26), dp(14));
        fullPlay.setOnClickListener(v -> togglePlay());
        TextView next = pill("⏭");
        next.setTextSize(20);
        next.setOnClickListener(v -> {
            if (controller != null) playRelative(1);
        });
        transport.addView(prev);
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mid.setMargins(dp(18), 0, dp(18), 0);
        transport.addView(fullPlay, mid);
        transport.addView(next);
        c.addView(transport);

        TextView share = pill("Share this station ⤴");
        share.setOnClickListener(v -> shareCurrent());
        LinearLayout.LayoutParams shareLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shareLp.setMargins(0, dp(26), 0, 0);
        c.addView(share, shareLp);

        f.addView(c, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return f;
    }

    private void toggleMute() {
        if (controller == null) return;
        float v = controller.getVolume();
        if (v > 0) {
            lastVolume = v;
            controller.setVolume(0f);
        } else {
            controller.setVolume(lastVolume > 0 ? lastVolume : 1f);
        }
    }

    private void shareCurrent() {
        Station s = current();
        if (s == null) return;
        String text = "I am listening to " + s.name + " (" + s.country + ") on BioRadio: " + SITE + slug(s.country) + "/";
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "BioRadio");
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, "Share station"));
    }

    // --------------------------------------------------------------- list

    private void onRowClick(Row r) {
        switch (r.type) {
            case ROW_STATION:
                play(r.station);
                break;
            case ROW_COUNTRY:
                openCountry = r.cc;
                refresh();
                break;
            case ROW_BACK:
                openCountry = null;
                refresh();
                break;
            default:
                break;
        }
    }

    private void refresh() {
        favs = Prefs.favourites(this);
        rows.clear();
        switch (filter) {
            case COUNTRIES:
                if (openCountry == null) {
                    for (Map.Entry<String, CountryInfo> e : countries().entrySet()) {
                        rows.add(new Row(ROW_COUNTRY, e.getValue().name, e.getKey(), e.getValue().count, null));
                    }
                } else {
                    rows.add(new Row(ROW_BACK, "‹ All countries", null, 0, null));
                    boolean headed = false;
                    for (Station s : all) {
                        if (!s.cc.equals(openCountry)) continue;
                        if (!headed) {
                            rows.add(new Row(ROW_HEADER, s.country, s.cc, 0, null));
                            headed = true;
                        }
                        rows.add(new Row(ROW_STATION, null, null, 0, s));
                    }
                }
                break;
            case SLOW_2G:
                addByCountry(true);
                break;
            case HISTORY:
                for (String k : Prefs.history(this)) {
                    Station hs = Catalog.byKey(this, k);
                    if (hs != null) rows.add(new Row(ROW_STATION, null, null, 0, hs));
                }
                break;
            case FAVOURITES:
                for (Station fs : all) {
                    if (favs.contains(fs.key)) rows.add(new Row(ROW_STATION, null, null, 0, fs));
                }
                break;
            default:
                addByCountry(false);
        }
        for (Filter f : Filter.values()) {
            boolean on = f == filter;
            filterButtons[f.ordinal()].setBackground(roundRect(on ? ACCENT : CARD, 999));
            filterButtons[f.ordinal()].setTextColor(on ? BG : TEXT);
        }
        clearHistory.setVisibility(filter == Filter.HISTORY ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    /** Stations grouped under a flag and country name. */
    private void addByCountry(boolean only2g) {
        String current = null;
        for (Station s : all) {
            if (only2g && !(s.low != null || (s.kbps > 0 && s.kbps <= 70))) continue;
            if (!s.cc.equals(current)) {
                current = s.cc;
                rows.add(new Row(ROW_HEADER, s.country, s.cc, 0, null));
            }
            rows.add(new Row(ROW_STATION, null, null, 0, s));
        }
    }

    private Map<String, CountryInfo> countries() {
        Map<String, CountryInfo> out = new LinkedHashMap<>();
        for (Station s : all) {
            CountryInfo info = out.get(s.cc);
            if (info == null) {
                info = new CountryInfo(s.country);
                out.put(s.cc, info);
            }
            info.count++;
        }
        return out;
    }

    private final class RowAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 4;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public boolean isEnabled(int position) {
            return rows.get(position).type != ROW_HEADER;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row r = rows.get(position);
            switch (r.type) {
                case ROW_HEADER: {
                    LinearLayout h = row();
                    h.setPadding(dp(4), dp(16), dp(4), dp(6));
                    h.addView(flagView(r.cc, 30, 22));
                    TextView t = text(r.title, 16, ACCENT, true);
                    t.setPadding(dp(10), 0, 0, 0);
                    h.addView(t);
                    return h;
                }
                case ROW_BACK: {
                    TextView b = text(r.title, 15, ACCENT, true);
                    b.setPadding(dp(4), dp(12), dp(4), dp(12));
                    return b;
                }
                case ROW_COUNTRY: {
                    LinearLayout row = stationRowShell();
                    row.addView(flagView(r.cc, 46, 34), new LinearLayout.LayoutParams(dp(46), dp(34)));
                    LinearLayout mid = column();
                    mid.setPadding(dp(12), 0, dp(6), 0);
                    mid.addView(text(r.title, 16, TEXT, true));
                    mid.addView(text(r.count + (r.count == 1 ? " station" : " stations"), 12, MUTED, false));
                    row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(text("›", 26, ACCENT, false));
                    return row;
                }
                default:
                    return stationRow(r.station);
            }
        }
    }

    private LinearLayout stationRowShell() {
        LinearLayout row = row();
        row.setPadding(dp(4), dp(10), dp(6), dp(10));
        return row;
    }

    private View stationRow(final Station s) {
        LinearLayout row = stationRowShell();
        row.addView(logoView(s, 46), new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout middle = column();
        middle.setPadding(dp(12), 0, dp(6), 0);
        TextView name = text(s.name, 16, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        middle.addView(name);
        StringBuilder meta = new StringBuilder();
        if (s.low != null || (s.kbps > 0 && s.kbps <= 70)) meta.append("2G · ");
        if (s.freq != null) meta.append(s.freq).append(" · ");
        meta.append(s.genre != null ? s.genre : s.country);
        TextView sub = text(meta.toString(), 12, MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        middle.addView(sub);
        row.addView(middle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean isFav = favs.contains(s.key);
        TextView star = text(isFav ? "★" : "☆", 24, ACCENT, false);
        star.setPadding(dp(8), 0, dp(8), 0);
        star.setOnClickListener(v -> {
            Prefs.toggleFavourite(MainActivity.this, s.key);
            if (filter == Filter.FAVOURITES) {
                refresh();
            } else {
                favs = Prefs.favourites(MainActivity.this);
                adapter.notifyDataSetChanged();
            }
        });
        row.addView(star);
        return row;
    }

    // ------------------------------------------------------------- images

    /** A station logo (downloaded in the background), with coloured initials under it until it arrives. */
    private FrameLayout logoView(final Station s, int sizeDp) {
        FrameLayout holder = new FrameLayout(this);
        holder.addView(badge(s.name, null, sizeDp));
        if (s.logo != null) {
            final ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setPadding(dp(3), dp(3), dp(3), dp(3));
            img.setBackground(roundRect(0xFFFFFFFF, 10));
            img.setTag(s.logo);
            holder.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ImageLoader.get().load(s.logo, (Bitmap bitmap) -> {
                if (s.logo.equals(img.getTag())) img.setImageBitmap(bitmap);
            });
        }
        return holder;
    }

    /** Country flag from the app's own files (small, no download needed). */
    private ImageView flagView(String cc, int wDp, int hDp) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(roundRect(0xFF333333, 4));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));
        Bitmap b = flag(cc);
        if (b != null) iv.setImageBitmap(b);
        return iv;
    }

    private Bitmap flag(String cc) {
        if (cc == null) return null;
        String key = cc.toLowerCase();
        if (flags.containsKey(key)) return flags.get(key);
        Bitmap b = null;
        try (InputStream in = getAssets().open("flags/" + key + ".png")) {
            b = BitmapFactory.decodeStream(in);
        } catch (IOException ignored) {
            // no flag file for this country: the row shows just the colour
        }
        flags.put(key, b);
        return b;
    }

    // ------------------------------------------------------------- helpers

    private static String slug(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }

    private static String label(Filter f) {
        switch (f) {
            case COUNTRIES: return "Countries";
            case SLOW_2G: return "2G";
            case HISTORY: return "History";
            case FAVOURITES: return "Favourites";
            default: return "All";
        }
    }

    private static String initials(String name) {
        String[] words = name.replaceAll("[^A-Za-z0-9 ]", " ").trim().split("\\s+");
        if (words.length == 0 || words[0].isEmpty()) return "?";
        if (words.length == 1) return words[0].substring(0, Math.min(2, words[0].length())).toUpperCase();
        return (words[0].substring(0, 1) + words[1].substring(0, 1)).toUpperCase();
    }

    private TextView badge(String name, String code, int sizeDp) {
        TextView t = text(initials(name), sizeDp > 100 ? 40 : 14, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        String key = code != null ? code : name;
        t.setBackground(circle(BADGE_COLOURS[Math.abs(key.hashCode()) % BADGE_COLOURS.length]));
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int colour, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(colour);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private TextView pill(String s) {
        TextView t = text(s, 13, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setBackground(roundRect(CARD, 999));
        return t;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        return lp;
    }

    private GradientDrawable roundRect(int colour, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(radiusDp));
        g.setColor(colour);
        return g;
    }

    private GradientDrawable circle(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(colour);
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
