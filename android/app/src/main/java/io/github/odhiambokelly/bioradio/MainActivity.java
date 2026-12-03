package io.github.odhiambokelly.bioradio;

import android.app.Activity;
import android.content.ComponentName;
import android.graphics.Bitmap;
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
import android.widget.TextView;

import androidx.core.app.ActivityCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Phone screen: countries, stations with logos, favourites, history, settings and the player bar. */
public class MainActivity extends Activity {

    private static final int BG = 0xFF0D0F17;
    private static final int CARD = 0xFF171A29;
    private static final int ACCENT = 0xFF7ED321;
    private static final int TEXT = 0xFFF4F5F8;
    private static final int MUTED = 0xFF737889;
    private static final int[] BADGE_COLOURS = {0xFFE74C3C, 0xFF3498DB, 0xFF9B59B6, 0xFF16A085, 0xFFE67E22, 0xFF2C3E50, 0xFFD35400, 0xFF27AE60};

    private static final int ROW_HEADER = 0, ROW_STATION = 1, ROW_COUNTRY = 2, ROW_BACK = 3;

    private enum Filter { ALL, COUNTRIES, SLOW_2G, HISTORY, FAVOURITES }

    /** One line in the list. */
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

    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Station> all;
    private final List<Row> rows = new ArrayList<>();
    private Set<Integer> favs = Collections.emptySet();
    private Filter filter = Filter.ALL;
    private String openCountry;            // set when a country is opened from the Countries list

