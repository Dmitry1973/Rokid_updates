package kz.rokid.navshared;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Order of Overpass servers to try. A server that answered "too busy" (429/504) or not at all is
 * rested for a while, so the next request goes straight to an independent one; when all rest,
 * the one resting longest goes first. Thread-safe.
 */
public final class ServerPicker {

    public static final long PAUSE_MS = 2 * 60 * 1000;
    private final String[] servers;
    private final Map<String, Long> restUntil = new HashMap<String, Long>();

    public ServerPicker(String... servers) {
        this.servers = servers.clone();
    }

    public synchronized List<String> order(long now) {
        List<String> ok = new ArrayList<String>();
        List<String> resting = new ArrayList<String>();
        for (String s : servers) {
            Long u = restUntil.get(s);
            if (u == null || u <= now) ok.add(s);
            else resting.add(s);
        }
        java.util.Collections.sort(resting, new java.util.Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Long.compare(restUntil.get(a), restUntil.get(b));
            }
        });
        ok.addAll(resting);
        return ok;
    }

    /** Servers not resting, best first; empty = all busy, ask none (no hammering). */
    public synchronized List<String> available(long now) {
        List<String> ok = new ArrayList<String>();
        for (String s : servers) {
            Long u = restUntil.get(s);
            if (u == null || u <= now) ok.add(s);
        }
        return ok;
    }

    /** True if every server is resting after a refusal: the user is told «сервер занят». */
    public synchronized boolean allBusy(long now) {
        return available(now).isEmpty();
    }

    /** HTTP code of an answer (-1: no answer). */
    public synchronized void result(String server, int code, long now) {
        if (code == 200) restUntil.remove(server);
        else if (code == 429 || code == 503 || code == 504 || code < 0) restUntil.put(server, now + PAUSE_MS);
    }
}
