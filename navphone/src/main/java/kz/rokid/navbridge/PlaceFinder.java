package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import kz.rokid.navshared.AddressWords;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.NavKeys;
import kz.rokid.navshared.NavMessage;

/**
 * Looks up a spoken place near the phone, nearest first:
 * 1. Microdistrict-style "7 микрорайон дом 20": OSM buildings with that house number whose address
 *    names the district, within 25 km (Overpass);
 * 2. Nominatim inside ~15 km, then ~150 km, then anywhere, with a few spellings of the words.
 * Far results stay possible, but the glasses ask for an explicit yes beyond 50 km.
 * Blocking; run off the main thread.
 */
final class PlaceFinder {

    static final int MAX = 3;
    private static final String TAG = "NavVoice";
    /** Search number: a newer search (or a closed dialog) bumps it and the running one stops. */
    static final java.util.concurrent.atomic.AtomicInteger GEN = new java.util.concurrent.atomic.AtomicInteger();
    /** Number of the search running on the find thread. */
    static volatile int running;

    static boolean cancelled() {
        return running != GEN.get();
    }

    static final class Place {
        String name;
        String city;
        double lat;
        double lon;
        int dist;
        /** District / microdistrict from the OSM address, if known. */
        String district;
        /** Loose-match score (0..1), 1 for exact searches. */
        double score = 1;
    }

    /** Returns the places message for the glasses (search around the position, then wider). */
    static NavMessage find(String query, double lat, double lon) {
        return find(query, lat, lon, false);
    }

    /**
     * {@code local}: around a chosen start or city only, never world-wide (a far hit must not win
     * over "not found nearby"). A city named as the first or last word ("аэропорт баку") moves
     * the search there, asks Nominatim "<place> <city>" first and keeps Nominatim's order.
     */
    static NavMessage find(String query, double lat, double lon, boolean local) {
        NavMessage m = findOnline(query, lat, lon, local);
        String err = m.get(NavKeys.ERROR, "");
        if (err.startsWith(Lang.t("нет сети", "no network")) && offline != null && kz.rokid.navshared.OfflinePlaces.covers(query, lat, lon)) {
            // no network: the shipped Baku list (airport, stations, hotels, sights)
            List<kz.rokid.navshared.OfflinePlaces.Hit> hits = offline.find(query, MAX);
            Log.i(TAG, "find «" + query + "» offline: " + hits.size() + " in the shipped list");
            if (!hits.isEmpty()) {
                NavMessage r = new NavMessage(NavMessage.TYPE_PLACES).put(NavKeys.COUNT, hits.size());
                for (int i = 0; i < hits.size(); i++) {
                    kz.rokid.navshared.OfflinePlaces.Hit h = hits.get(i);
                    r.put(NavKeys.placeName(i), h.name).put(NavKeys.placeAddress(i), Lang.t("Баку, без сети", "Baku, offline"))
                            .put(NavKeys.placeLat(i), Geo.e6(h.lat)).put(NavKeys.placeLon(i), Geo.e6(h.lon))
                            .put(NavKeys.placeDist(i), (lat == 0 && lon == 0) ? 0 : (int) Math.round(Geo.distance(lat, lon, h.lat, h.lon)));
                }
                return r;
            }
        }
        return m;
    }

    /** Shipped place list for searches without network (set by the bridge at start). */
    static volatile kz.rokid.navshared.OfflinePlaces offline;

    private static NavMessage findOnline(String query, double lat, double lon, boolean local) {
        // speech hears «ибис» as «и без» (12-28: «гостиница и без баку»)
        query = query.replaceAll("(?iu)((?:гостиниц|отел|hotel)\\S*)\\s+и\\s*без(?=\\s|$)", "$1 ибис");
        String q = query.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[,.!?]", " ").replaceAll("\\s+", " ").trim();
        String[] w = q.split(" ");
        if (w.length == 1 && cityCandidate(w[0])) {
            // a bare city name («Баку») is the city itself, not a ticket office named after it
            double[] cc = cityCentre(w[0], true);
            if (cc != null) {
                String name = Character.toUpperCase(w[0].charAt(0)) + w[0].substring(1);
                Log.i(TAG, "«" + q + "»: the city itself");
                return new NavMessage(NavMessage.TYPE_PLACES).put(NavKeys.COUNT, 1)
                        .put(NavKeys.placeName(0), name).put(NavKeys.placeAddress(0), Lang.t("город", "city"))
                        .put(NavKeys.placeLat(0), Geo.e6(cc[0])).put(NavKeys.placeLon(0), Geo.e6(cc[1]))
                        .put(NavKeys.placeDist(0), (lat == 0 && lon == 0) ? 0 : (int) Math.round(Geo.distance(lat, lon, cc[0], cc[1])));
            }
        }
        if (w.length >= 2 && !local && !(lat == 0 && lon == 0)) {
            // both ends can look like a city («ibis baku»: a village Ibis exists): the bigger
            // one wins (city/town over village, then Nominatim's importance)
            int bestK = -1;
            double[] best = null;
            boolean asked = false;
            for (int k : new int[] {w.length - 1, 0}) {
                if (!cityCandidate(w[k])) continue;
                // a Latin word next to another Latin word is part of a name («holiday inn»: the
                // town of Holiday, Florida won, 01-02)
                int nb = k == 0 ? 1 : k - 1;
                if (w[k].matches("[a-z-]+") && nb >= 0 && nb < w.length && w[nb].matches("[a-z-]+")) continue;
                if (asked) sleepQuietly(1100); // Nominatim: one request a second
                asked = true;
                // a city or town only: «ibis» is also a village in the Philippines
                double[] cc = cityCentre(w[k], true);
                if (cc == null) continue;
                if (best == null || cc[3] > best[3] || cc[3] == best[3] && cc[2] > best[2]) {
                    best = cc;
                    bestK = k;
                }
            }
            if (best != null && Geo.distance(lat, lon, best[0], best[1]) > 500000) {
                // a far city: the words may be a place near him after all («самал»); look here first
                NavMessage near = findAt(query, lat, lon, false, null);
                if (near.getInt(NavKeys.COUNT, 0) > 0) {
                    Log.i(TAG, "«" + q + "»: city " + w[bestK] + " is far, found near him instead");
                    return near;
                }
            }
            if (best != null) {
                StringBuilder rest = new StringBuilder();
                for (int i = 0; i < w.length; i++) if (i != bestK) rest.append(rest.length() > 0 ? " " : "").append(w[i]);
                Log.i(TAG, "«" + q + "»: city " + w[bestK] + ", searching «" + rest + "» there");
                lastCity = w[bestK];
                lastCityLat = best[0];
                lastCityLon = best[1];
                NavMessage r = findAt(rest.toString(), best[0], best[1], true, w[bestK]);
                // searched around the city centre, but the distance shown is from him (12-29: «шум
                // актау» said 300 m for a 4.4 km route)
                int cnt = r.getInt(NavKeys.COUNT, 0);
                for (int i = 0; i < cnt; i++) {
                    String la = r.get(NavKeys.placeLat(i)), lo = r.get(NavKeys.placeLon(i));
                    if (la == null || lo == null) continue;
                    try {
                        double pl = Integer.parseInt(la) / 1e6, pn = Integer.parseInt(lo) / 1e6;
                        r.put(NavKeys.placeDist(i), (int) Math.round(Geo.distance(lat, lon, pl, pn)));
                    } catch (NumberFormatException ignored) {
                        // keep the centre distance
                    }
                }
                return r;
            }
        }
        String city = null;
        if (local && lastCity != null && Geo.distance(lat, lon, lastCityLat, lastCityLon) < 40000
                && !q.contains(lastCity)) {
            // «от баку аэропорт до гостиница ибис»: the start's city goes on with the destination
            city = lastCity;
            Log.i(TAG, "«" + q + "»: searched in " + city + ", the start's city");
        }
        return findAt(query, lat, lon, local, city);
    }

