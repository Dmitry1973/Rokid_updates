package kz.rokid.navbridge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Saved offline map areas (name, centre, radius, tile ids). Tiles of a saved area never
 * expire; deleting an area deletes the tiles no other area uses. Thread-safe.
 */
final class AreaStore {

    static final class Area {
        final String id;
        final String name;
        final double lat;
        final double lon;
        final int radiusKm;
        final long created;
        final List<String> tiles;
        /** False while still downloading or after a cancelled download. */
        final boolean complete;

        Area(String id, String name, double lat, double lon, int radiusKm, long created, List<String> tiles, boolean complete) {
            this.id = id;
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.radiusKm = radiusKm;
            this.created = created;
            this.tiles = tiles;
            this.complete = complete;
        }
    }

    private static AreaStore instance;

    static synchronized AreaStore get(Context c) {
        if (instance == null) instance = new AreaStore(c.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private final List<Area> areas = new ArrayList<Area>();
    private final Set<String> pinned = new HashSet<String>();
    private int version;

    private final Context appContext;

    private AreaStore(Context c) {
        appContext = c;
        prefs = c.getSharedPreferences("areas", Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(prefs.getString("list", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                List<String> tiles = new ArrayList<String>();
                JSONArray t = o.getJSONArray("tiles");
                for (int j = 0; j < t.length(); j++) tiles.add(t.getString(j));
                areas.add(new Area(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
                        o.getInt("r"), o.getLong("created"), tiles, o.optBoolean("complete", true)));
            }
        } catch (JSONException ignored) {
            // start empty
        }
        rebuildPinned();
    }

    synchronized List<Area> list() {
        return new ArrayList<Area>(areas);
    }

    /** Changes on every edit, so the screen can redraw the list only when needed. */
    synchronized int version() {
        return version;
    }

    synchronized boolean isPinned(String tileId) {
        return pinned.contains(tileId);
    }

    synchronized void put(Area a) {
        for (int i = 0; i < areas.size(); i++) {
            if (areas.get(i).id.equals(a.id)) {
                areas.set(i, a);
                save();
                return;
            }
        }
        areas.add(a);
        save();
    }

    /** Removes the area and returns the tile ids no remaining area uses. */
    synchronized List<String> remove(String id) {
        if (BakuMap.AREA_ID.equals(id)) BakuMap.markDeleted(appContext);
        Area gone = null;
        for (int i = 0; i < areas.size(); i++) {
            if (areas.get(i).id.equals(id)) {
                gone = areas.remove(i);
                break;
            }
        }
        save();
        List<String> orphans = new ArrayList<String>();
        if (gone != null) {
            for (String t : gone.tiles) if (!pinned.contains(t)) orphans.add(t);
        }
        return orphans;
    }

    private void rebuildPinned() {
        pinned.clear();
        for (Area a : areas) pinned.addAll(a.tiles);
    }

    private void save() {
        rebuildPinned();
        version++;
        JSONArray arr = new JSONArray();
        try {
            for (Area a : areas) {
                JSONObject o = new JSONObject();
                o.put("id", a.id);
                o.put("name", a.name);
                o.put("lat", a.lat);
                o.put("lon", a.lon);
                o.put("r", a.radiusKm);
                o.put("created", a.created);
                o.put("complete", a.complete);
                JSONArray t = new JSONArray();
                for (String s : a.tiles) t.put(s);
                o.put("tiles", t);
                arr.put(o);
            }
        } catch (JSONException ignored) {
            // cannot happen with plain values
        }
        prefs.edit().putString("list", arr.toString()).apply();
    }
}
