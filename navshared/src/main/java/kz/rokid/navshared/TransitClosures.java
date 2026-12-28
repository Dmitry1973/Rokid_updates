package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Known closures that OSM may not show yet. A line through a closed section is split there,
 * so no trip rides across it. Remove an entry when it has passed (or let its date expire).
 */
public final class TransitClosures {

    private TransitClosures() {
    }

    /** mode, stop A (name words), stop B, closed until (UTC, exclusive), source. */
    private static final Object[][] CLOSED = {
            // Baku metro: no trains 28 May ↔ Nizami from 2026-08-15, about 11 months
            // (ru.apa.az 15.08.2026); 28 May station itself and Jafar Jabbarly → Khatai run.
            {"subway", new String[] {"28 may", "28 мая"}, new String[] {"nizami", "низами"}, utc(2027, 7, 15)},
    };

    private static long utc(int y, int m, int d) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(y, m - 1, d);
        return c.getTimeInMillis();
    }

    private static boolean named(String name, String[] words) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).replace('ə', 'a');
        for (String w : words) if (n.contains(w)) return true;
        return false;
    }

    private static boolean closed(TransitRoute r, int i, long now) {
        for (Object[] c : CLOSED) {
            if (now >= (Long) c[3] || !c[0].equals(r.mode)) continue;
            String[] a = (String[]) c[1], b = (String[]) c[2];
            String x = r.name(i), y = r.name(i + 1);
            if (named(x, a) && named(y, b) || named(x, b) && named(y, a)) return true;
        }
        return false;
    }

    /** The lines with every closed section cut out (pieces of fewer than two stops dropped). */
    public static List<TransitRoute> apply(List<TransitRoute> routes, long now) {
        List<TransitRoute> out = new ArrayList<TransitRoute>(routes.size());
        for (TransitRoute r : routes) {
            int start = 0;
            boolean cut = false;
            for (int i = 0; i + 1 < r.size(); i++) {
                if (!closed(r, i, now)) continue;
                cut = true;
                piece(r, start, i, out);
                start = i + 1;
            }
            if (!cut) out.add(r);
            else piece(r, start, r.size() - 1, out);
        }
        return out;
    }

    private static void piece(TransitRoute r, int from, int to, List<TransitRoute> out) {
        if (to - from < 1) return;
        String[] nm = new String[to - from + 1];
        System.arraycopy(r.names, from, nm, 0, nm.length);
        TransitRoute p = new TransitRoute(r.ref, r.mode, r.to, r.intervalMin, r.straight(from, to), nm);
        p.id = r.id;
        p.shape = r.shape; // its stops lie on the same streets
        out.add(p);
    }
}