    /** The city named in the last search (a start like «баку аэропорт») and its centre. */
    private static volatile String lastCity;
    private static volatile double lastCityLat, lastCityLon;

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static final Set<String> NOT_CITIES = new java.util.HashSet<String>(java.util.Arrays.asList(
            "микрорайон", "микрорайона", "дом", "дома", "улица", "улицы", "отель", "отеля", "гостиница", "гостиницы",
            "кафе", "ресторан", "магазин", "аэропорт", "аэропорта", "вокзал", "вокзала", "площадь", "площади",
            "парк", "парка", "башня", "башни", "бульвар", "бульвара", "центр", "центра", "мечеть", "рынок", "порт",
            "hotel", "мкр", "корпус", "проспект", "проспекта", "торговый", "молл", "mall", "пляж", "набережная"));

    private static boolean cityCandidate(String w) {
        return w.length() >= 4 && w.matches("[\\p{L}-]+") && !NOT_CITIES.contains(w)
                && !w.matches(".*(ый|ий|ой|ая|ого|его|ей|ые|ых)$");
    }

    static boolean airportQuery(String q) {
        return q.toLowerCase(Locale.ROOT).matches(".*(аэропорт|airport|aeroport|hava liman).*");
    }

    static boolean hotelQuery(String q) {
        return q.toLowerCase(Locale.ROOT).matches(".*(отел|гостиниц|hotel|хостел|hostel).*");
    }

