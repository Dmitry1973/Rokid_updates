package kz.rokid.navshared;

import java.util.UUID;

/** Field names and constants shared by the phone bridge and the glasses HUD. */
public final class NavKeys {
    private NavKeys() {
    }

    /** RFCOMM service UUID the glasses listen on. */
    public static final UUID SPP_UUID = UUID.fromString("6b1f3a52-9d0e-4c41-8f7e-2a5c0d7e9b11");
    public static final String SPP_NAME = "RokidNav";

    /** Protocol version. */
    public static final String VERSION = "v";
    /** 1 while OsmAnd is navigating. */
    public static final String ACTIVE = "act";
    /** Distance to the next maneuver, meters. */
    public static final String DIST = "d";
    /** OsmAnd turn type (see {@link Maneuver}). */
    public static final String TURN = "tt";
    /** 1 for left-hand traffic. */
    public static final String LEFT_SIDE = "ls";
    /** Roundabout exit number, 0 if none. */
    public static final String EXIT = "ex";
    /** Street after the maneuver, may be missing. */
    public static final String STREET = "st";
    /** Turn type of the maneuver after the next one, may be missing. */
    public static final String NEXT_TURN = "ntt";
    /** Distance from the next maneuver to the one after it, meters, may be missing. */
    public static final String NEXT_DIST = "nd";
    /** Last phrase spoken by the navigator, may be missing. */
    public static final String SAY = "say";
    /** Distance left to the destination, meters (-1 unknown). */
    public static final String LEFT_DIST = "ld";
    /** Time left to the destination, seconds (-1 unknown). */
    public static final String LEFT_TIME = "lt";
    /** Arrival time "HH:mm" in the phone's time zone (the glasses clock is on Beijing time). */
    public static final String ETA = "eta";
    /** Ground speed from the phone GPS, km/h (-1 unknown). */
    public static final String SPEED = "spd";
    /** Language of the texts, "en" or "ru": sent by the glasses, the bridge follows it. */
    public static final String LANG = "lng";
    /** Position accuracy of the phone, meters. */
    public static final String ACCURACY = "acc";
    /** 1 right after the navigator reported arrival. */
    public static final String ARRIVED = "arr";
    /** State of the link to OsmAnd: ok, none (not installed), off (not allowed), wait. */
    public static final String OSMAND = "osm";
    /** Phone position, micro-degrees. */
    public static final String LAT = "la";
    public static final String LON = "lo";
    /** Course over ground from the phone GPS, degrees 0..359 (-1 unknown). */
    public static final String COURSE = "crs";
    /** Map region id ("mb" / "me" messages). */
    public static final String MAP_ID = "id";
    /** Phone compass heading, degrees, sent only while the phone screen is on (in the hand). */
    public static final String PHONE_AZIMUTH = "az";
    /** Route message: the line agrees with OsmAnd's own route (1) or not (0). */
    public static final String AGREE = "ag";
    /** Route message: OsmAnd's destination, E6. */
    public static final String DEST_LAT = "dla";
    /** Start of a route from another place («Откуда»): in find (search around it) and go. */
    public static final String FROM_LAT = "fla";
    /** Transport trip on the glasses: two short lines instead of the turn arrow (in "nav"). */
    public static final String TRANSIT_1 = "t1";
    public static final String TRANSIT_2 = "t2";
    /** Index of a transport choice (TYPE_TRANSIT_GO). */
    public static final String INDEX = "ix";
    /** In "go" with the transit profile: plan own trips; absent = Google Maps (as before 0.7). */
    public static final String OWN_TRANSIT = "ot";
    /** In "gr": the route is only a still preview of a far start (with its start in "la"/"lo"). */
    public static final String PREVIEW = "pv";

