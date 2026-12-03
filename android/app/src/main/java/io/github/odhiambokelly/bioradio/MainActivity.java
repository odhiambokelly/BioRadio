package io.github.odhiambokelly.bioradio;

import android.app.Activity;
import android.content.ComponentName;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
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
import java.util.List;
import java.util.Set;

/** Simple phone screen: pick a station, see what is playing, filter lists, change settings. */
public class MainActivity extends Activity {

    private static final int BG = 0xFF0D0F17;
    private static final int CARD = 0xFF171A29;
    private static final int ACCENT = 0xFF7ED321;
    private static final int TEXT = 0xFFF4F5F8;
    private static final int MUTED = 0xFF737889;
    private static final int[] BADGE_COLOURS = {0xFFE74C3C, 0xFF3498DB, 0xFF9B59B6, 0xFF16A085, 0xFFE67E22, 0xFF2C3E50, 0xFFD35400, 0xFF27AE60};

    private enum Filter { ALL, SLOW_2G, HISTORY, FAVOURITES }

    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Station> all;
    private final List<Station> shown = new ArrayList<>();
    private Set<Integer> favs = Collections.emptySet();
    private Filter filter = Filter.ALL;

    private ListView list;
    private StationAdapter adapter;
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
            t.setOnClickListener(v -> { filter = chosen; refresh(); });
            filterButtons[f.ordinal()] = t;
            filters.addView(t, weighted(dp(4)));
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

        adapter = new StationAdapter();
        list = new ListView(this);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        list.setBackgroundColor(BG);
        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> play(shown.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Player bar
        LinearLayout bar = row();
        bar.setBackgroundColor(CARD);
        bar.setPadding(dp(12), dp(10), dp(8), dp(10));
        nowText = text("Choose a station", 14, TEXT, true);
        nowText.setSingleLine(true);
        nowText.setEllipsize(android.text.TextUtils.TruncateAt.END);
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

    private void refresh() {
        favs = Prefs.favourites(this);
        shown.clear();
        switch (filter) {
            case SLOW_2G:
                for (Station s : all) if (s.low != null || (s.kbps > 0 && s.kbps <= 70)) shown.add(s);
                break;
            case HISTORY:
                for (int idx : Prefs.history(this)) if (idx >= 0 && idx < all.size()) shown.add(all.get(idx));
                break;
            case FAVOURITES:
                List<Integer> sorted = new ArrayList<>(favs);
                Collections.sort(sorted);
                for (int idx : sorted) if (idx >= 0 && idx < all.size()) shown.add(all.get(idx));
                break;
            default:
                shown.addAll(all);
        }
        for (Filter f : Filter.values()) {
            boolean on = f == filter;
            filterButtons[f.ordinal()].setBackground(pillBg(on ? ACCENT : CARD));
            filterButtons[f.ordinal()].setTextColor(on ? BG : TEXT);
        }
        clearHistory.setVisibility(filter == Filter.HISTORY ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private final class StationAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return shown.get(position).index; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final Station s = shown.get(position);
            LinearLayout row = row();
            row.setPadding(dp(12), dp(10), dp(10), dp(10));

            TextView badge = text(initials(s.name), 14, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(circle(BADGE_COLOURS[Math.abs(s.name.hashCode()) % BADGE_COLOURS.length]));
            row.addView(badge, new LinearLayout.LayoutParams(dp(46), dp(46)));

            LinearLayout middle = column();
            middle.setPadding(dp(12), 0, dp(6), 0);
            TextView name = text(s.name, 16, TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            middle.addView(name);
            StringBuilder meta = new StringBuilder();
            if (s.low != null || (s.kbps > 0 && s.kbps <= 70)) meta.append("2G · ");
            meta.append(s.country);
            if (s.freq != null) meta.append(" · ").append(s.freq);
            if (s.genre != null) meta.append(" · ").append(s.genre);
            TextView sub = text(meta.toString(), 12, MUTED, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            middle.addView(sub);
            row.addView(middle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final boolean isFav = favs.contains(s.index);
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
    }

    // ------------------------------------------------------------- helpers

    private static String label(Filter f) {
        switch (f) {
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
        TextView t = text(s, 14, TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setBackground(pillBg(CARD));
        return t;
    }

    private LinearLayout.LayoutParams weighted(int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(marginDp / 4, 0, marginDp / 4, 0);
        return lp;
    }

    private GradientDrawable pillBg(int colour) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(999));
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