    private static NavMessage findAt(String query, double lat, double lon, boolean local, String city) {
        NavMessage m = new NavMessage(NavMessage.TYPE_PLACES);
        boolean havePos = !(lat == 0 && lon == 0);
        String norm = AddressWords.normalize(query);
        note = null;
        List<Place> found = new ArrayList<Place>();
        boolean netOk = false;
        boolean mdFailed = false; // the microdistrict's houses could not be read (busy server)
        try {
            String[] md = AddressWords.microdistrict(norm);
            if (md != null && havePos) {
                List<Place> a = microdistrict(md[0], md[1], lat, lon);
                if (a != null) {
                    netOk = true;
                    found.addAll(a);
                } else {
                    mdFailed = true;
                }
            }
            Set<String> variants = new LinkedHashSet<String>();
            if (md != null) {
                variants.add(md[0] + "-й микрорайон, " + md[1]);
                variants.add(md[0] + " микрорайон " + md[1]);
                variants.add(md[0] + " мкр " + md[1]);
            }
            // after «от/из/до» names come in the genitive: likely nominative forms first;
            // hotel words are synonyms; with a city, "<place> <city>" goes first
            List<String> forms = kz.rokid.navshared.AddressWords.nominativeForms(
                    query.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[,.!?]", " ").replaceAll("\\s+", " ").trim());
            List<String> all = new ArrayList<String>();
            for (int i = 1; i < forms.size(); i++) all.add(forms.get(i));
            all.add(forms.get(0));
            if (hotelQuery(query)) {
                for (String f : new ArrayList<String>(all)) {
                    all.add(f.replaceAll("гостиниц[аыеу]", "отель"));
                    all.add(f.replaceAll("отел[ьяюе]", "гостиница"));
                }
            }
            // the name alone first: without the type word («гостиница», «отель») and the city, also
            // Latin words first (12-28: «актау самал holiday inn гостиница» found nothing,
            // «holiday inn самал актау» did)
            String bare = bareName(forms.get(0), city);
            if (bare.length() > 0 && !bare.equals(forms.get(0))) {
                String latin = latinFirst(bare);
                if (city != null) variants.add(bare + " " + city);
                if (!latin.equals(bare)) variants.add(latin + (city != null ? " " + city : ""));
                variants.add(bare);
            }
            if (city != null) {
                for (String f : all) variants.add(f + " " + city);
            }
            variants.addAll(all);
            // names kept in OSM only in Latin letters («ibis baku», «Gənclik Mall»): their Latin
            // spelling after the Cyrillic forms (12-29: "aeroport baku" first found a small airfield)
            String forLatin = bare.length() > 0 ? bare : forms.get(0);
            if (!query.matches(".*\\d.*")) {
                List<String> lc = city != null ? AddressWords.latinForms(city) : new ArrayList<String>();
                String cityLatin = city == null ? null : lc.isEmpty() ? city : lc.get(0);
                for (String lf : AddressWords.latinForms(forLatin)) {
                    if (cityLatin != null) variants.add(lf + " " + cityLatin); // «ibis baku»
                    variants.add(lf);
                }
            }
            variants.add(norm.replace(" dom ", " ").replace(" дом ", " "));
            variants.add(query);
            if (variants.size() > 6) { // Nominatim allows 1 request/s: keep the search under ~15 s
                List<String> keep = new ArrayList<String>(variants);
                variants.clear();
                variants.addAll(keep.subList(0, 6));
                for (String v : keep) if (v.matches("[a-z0-9 '&-]+") && variants.size() < 9) variants.add(v); // Latin forms stay
            }
            // a named city: its airport, port or station can lie 20+ km from the centre
            // around a chosen start (an airport) the place can be 20+ km away: a wider first box
            double[] spans = !havePos ? new double[] {0} : city != null || local ? new double[] {0.30, 1.5} : new double[] {0.15, 1.5, 6.0};
            for (int si = 0; si < spans.length; si++) {
                double span = spans[si];
                if (!found.isEmpty()) break;
                int tried = 0;
                for (String v : variants) {
                    if (cancelled()) break;
                    // the wider box only for the best three, and the Latin spellings
                    if (si > 0 && ++tried > 3 && !v.matches("[a-z0-9 '&-]+")) continue;
                    List<Place> r = nominatim(v, lat, lon, span, havePos);
                    if (r != null) netOk = true;
                    if (r != null) found.addAll(r);
                    if (!found.isEmpty()) break;
                }
            }
            worldVariants = new ArrayList<String>(variants);
        } catch (Exception e) {
            Log.i(TAG, "find: " + e);
        }
        // OSM lacks the exact house (or anything): ask the phone geocoder (Google data, no key)
        // and put its house first
        boolean exactMissing = found.isEmpty() || (note != null && note.startsWith(Lang.t("Дома", "House")));
        // only for addresses with a number: a name like "аэропорт баку" would get "Актау, …"
        if (exactMissing && havePos && query.matches(".*\\d.*")) {
            List<Place> ext = external(query, norm, lat, lon);
            if (!ext.isEmpty()) {
                netOk = true;
                List<Place> osm = new ArrayList<Place>(found);
                found.clear();
                found.addAll(ext);
                found.addAll(osm);
                note = Lang.t("В OSM дома нет. Нашёл:", "The house is not in OSM. Found:");
            }
        }
        String[] mdq = AddressWords.microdistrict(norm);
        if (mdq != null && note == null && !found.isEmpty()) {
            boolean house = false;
            // the house counts only with its own district: «13 мкр, 38» is not «14 мкр, 38»
            String hq = ".*(^|[^0-9])" + java.util.regex.Pattern.quote(mdq[1]) + "([^0-9]|$).*";
            String dq = ".*(^|[^0-9])" + java.util.regex.Pattern.quote(mdq[0]) + "([^0-9]|$).*";
            for (Place p : found) {
                String all = (p.name == null ? "" : p.name) + " " + (p.district == null ? "" : p.district);
                if (all.matches(hq) && all.matches(dq)) house = true;
            }
            if (!house) {
                // only places of that microdistrict; «31Б», «18 мкр» for «11 мкр 47» are no help
                List<Place> same = new ArrayList<Place>();
                for (Place p : found) {
                    String all = (p.name == null ? "" : p.name) + " " + (p.district == null ? "" : p.district);
                    if (all.matches(dq)) same.add(p);
                }
                found.clear();
                found.addAll(same);
                note = Lang.t("Дома ", "House ") + mdq[1] + Lang.t(" в ", " in ") + mdq[0] + Lang.t(" мкр нет на карте. Есть:", " microdistrict is not on the map. There are:");
            }
        }
        // «анвар 14 микрорайон»: a name inside a district; if the district has none, the
        // nearest by name in the city, with its district and distance
        String[] dn = districtAndName(norm);
        if (found.isEmpty() && havePos && dn != null) {
            List<Place> l = loose(dn[1], lat, lon);
            if (l != null) {
                netOk = true;
                List<Place> inside = new ArrayList<Place>();
                for (Place p : l) if (p.district != null && p.district.matches(".*(^|[^0-9])" + dn[0] + "([^0-9]|$).*")) inside.add(p);
                if (!inside.isEmpty()) {
                    found.addAll(inside);
                    note = Lang.t("Похоже на:", "Similar:");
                } else if (!l.isEmpty()) {
                    Collections.sort(l, new Comparator<Place>() {
                        @Override
                        public int compare(Place x, Place y) {
                            if (x.score != y.score) return x.score > y.score ? -1 : 1;
                            return x.dist - y.dist;
                        }
                    });
                    for (Place p : l) {
                        if (p.district != null && p.district.length() > 0) p.name = p.name + " · " + p.district;
                        found.add(p);
                    }
                    note = Lang.t("В ", "In ") + dn[0] + Lang.t(" мкр не нашёл. В городе есть:", " microdistrict: not found. In the city:");
                }
            }
        }
        if (found.isEmpty() && havePos && mdq == null) { // a house in a microdistrict: no look-alikes
            List<Place> l = loose(query, lat, lon);
            if (l != null) {
                netOk = true;
                found.addAll(l);
                if (!found.isEmpty()) note = Lang.t("Точно не нашёл. Похоже на:", "No exact match. Similar:");
            }
        }
        boolean world = false;
        if (found.isEmpty() && havePos && !local && worldVariants != null && mdq == null) {
            // last resort, never for a chosen start or city: anywhere (the glasses ask "далеко?")
            for (String v : worldVariants) {
                List<Place> r = nominatim(v, lat, lon, 0, true);
                if (r != null) netOk = true;
                if (r != null && !r.isEmpty()) {
                    found.addAll(r);
                    world = true;
                    break;
                }
            }
        }
        worldVariants = null;
        if (found.isEmpty() && mdFailed && mdq != null) {
            return m.put(NavKeys.COUNT, 0).put(NavKeys.ERROR, Lang.t("Дома ", "House ") + mdq[0] + Lang.t(" мкр не прочитались: сервер карты занят, попробуйте через минуту", " microdistrict houses unread: map server busy, try in a minute"));
        }
        if (found.isEmpty() && netOk && mdq != null) {
            return m.put(NavKeys.COUNT, 0).put(NavKeys.ERROR, Lang.t("Дома ", "House ") + mdq[1] + Lang.t(" в ", " in ") + mdq[0] + Lang.t(" мкр нет на карте", " microdistrict is not on the map"));
        }
        if (found.isEmpty() && !netOk) {
            return m.put(NavKeys.COUNT, 0).put(NavKeys.ERROR, Lang.t("нет сети для поиска, можно искать в OsmAnd", "no network for search, OsmAnd can search"));
        }
        dedupe(found);
        if (havePos && city == null) dropVeryFar(found, query);
        // a note keeps the order (sources first, best first); so do a named city and a
        // world-wide search (Nominatim's own order is better there than distance)
        if (havePos && note == null && city == null && !world) {
            Collections.sort(found, new Comparator<Place>() {
                @Override
                public int compare(Place x, Place y) {
                    return x.dist - y.dist;
                }
            });
        }
        if (airportQuery(query) && found.size() > 1) {
            // the international airport before small airfields («Qala Aerodromu» was first)
            List<Place> big = new ArrayList<Place>(), rest = new ArrayList<Place>();
            for (Place p : found) {
                String nm = (p.name == null ? "" : p.name).toLowerCase(Locale.ROOT);
                if (nm.matches(".*(международн|international|beynəlxalq|\\([a-z]{3}\\)|имени|им\\.).*")) big.add(p);
                else rest.add(p);
            }
            found.clear();
            found.addAll(big);
            found.addAll(rest);
        }
        int n = Math.min(MAX, found.size());
        // places without a city (OSM address lacks addr:city): use the phone's city if near
        String here = null;
        for (int i = 0; i < n; i++) {
            Place p = found.get(i);
            if ((p.city == null || p.city.length() == 0) && havePos && p.dist >= 0 && p.dist < 30000) {
                if (here == null) here = cityAt(lat, lon);
                p.city = here;
            }
        }
        Log.i(TAG, "find «" + query + "» → «" + norm + "»: " + found.size() + " found (up to 3 sent)");
        m.put(NavKeys.COUNT, n);
        if (note != null) m.put(NavKeys.NOTE, note);
        for (int i = 0; i < n; i++) {
            Place p = found.get(i);
            Log.i(TAG, "  " + p.name + " / " + p.city + " / " + p.dist + " m");
            m.put(NavKeys.placeName(i), p.name).put(NavKeys.placeAddress(i), p.city == null ? "" : p.city)
                    .put(NavKeys.placeLat(i), Geo.e6(p.lat)).put(NavKeys.placeLon(i), Geo.e6(p.lon))
                    .put(NavKeys.placeDist(i), p.dist);
        }
        return m;
    }

    private static final String TYPE_WORDS = "гостиница|гостиницы|гостиницу|отель|отеля|hotel|хостел|hostel";

    /** The query without the type word and the city. */
    static String bareName(String q, String city) {
        StringBuilder b = new StringBuilder();
        for (String w : q.split(" ")) {
            if (w.matches(TYPE_WORDS) || (city != null && w.equals(city))) continue;
            b.append(b.length() > 0 ? " " : "").append(w);
        }
        return b.toString();
    }

    /** Latin words first, then the rest («самал holiday inn» → «holiday inn самал»). */
    static String latinFirst(String q) {
        StringBuilder lat = new StringBuilder();
        StringBuilder rest = new StringBuilder();
        for (String w : q.split(" ")) {
            StringBuilder t = w.matches("[a-z0-9'&-]+") ? lat : rest;
            t.append(t.length() > 0 ? " " : "").append(w);
        }
        return (lat + " " + rest).trim();
    }

    /** {district, name} for «анвар 14 микрорайон» (a name and a district, no house); else null. */
    static String[] districtAndName(String norm) {
        if (AddressWords.microdistrict(norm) != null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:^|\\s)(\\d+)\\s*микрорайон(?=\\s|$)|(?:^|\\s)микрорайон\\s+(\\d+)(?=\\s|$)").matcher(norm);
        if (!m.find()) return null;
        String d = m.group(1) != null ? m.group(1) : m.group(2);
        String name = (norm.substring(0, m.start()) + " " + norm.substring(m.end())).replaceAll("\\s+", " ").trim();
        name = bareName(name, null).replaceAll("(?:^|\\s)(?:в|на|дом)(?=\\s|$)", " ").trim();
        if (name.length() < 3) return null;
        return new String[] {d, name};
    }

    /** Farther than this only if the query names the place's city (12-28: «аку…» offered Yakutsk, 7163 km). */
    static final int VERY_FAR_M = 1000000;

    private static void dropVeryFar(List<Place> list, String query) {
        String q = query.toLowerCase(Locale.ROOT).replace('ё', 'е');
        for (int i = list.size() - 1; i >= 0; i--) {
            Place p = list.get(i);
            if (p.dist < VERY_FAR_M) continue;
            String c = p.city == null ? "" : p.city.toLowerCase(Locale.ROOT).replace('ё', 'е');
            boolean named = false;
            for (String w : q.split("[^\\p{L}\\p{N}]+")) {
                if (w.length() >= 4 && c.length() >= 4 && (c.contains(w) || w.startsWith(c.substring(0, Math.min(c.length(), 5))))) named = true;
            }
            if (!named) {
                Log.i(TAG, "dropped, " + p.dist / 1000 + " km away and its city not named: " + p.name + " / " + p.city);
                list.remove(i);
            }
        }
    }

    private static void dedupe(List<Place> list) {
        for (int i = 0; i < list.size(); i++) {
            for (int j = list.size() - 1; j > i; j--) {
                Place a = list.get(i);
                Place b = list.get(j);
                if (Geo.distance(a.lat, a.lon, b.lat, b.lon) < 40) list.remove(j);
            }
        }
    }

    private static List<String> worldVariants;

    /** Set by microdistrict() when the exact house is missing, shown on the glasses. */
    private static String note;

    /**
     * OSM addresses in district D (address tags naming it) plus the district itself
     * (place / residential area named with D), within 25 km. Exact house H if present;
     * otherwise the two numerically closest houses and the district centre, with a note.
     */
    private static List<Place> microdistrict(String d, String h, double lat, double lon) throws Exception {
        String around = String.format(Locale.US, "(around:25000,%.6f,%.6f)", lat, lon);
        String num = "(^|[^0-9])" + d + "([^0-9]|$)";
        StringBuilder q = new StringBuilder("[out:json][timeout:25];(");
        for (String key : new String[] {"addr:street", "addr:place", "addr:suburb", "addr:quarter",
                "addr:neighbourhood", "addr:district"}) {
            q.append("nwr[\"addr:housenumber\"][\"").append(key).append("\"~\"").append(num).append("\"]")
                    .append(around).append(';');
            // some houses carry the number in addr:unit only (38, 38/1)
            q.append("nwr[\"addr:unit\"][!\"addr:housenumber\"][\"").append(key).append("\"~\"").append(num)
                    .append("\"]").append(around).append(';');
        }
        q.append("nwr[\"place\"~\"neighbourhood|suburb|quarter|locality|city_block\"][\"name\"~\"").append(num)
                .append("\"]").append(around).append(';');
        q.append("way[\"landuse\"=\"residential\"][\"name\"~\"").append(num).append("\"]").append(around).append(';');
        q.append(");out center tags ").append(DISTRICT_LIMIT).append(';');
        String json = MapFetcher.quickQuery(q.toString());
        if (json == null) return null;
        JSONArray els = new JSONObject(json).getJSONArray("elements");
        if (els.length() >= DISTRICT_LIMIT) {
            Log.i(TAG, "district " + d + ": Overpass limit " + DISTRICT_LIMIT + " reached, some houses may be missing");
        }
        List<Place> exact = new ArrayList<Place>();
        List<Place> siblings = new ArrayList<Place>(); // 38/1 for 38 and the other way round
        String hKey = houseKey(h);
        List<Place> houses = new ArrayList<Place>();
        List<Integer> houseNums = new ArrayList<Integer>();
        Place district = null;
        int hn = leadingInt(h);
        for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.getJSONObject(i);
            JSONObject tags = e.optJSONObject("tags");
            if (tags == null) continue;
            double plat;
            double plon;
            if (e.has("lat")) {
                plat = e.getDouble("lat");
                plon = e.getDouble("lon");
            } else if (e.has("center")) {
                plat = e.getJSONObject("center").getDouble("lat");
                plon = e.getJSONObject("center").getDouble("lon");
            } else {
                continue;
            }
            Place p = new Place();
            p.lat = plat;
            p.lon = plon;
            p.dist = (int) Math.round(Geo.distance(lat, lon, plat, plon));
            String house = tags.optString("addr:housenumber", "");
            if (house.length() == 0) house = tags.optString("addr:unit", "");
            if (house.length() == 0) {
                if (district == null || p.dist < district.dist) {
                    p.name = tags.optString("name", d + " микрорайон") + " (центр)";
                    p.city = tags.optString("addr:city", "");
                    district = p;
                }
                continue;
            }
            String where = tags.optString("addr:street", tags.optString("addr:place",
                    tags.optString("addr:suburb", tags.optString("addr:quarter", d + " мкр"))));
            String own = tags.optString("name", "");
            p.name = own.length() > 0 ? own : where + ", " + house;
            p.city = tags.optString("addr:city", "");
            String key = houseKey(house);
            p.district = d + " мкр"; // the house belongs to the district asked for
            if (key.equals(hKey)) {
                exact.add(p);
            } else if (hn >= 0 && leadingInt(house) == hn) {
                siblings.add(p);
            } else if (leadingInt(house) >= 0) {
                houses.add(p);
                houseNums.add(leadingInt(house));
            }
        }
        Log.i(TAG, "district " + d + ": " + els.length() + " objects, exact " + exact.size() + ", same number "
                + siblings.size() + ", houses " + houses.size() + ", centre " + (district != null));
        if (!exact.isEmpty()) {
            // the exact house first, then e.g. 38/1 as a near one
            for (int k = 0; k < siblings.size() && exact.size() < MAX; k++) exact.add(siblings.get(k));
            note = exact.size() > 1 ? Lang.t("Нашёл. Рядом тот же номер:", "Found. Same number nearby:") : null;
            return exact;
        }
        if (!siblings.isEmpty()) {
            note = Lang.t("Дома ", "House ") + h + Lang.t(" нет на карте. Тот же номер:", " is not on the map. Same number:");
            List<Place> out = new ArrayList<Place>(siblings);
            if (district != null) out.add(district);
            return out;
        }
        List<Place> out = new ArrayList<Place>();
        if (hn >= 0 && !houses.isEmpty()) {
            // the two numerically closest houses: "дома 10 нет, есть 9 и 11"
            for (int k = 0; k < 2 && !houses.isEmpty(); k++) {
                int best = 0;
                for (int j = 1; j < houses.size(); j++) {
                    if (Math.abs(houseNums.get(j) - hn) < Math.abs(houseNums.get(best) - hn)) best = j;
                }
                out.add(houses.remove(best));
                houseNums.remove(best);
            }
        }
        if (district != null) out.add(district);
        if (!out.isEmpty()) note = Lang.t("Дома ", "House ") + h + Lang.t(" нет на карте. Рядом:", " is not on the map. Nearby:");
        return out;
    }