    public static String optionLabel(int i) {
        return "ol" + i;
    }
    public static final String FROM_LON = "flo";
    public static final String FROM_NAME = "fnm";
    public static final String DEST_LON = "dlo";
    /** Go: 1 = one shared route (the bridge's line is handed to OsmAnd as a GPX track). */
    public static final String SHARED = "gx";
    /** Request number of a go, echoed in its go result. */
    public static final String REQUEST = "rq";
    /** Destination name, when OsmAnd's destination is the place chosen on the glasses. */
    public static final String DEST_NAME = "dn";
    /** Phone battery, percent. */
    public static final String PHONE_BATTERY = "pb";
    /** Active OsmAnd profile key (pedestrian, car, bicycle, …), from its settings; absent if unknown. */
    public static final String OSM_PROFILE = "om";
    /** Glasses to phone (TYPE_MODE): "walk" or "drive". */
    public static final String MODE = "m";
    /** Free-text query for TYPE_GO. */
    public static final String QUERY = "q";
    /** Profile for TYPE_GO: pedestrian, car or transit. */
    public static final String PROFILE = "p";
    /** Place name for TYPE_GO with coordinates. */
    public static final String NAME = "nm";
    /** Recognized text (TYPE_ASR_RESULT) or result text (TYPE_GO_RESULT). */
    public static final String TEXT = "tx";
    /** Error text (TYPE_ASR_RESULT, TYPE_PLACES). */
    public static final String ERROR = "er";
    /** Base64 audio chunk (TYPE_ASR_DATA). */
    public static final String AUDIO = "au";
    /** 1 when the audio was cancelled (TYPE_ASR_END). */
    public static final String CANCEL = "x";
    /** Remark shown above the places (TYPE_PLACES), e.g. the exact house is missing. */
    public static final String NOTE = "nt";
    /** Number of entries (TYPE_PLACES). */
    public static final String COUNT = "n";
    /** Preview map request: the main roads (true) / a cell already sent once (true). */
    public static final String OVERVIEW = "ovr";
    public static final String AGAIN = "agn";
    /** Success flag (TYPE_GO_RESULT). */
    public static final String OK = "ok";

    /** Keys of place i in TYPE_PLACES: name, address line, lat/lon (micro-degrees), distance (m). */
    public static String placeName(int i) { return "pn" + i; }
    public static String placeAddress(int i) { return "pa" + i; }
    public static String placeLat(int i) { return "py" + i; }
    public static String placeLon(int i) { return "px" + i; }
    public static String placeDist(int i) { return "pd" + i; }

    public static final String PROFILE_WALK = "pedestrian";
    public static final String PROFILE_CAR = "car";
    public static final String PROFILE_BIKE = "bicycle";
    /** Mode message: 1 = the user changed the mode now (rebuild a running route). */
    public static final String CHANGED = "ch";

    /** OSRM line profile for an OsmAnd profile key: "car", "bike" or "foot" (null = unknown). */
    public static String lineProfile(String key) {
        if (key == null) return null;
        if (key.startsWith("bicycle") || key.startsWith("mtb") || key.startsWith("e_bike")) return "bike";
        if (isDriveProfile(key)) return "car";
        if (key.startsWith("pedestrian") || key.startsWith("hiking") || key.startsWith("walk")) return "foot";
        return null;
    }
    public static final String PROFILE_TRANSIT = "transit";

    /** True if an OsmAnd profile key is a vehicle one (drive layout). */
    public static boolean isDriveProfile(String key) {
        if (key == null) return false;
        return key.startsWith("car") || key.startsWith("truck") || key.startsWith("motorcycle")
                || key.startsWith("moped") || key.startsWith("bus") || key.startsWith("taxi")
                || key.startsWith("boat") || key.startsWith("aircraft");
    }

    /** True if an OsmAnd profile key names a travel mode (not the "browse map" default). */
    public static boolean isTravelProfile(String key) {
        return key != null && key.length() > 0 && !"default".equals(key);
    }
    /** Preview stages (PreviewStages.encode), on GO_RESULT with PREVIEW. */
    public static final String STAGES = "ps";
    /** Preview label: why it is only a preview. */
    public static final String PREVIEW_WHY = "pw";
}
