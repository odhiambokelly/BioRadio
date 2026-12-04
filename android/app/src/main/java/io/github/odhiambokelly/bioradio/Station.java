package io.github.odhiambokelly.bioradio;

/** One radio station. Its key comes from the stream address, so it stays the same when the list changes. */
public final class Station {
    public final String key;
    public final String country;
    public final String cc;
    public final String name;
    public final String genre;
    public final String freq;
    public final String url;
    public final String low;   // lighter stream for slow networks, or null
    public final String logo;  // small logo for the phone list, or null
    public final String art;   // large square artwork for Android Auto, or null
    public final int kbps;     // measured bitrate, 0 if unknown

    public Station(String country, String cc, String name, String genre, String freq,
                   String url, String low, String logo, String art, int kbps) {
        this.key = Integer.toHexString(url.hashCode());
        this.country = country;
        this.cc = cc;
        this.name = name;
        this.genre = genre;
        this.freq = freq;
        this.url = url;
        this.low = low;
        this.logo = logo;
        this.art = art;
        this.kbps = kbps;
    }

    public String mediaId() {
        return "st:" + key;
    }
}