    static final int DISTRICT_LIMIT = 1000;

    /** House number for comparing: lower case, no spaces, "38 к 1" / "38-1" → "38/1". */
    static String houseKey(String s) {
        String k = s.toLowerCase(Locale.ROOT).replace(" ", "");
        k = k.replaceAll("(корпус|корп|к|-|\\\\)", "/");
        return k;
    }

    private static int leadingInt(String s) {
        int i = 0;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == 0 || i > 6) return -1;
        return Integer.parseInt(s.substring(0, i));
    }

    private static String cachedCity;
    private static double cachedLat = 999;
    private static double cachedLon = 999;

    /** City name at a point (Nominatim reverse, zoom 10), cached within 5 km; "" if unknown. */
    static String cityAt(double lat, double lon) {
        if (cachedCity != null && Geo.distance(lat, lon, cachedLat, cachedLon) < 5000) return cachedCity;
        HttpURLConnection c = null;
        try {
            String url = String.format(Locale.US,
                    "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&accept-language=" + Lang.t("ru", "en") + "&lat=%.5f&lon=%.5f",
                    lat, lon);
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.5");
            if (c.getResponseCode() != 200) return "";
            JSONObject o = new JSONObject(MapFetcher.readAll(c.getInputStream()));
            JSONObject a = o.optJSONObject("address");
            String city = a == null ? o.optString("name", "") : a.optString("city", a.optString("town",
                    a.optString("village", o.optString("name", ""))));
            cachedCity = city;
            cachedLat = lat;
            cachedLon = lon;
            return city;
        } catch (Exception e) {
            return "";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Nominatim search; span = half size of the bounding box in degrees, 0 = anywhere. */
    private static List<Place> nominatim(String query, double lat, double lon, double span, boolean havePos) {
        if (cancelled()) return null; // a newer search came: no more requests for this one
        StringBuilder url = new StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5")
                .append("&addressdetails=1&accept-language=").append(Lang.t("ru", "en"));
        HttpURLConnection c = null;
        try {
            url.append("&q=").append(URLEncoder.encode(query, "UTF-8"));
            if (span > 0) {
                double dLon = span / Math.max(0.2, Math.cos(Math.toRadians(lat)));
                url.append(String.format(Locale.US, "&viewbox=%.5f,%.5f,%.5f,%.5f&bounded=1",
                        lon - dLon, lat + span, lon + dLon, lat - span));
            }
            c = (HttpURLConnection) new URL(url.toString()).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.5");
            if (c.getResponseCode() != 200) return null;
            JSONArray arr = new JSONArray(MapFetcher.readAll(c.getInputStream()));
            List<Place> out = new ArrayList<Place>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (airportQuery(query) && !"aeroway".equals(o.optString("category", o.optString("class", "")))) {
                    Log.i(TAG, "nominatim «" + query + "»: not an airport «" + o.optString("name") + "» dropped");
                    continue;
                }
                if (hotelQuery(query) && !"tourism".equals(o.optString("category", o.optString("class", "")))) {
                    Log.i(TAG, "nominatim «" + query + "»: not a hotel «" + o.optString("name") + "» dropped");
                    continue;
                }
                if (bareLocality(o, query)) {
                    Log.i(TAG, "nominatim «" + query + "»: locality «" + o.optString("name") + "» dropped");
                    continue;
                }
                Place p = new Place();
                p.lat = o.getDouble("lat");
                p.lon = o.getDouble("lon");
                JSONObject a = o.optJSONObject("address");
                String dn = o.optString("display_name", query);
                String[] parts = dn.split(",\\s*");
                String nm = o.optString("name", "");
                if (a != null && a.has("house_number")) {
                    String road = a.optString("road", a.optString("suburb", a.optString("quarter",
                            a.optString("neighbourhood", ""))));
                    String addr = (road.length() > 0 ? road + ", " : "") + a.optString("house_number");
                    // a named place (hotel, shop) keeps its name; an unnamed one shows its type;
                    // the address comes after
                    String kind = kindName(o.optString("type", ""));
                    p.name = nm.length() > 0 ? nm + " · " + addr : kind != null ? kind + " · " + addr : addr;
                } else {
                    String kind = kindName(o.optString("type", ""));
                    p.name = nm.length() > 0 ? nm : kind != null ? kind + " · " + parts[0] : parts[0];
                }
                if (a != null) {
                    p.city = a.optString("city", a.optString("town", a.optString("village",
                            a.optString("state", ""))));
                }
                p.dist = havePos ? (int) Math.round(Geo.distance(lat, lon, p.lat, p.lon)) : -1;
                out.add(p);
            }
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * A city, town, district or admin area the query did not name: Nominatim returns one when
     * nothing else matched (the centre of Aktau for an unknown hotel). Not a hit.
     */
    private static boolean bareLocality(JSONObject o, String query) {
        String cat = o.optString("category", o.optString("class", ""));
        String type = o.optString("type", "");
        String at = o.optString("addresstype", "");
        boolean area = "boundary".equals(cat)
                || ("place".equals(cat) && type.matches("city|town|village|hamlet|suburb|quarter|neighbourhood|county|state|region|country|municipality|borough|isolated_dwelling|locality"))
                || at.matches("city|town|village|suburb|county|state|country|municipality|borough");
        if (!area) return false;
        String name = o.optString("name", "").toLowerCase(Locale.ROOT);
        if (name.length() == 0) return true;
        String q = query.toLowerCase(Locale.ROOT);
        String stem = name.length() > 4 ? name.substring(0, 4) : name;
        return !q.contains(stem); // asked for by name ("14 микрорайон") is fine
    }

    /** Russian word for common OSM place types (Nominatim "type"), or null. */
    static String kindName(String t) {
        String[][] k = {{"police", "полиция"}, {"fire_station", "пожарная часть"}, {"hospital", "больница"},
                {"clinic", "поликлиника"}, {"pharmacy", "аптека"}, {"cafe", "кафе"}, {"restaurant", "ресторан"},
                {"fast_food", "фастфуд"}, {"hotel", "гостиница"}, {"fuel", "АЗС"}, {"bank", "банк"},
                {"atm", "банкомат"}, {"school", "школа"}, {"kindergarten", "детский сад"},
                {"supermarket", "супермаркет"}, {"mall", "торговый центр"}, {"marketplace", "рынок"},
                {"post_office", "почта"}, {"bus_station", "автовокзал"}, {"station", "вокзал"},
                {"place_of_worship", "храм"}, {"mosque", "мечеть"}, {"parking", "парковка"},
                {"townhall", "администрация"}, {"university", "университет"}, {"dentist", "стоматология"}};
        for (String[] e : k) if (e[0].equals(t)) return e[1];
        return null;
    }

    // ---- loose search: when nothing matched exactly ---------------------------------------

    /**
     * Named places within 30 km whose name shares word starts with the query, in Latin or
     * Cyrillic ("Holiday in syside" → «Holiday Inn Seaside»). Scored by how many query words
     * match a name word loosely; at least half. Shown with a note so he confirms. Blocking.
     */
    static List<Place> loose(String query, double lat, double lon) {
        List<String> words = new ArrayList<String>();
        for (String w : query.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 3 && !CITY_WORDS.contains(w)) words.add(w);
        }
        if (words.isEmpty()) return null;
        Set<String> stems = new LinkedHashSet<String>();
        for (String w : words) {
            for (String v : new String[] {w, translit(w)}) {
                stems.add(stem(v));
                // one letter misheard or extra ("ирбис" → ibis): every one-letter-less start
                if (v.length() >= 4 && v.length() <= 8) {
                    for (int k = 0; k < Math.min(4, v.length()); k++) {
                        stems.add(stem(v.substring(0, k) + v.substring(k + 1)));
                    }
                }
            }
        }
        StringBuilder alt = new StringBuilder();
        for (String st : stems) {
            if (st.length() < 3) continue;
            if (alt.length() > 0) alt.append('|');
            alt.append(st); // letters and digits only
        }
        String filter = hotelQuery(query) ? "[\"tourism\"~\"hotel|hostel|guest_house|motel|apartment\"]" : "";
        String q = String.format(java.util.Locale.US, "[out:json][timeout:20];nwr%s[\"name\"~\"(%s)\",i](around:30000,%.5f,%.5f);out center 300;",
                filter, alt, lat, lon);
        String json = MapFetcher.quickQuery(q);
        if (json == null) return null;
        List<Place> out = new ArrayList<Place>();
        try {
            org.json.JSONArray els = new org.json.JSONObject(json).getJSONArray("elements");
            for (int i = 0; i < els.length(); i++) {
                org.json.JSONObject e = els.getJSONObject(i);
                org.json.JSONObject tags = e.optJSONObject("tags");
                if (tags == null) continue;
                String name = tags.optString("name", "");
                double score = score(words, name + " " + tags.optString("name:en", "") + " " + tags.optString("name:ru", ""));
                if (score < 0.5) continue;
                Place p = new Place();
                p.name = name;
                p.lat = e.has("lat") ? e.optDouble("lat") : e.optJSONObject("center") != null ? e.optJSONObject("center").optDouble("lat") : Double.NaN;
                p.lon = e.has("lon") ? e.optDouble("lon") : e.optJSONObject("center") != null ? e.optJSONObject("center").optDouble("lon") : Double.NaN;
                if (Double.isNaN(p.lat)) continue;
                p.city = tags.optString("addr:city", "");
                p.district = tags.optString("addr:street", tags.optString("addr:suburb", tags.optString("addr:quarter",
                        tags.optString("addr:place", ""))));
                p.dist = (int) Math.round(Geo.distance(lat, lon, p.lat, p.lon));
                p.score = score;
                out.add(p);
            }
        } catch (Exception ex) {
            return null;
        }
        Collections.sort(out, new Comparator<Place>() {
            @Override
            public int compare(Place x, Place y) {
                if (x.score != y.score) return x.score > y.score ? -1 : 1;
                return x.dist - y.dist;
            }
        });
        Log.i(TAG, "loose «" + query + "»: " + out.size() + " candidates");
        return out;
    }

    private static final Set<String> CITY_WORDS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "актау", "aktau", "баку", "baku", "город", "city", "в", "на", "отель", "гостиница", "hotel"));

    private static String stem(String w) {
        return w.length() > 4 ? w.substring(0, 4) : w;
    }

    /** Share of query words matching some name word: same 4-letter start, or ≤ 1/3 edits. */
    static double score(List<String> words, String name) {
        String[] nw = name.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        int hit = 0;
        for (String w : words) {
            boolean ok = false;
            for (String cand : new String[] {w, translit(w)}) {
                for (String n : nw) {
                    if (n.length() < 2) continue;
                    if ((cand.length() >= 4 && n.startsWith(cand.substring(0, 4)))
                            || edits(cand, n) <= Math.max(1, Math.max(cand.length(), n.length()) / 3)) {
                        ok = true;
                    }
                }
            }
            if (ok) hit++;
        }
        return words.isEmpty() ? 0 : hit / (double) words.size();
    }

    static int edits(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + c);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /** Cyrillic → Latin or Latin → Cyrillic, letter by letter (rough, for matching only). */
    static String translit(String w) {
        String[] cyr = {"щ", "ш", "ч", "ж", "ю", "я", "х", "ц", "а", "б", "в", "г", "д", "е", "ё", "з", "и", "й", "к",
                "л", "м", "н", "о", "п", "р", "с", "т", "у", "ф", "ы", "э", "ъ", "ь"};
        String[] lat = {"sch", "sh", "ch", "zh", "yu", "ya", "kh", "ts", "a", "b", "v", "g", "d", "e", "e", "z", "i", "y", "k",
                "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "y", "e", "", ""};
        boolean cyrillic = w.matches(".*[а-яё].*");
        String r = w;
        if (cyrillic) {
            for (int i = 0; i < cyr.length; i++) r = r.replace(cyr[i], lat[i]);
        } else {
            String[] l2 = {"sch", "sh", "ch", "zh", "yu", "ya", "kh", "ts", "x", "w", "q", "c", "a", "b", "v", "g", "d", "e",
                    "z", "i", "y", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "h", "j"};
            String[] c2 = {"щ", "ш", "ч", "ж", "ю", "я", "х", "ц", "кс", "в", "к", "к", "а", "б", "в", "г", "д", "е",
                    "з", "и", "й", "к", "л", "м", "н", "о", "п", "р", "с", "т", "у", "ф", "х", "дж"};
            for (int i = 0; i < l2.length; i++) r = r.replace(l2[i], c2[i]);
        }
        return r;
    }

    // ---- other sources for houses OSM lacks ---------------------------------------------

    /** Centre of a city or town by name (Nominatim, settlements only); null if unknown. */
    static double[] cityCentre(String city) {
        return cityCentre(city, false);
    }

    /** {@code bigOnly}: a city or town only (a bare word must not turn into a village). */
    static double[] cityCentre(String city, boolean bigOnly) {
        HttpURLConnection c = null;
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&featureType=settlement"
                    + "&accept-language=" + Lang.t("ru", "en") + "&q=" + URLEncoder.encode(city, "UTF-8");
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "RokidNavBridge/0.5");
            if (c.getResponseCode() != 200) return null;
            org.json.JSONArray a = new org.json.JSONArray(MapFetcher.readAll(c.getInputStream()));
            if (a.length() == 0) return null;
            org.json.JSONObject o = a.getJSONObject(0);
            Log.i(TAG, "city «" + city + "»: " + o.optString("display_name"));
            String nm = o.optString("name", "").toLowerCase(Locale.ROOT);
            String st = city.toLowerCase(Locale.ROOT);
            st = st.length() > 4 ? st.substring(0, 4) : st;
            if (!nm.startsWith(st) && !translit(nm).startsWith(translit(st))) return null; // not that city
            String type = o.optString("type", "") + "/" + o.optString("addresstype", "");
            if (bigOnly && !type.matches(".*\\b(city|town)\\b.*")) return null;
            // {lat, lon, importance, 1 = city or town}
            return new double[] {Double.parseDouble(o.getString("lat")), Double.parseDouble(o.getString("lon")),
                    o.optDouble("importance", 0), type.matches(".*\\b(city|town)\\b.*") ? 1 : 0};
        } catch (Exception e) {
            Log.i(TAG, "city «" + city + "»: " + e.getClass().getSimpleName());
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Set by the bridge: the phone geocoder needs a context. */
    static volatile android.content.Context context;

    /** House-level results from the phone geocoder, labelled with their source. */
    static List<Place> external(String query, String norm, double lat, double lon) {
        String city = cityAt(lat, lon);
        String[] md = AddressWords.microdistrict(norm);
        String q = md != null ? md[0] + "-й микрорайон, " + md[1] : query;
        if (city != null && city.length() > 0 && !q.toLowerCase(java.util.Locale.ROOT).contains(city.toLowerCase(java.util.Locale.ROOT))) {
            q = city + ", " + q;
        }
        String house = md != null ? md[1] : null;
        List<Place> out = new ArrayList<Place>();
        Place g = phoneGeocoder(q, house, lat, lon);
        if (g != null) out.add(g);
        return out;
    }

    /** Android Geocoder (Google's data on his phone): only a result with the house number. */
    private static Place phoneGeocoder(String q, String house, double lat, double lon) {
        android.content.Context c = context;
        if (c == null || !android.location.Geocoder.isPresent()) return null;
        try {
            android.location.Geocoder geo = new android.location.Geocoder(c, new java.util.Locale("ru"));
            @SuppressWarnings("deprecation")
            List<android.location.Address> r = geo.getFromLocationName(q, 5, lat - 0.5, lon - 0.5, lat + 0.5, lon + 0.5);
            Log.i(TAG, "phone geocoder «" + q + "»: " + (r == null ? "null" : r.size()));
            if (r == null) return null;
            for (android.location.Address a : r) {
                String num = a.getSubThoroughfare() != null ? a.getSubThoroughfare() : a.getFeatureName();
                Log.i(TAG, "  google: " + a.getAddressLine(0) + " / house " + num);
                if (house != null && (num == null || !num.trim().equalsIgnoreCase(house))) continue;
                if (house == null && num == null) continue;
                if (house == null && a.getSubThoroughfare() == null && a.getThoroughfare() == null
                        && a.getPremises() == null) {
                    continue; // only a locality ("Актау" for an unknown hotel): not a hit
                }
                if (num != null && (num.equalsIgnoreCase(String.valueOf(a.getLocality()))
                        || num.equalsIgnoreCase(String.valueOf(a.getSubLocality()))
                        || num.equalsIgnoreCase(String.valueOf(a.getAdminArea()))
                        || num.equalsIgnoreCase(String.valueOf(a.getSubAdminArea())))) {
                    continue;
                }
                Place p = new Place();
                p.lat = a.getLatitude();
                p.lon = a.getLongitude();
                String line = a.getAddressLine(0);
                p.name = (line != null ? line.split(",\\s*(Актау|Aktau|Мангист|Казахстан)")[0] : q);
                p.city = "Google";
                p.dist = (int) Math.round(Geo.distance(lat, lon, p.lat, p.lon));
                return p;
            }
        } catch (Exception e) {
            Log.i(TAG, "phone geocoder: " + e);
        }
        return null;
    }
}
