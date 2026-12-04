package io.github.odhiambokelly.bioradio;

/** One radio station, loaded from assets/stations.json (exported from the website). */
public final class Station {
    public final int index;
    public final String country;
    public final String cc;
    public final String name;
    public final String genre;
    public final String freq;
    public final String url;
    public final String low;   // lighter stream for slow networks, or null
    public final String logo;  // absolute https URL of the logo, or null
    public final int kbps;     // measured bitrate, 0 if unknown
    public final String art;   // bundled car artwork in assets/art/ (e.g. "ke-mayian-fm.webp"), or null

    public Station(int index, String country, String cc, String name, String genre,
                   String freq, String url, String low, String logo, int kbps, String art) {
        this.index = index;
        this.country = country;
        this.cc = cc;
        this.name = name;
        this.genre = genre;
        this.freq = freq;
        this.url = url;
        this.low = low;
        this.logo = logo;
        this.kbps = kbps;
        this.art = art;
    }

    public String mediaId() {
        return "st:" + index;
    }
}
