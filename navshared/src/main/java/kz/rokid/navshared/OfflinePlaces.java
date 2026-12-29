package kz.rokid.navshared;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * A small shipped place list (Baku: airport, stations, hotels, sights; tools/baku-data/places.py)
 * for searches without network. Every word of the query must be found in a place's names, in
 * Cyrillic, in a Latin spelling or as a synonym («вокзал» → «vagzal», «railway station»).
 */
public final class OfflinePlaces {
    public static final class Hit {
        public final String name;
        public final double lat, lon;
        final int rank;

        Hit(String name, double lat, double lon, int rank) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.rank = rank;
        }
    }

    /** Centre of the area the list covers and its reach. */
    public static final double CENTRE_LAT = 40.40, CENTRE_LON = 49.87, REACH_M = 80000;

    private static final String[][] SYNONYMS = {
            {"аэропорт", "airport", "aeroport", "hava liman"},
            {"вокзал", "vagzal", "vokzal"},
            {"гостиниц", "отел", "hotel", "otel", "mehmanxana"},
            {"отел", "гостиниц", "hotel", "otel"},
            {"молл", "мол", "mall"},
            {"тц", "mall", "торговый"},
            {"парк", "park"},
            {"музей", "museum", "muzey"},
            {"метро", "station", "stansiya"},
    };

    /** City and filler words that a query holds but a place name doesn't. */
    private static final String STOP = "баку|бакы|baku|baki|от|до|в|на|из|к|город|города|the";

    private final List<String[]> rows = new ArrayList<String[]>();

    public static OfflinePlaces load(InputStream gz) throws IOException {
        OfflinePlaces p = new OfflinePlaces();
        BufferedReader r = new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(gz), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t");
                if (f.length == 5) p.rows.add(f);
            }
        } finally {
            r.close();
        }
        return p;
    }

    public int size() {
        return rows.size();
    }

    /** Whether a search at this point (or with no position) may use the list. */
    public static boolean covers(String query, double lat, double lon) {
        String q = query.toLowerCase(Locale.ROOT);
        if (q.matches(".*(баку|baku|bakı|baki).*")) return true;
        return lat == 0 && lon == 0 || Geo.distance(lat, lon, CENTRE_LAT, CENTRE_LON) < REACH_M;
    }

    /** Best places for the words, most important kind first (airport, stations, hotels…). */
    public List<Hit> find(String query, int max) {
        String q = query.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[,.!?()«»\"]", " ").trim();
        List<List<String>> words = new ArrayList<List<String>>();
        for (String w : q.split("\\s+")) {
            if (w.length() == 0 || w.matches(STOP)) continue;
            words.add(forms(w));
        }
        List<Hit> out = new ArrayList<Hit>();
        if (words.isEmpty()) return out;
        for (String[] f : rows) {
            String text = f[3].toLowerCase(Locale.ROOT) + " | " + f[4];
            boolean all = true;
            for (List<String> alts : words) {
                boolean one = false;
                for (String a : alts) {
                    if (text.contains(a)) {
                        one = true;
                        break;
                    }
                }
                if (!one) {
                    all = false;
                    break;
                }
            }
            if (all) out.add(new Hit(f[3], Double.parseDouble(f[0]), Double.parseDouble(f[1]), Integer.parseInt(f[2])));
        }
        Collections.sort(out, new Comparator<Hit>() {
            @Override
            public int compare(Hit a, Hit b) {
                if (a.rank != b.rank) return a.rank - b.rank;
                return a.name.length() - b.name.length();
            }
        });
        return out.size() > max ? new ArrayList<Hit>(out.subList(0, max)) : out;
    }

    /** The word, its stem (Russian endings), Latin spellings and synonyms. */
    static List<String> forms(String w) {
        List<String> f = new ArrayList<String>();
        String stem = w.matches("[а-я]{6,}") ? w.substring(0, w.length() - 2) : w;
        f.add(stem);
        for (String l : AddressWords.latinForms(stem)) if (l.length() >= 3 && !f.contains(l)) f.add(l);
        for (String[] s : SYNONYMS) {
            if (w.startsWith(s[0]) || stem.startsWith(s[0])) {
                for (int i = 1; i < s.length; i++) if (!f.contains(s[i])) f.add(s[i]);
            }
        }
        return f;
    }
}