    private ListView list;
    private RowAdapter adapter;
    private final TextView[] filterButtons = new TextView[Filter.values().length];
    private TextView clearHistory;
    private TextView nowText;
    private TextView playPause;
    private MediaController controller;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onMediaMetadataChanged(MediaMetadata metadata) { updateNow(); }
        @Override public void onIsPlayingChanged(boolean isPlaying) { updateNow(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        all = Catalog.all(this);

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(14), dp(14), dp(14), dp(8));

        root.addView(text("BioRadio", 24, ACCENT, true));
        root.addView(text(all.size() + " free live English radio stations", 13, MUTED, false));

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

        CheckBox dataSaver = new CheckBox(this);
        dataSaver.setText("Data saver: lighter streams where available");
        dataSaver.setTextColor(TEXT);
        dataSaver.setChecked(Prefs.dataSaver(this));
        dataSaver.setOnCheckedChangeListener((CompoundButton b, boolean on) -> Prefs.setDataSaver(this, on));
        root.addView(dataSaver);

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
        root.addView(notify);

        clearHistory = pill("Clear history");
        clearHistory.setOnClickListener(v -> { Prefs.clearHistory(this); refresh(); });
        LinearLayout historyRow = row();
        historyRow.setPadding(0, dp(4), 0, dp(4));
        historyRow.addView(clearHistory);
        root.addView(historyRow);

        adapter = new RowAdapter();
        list = new ListView(this);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        list.setBackgroundColor(BG);
        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> onRowClick(rows.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Player bar
        LinearLayout bar = row();
        bar.setBackgroundColor(CARD);
        bar.setPadding(dp(12), dp(10), dp(8), dp(10));
        nowText = text("Choose a station", 14, TEXT, true);
        nowText.setSingleLine(true);
        nowText.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(nowText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView prev = pill("⏮");
        prev.setOnClickListener(v -> { if (controller != null) controller.seekToPrevious(); });
        playPause = pill("▶");
        playPause.setOnClickListener(v -> {
            if (controller == null) return;
            if (controller.isPlaying()) controller.pause(); else controller.play();
        });
        TextView next = pill("⏭");
        next.setOnClickListener(v -> { if (controller != null) controller.seekToNext(); });
        bar.addView(prev);
        bar.addView(playPause);
        bar.addView(next);
        root.addView(bar);

        setContentView(root);
        refresh();
        connect();

        if (Build.VERSION.SDK_INT >= 33) {
            ActivityCompat.requestPermissions(this, new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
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

    // ------------------------------------------------------------ playback link

    private void connect() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        ListenableFuture<MediaController> future = new MediaController.Builder(this, token).buildAsync();
        future.addListener(() -> {
            try {
                controller = future.get();
                controller.addListener(playerListener);
                updateNow();
            } catch (Exception e) {
                nowText.setText("Playback service unavailable");
            }
        }, main::post);
    }

    private void play(Station s) {
        if (controller == null) return;
        controller.setMediaItem(new MediaItem.Builder().setMediaId(s.mediaId()).build());
        controller.prepare();
        controller.play();
    }

    private void updateNow() {
        if (controller == null) return;
        MediaMetadata md = controller.getMediaMetadata();
        if (controller.getCurrentMediaItem() == null || md.title == null) {
            nowText.setText("Choose a station");
        } else {
            nowText.setText(md.title.toString());
        }
        playPause.setText(controller.isPlaying() ? "❚❚" : "▶");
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
                    String name = null;
                    rows.add(new Row(ROW_BACK, "‹ All countries", null, 0, null));
                    for (Station s : all) {
                        if (!s.cc.equals(openCountry)) continue;
                        if (name == null) { name = s.country; rows.add(new Row(ROW_HEADER, name, null, 0, null)); }
                        rows.add(new Row(ROW_STATION, null, null, 0, s));
                    }
                }
                break;
            case SLOW_2G:
                addByCountry(true);
                break;
            case HISTORY:
                for (int idx : Prefs.history(this)) {
                    if (idx >= 0 && idx < all.size()) rows.add(new Row(ROW_STATION, null, null, 0, all.get(idx)));
                }
                break;
            case FAVOURITES:
                List<Integer> sorted = new ArrayList<>(favs);
                Collections.sort(sorted);
                for (int idx : sorted) {
                    if (idx >= 0 && idx < all.size()) rows.add(new Row(ROW_STATION, null, null, 0, all.get(idx)));
                }
                break;
            default:
                addByCountry(false);
        }
        for (Filter f : Filter.values()) {
            boolean on = f == filter;
            filterButtons[f.ordinal()].setBackground(pillBg(on ? ACCENT : CARD));
            filterButtons[f.ordinal()].setTextColor(on ? BG : TEXT);
        }
        clearHistory.setVisibility(filter == Filter.HISTORY ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    /** Stations grouped under a heading per country. */
    private void addByCountry(boolean only2g) {
        String current = null;
        for (Station s : all) {
            if (only2g && !(s.low != null || (s.kbps > 0 && s.kbps <= 70))) continue;
            if (!s.country.equals(current)) {
                current = s.country;
                rows.add(new Row(ROW_HEADER, current, null, 0, null));
            }
            rows.add(new Row(ROW_STATION, null, null, 0, s));
        }
    }

    private static final class CountryInfo {
        final String name;
        int count;
        CountryInfo(String name) { this.name = name; }
    }

    private Map<String, CountryInfo> countries() {
        Map<String, CountryInfo> out = new LinkedHashMap<>();
        for (Station s : all) {
            CountryInfo info = out.get(s.cc);
            if (info == null) { info = new CountryInfo(s.country); out.put(s.cc, info); }
            info.count++;
        }
        return out;
    }

    private final class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 4; }
        @Override public int getItemViewType(int position) { return rows.get(position).type; }
        @Override public boolean isEnabled(int position) { return rows.get(position).type != ROW_HEADER; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row r = rows.get(position);
            switch (r.type) {
                case ROW_HEADER: {
                    TextView h = text(r.title, 15, ACCENT, true);
                    h.setPadding(dp(4), dp(16), dp(4), dp(6));
                    return h;
                }
                case ROW_BACK: {
                    TextView b = text(r.title, 15, ACCENT, true);
                    b.setPadding(dp(4), dp(12), dp(4), dp(12));
                    return b;
                }
                case ROW_COUNTRY: {
                    LinearLayout row = stationRowShell();
                    row.addView(badge(r.title, r.cc), new LinearLayout.LayoutParams(dp(46), dp(46)));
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

        // Logo on top of the initials badge: the badge shows until the logo arrives.
        FrameLayout logo = new FrameLayout(this);
        logo.addView(badge(s.name, null));
        if (s.logo != null) {
            final ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            img.setPadding(dp(3), dp(3), dp(3), dp(3));
            img.setBackground(roundRect(0xFFFFFFFF));
            img.setTag(s.logo);
            logo.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ImageLoader.get().load(s.logo, (Bitmap bitmap) -> {
                if (s.logo.equals(img.getTag())) img.setImageBitmap(bitmap);
            });
        }
        row.addView(logo, new LinearLayout.LayoutParams(dp(46), dp(46)));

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

        boolean isFav = favs.contains(s.index);
        TextView star = text(isFav ? "★" : "☆", 24, ACCENT, false);
        star.setPadding(dp(8), 0, dp(8), 0);
        star.setOnClickListener(v -> {
            Prefs.toggleFavourite(MainActivity.this, s.index);
            if (filter == Filter.FAVOURITES) refresh();
            else { favs = Prefs.favourites(MainActivity.this); adapter.notifyDataSetChanged(); }
        });
        row.addView(star);
        return row;
    }

    // ------------------------------------------------------------- helpers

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

    /** Coloured initials circle, used for countries and as the placeholder under a logo. */
    private TextView badge(String name, String code) {
        TextView t = text(code != null ? code.toUpperCase() : initials(name), code != null ? 13 : 14, Color.WHITE, true);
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
        t.setPadding(dp(6), dp(8), dp(6), dp(8));
        t.setBackground(pillBg(CARD));
        return t;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        return lp;
    }

    private GradientDrawable pillBg(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(999));
        g.setColor(colour);
        return g;
    }

    private GradientDrawable roundRect(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(10));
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
