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
    /** Glasses to phone (TYPE_MODE): "walk" or "drive". */
    public static final String MODE = "m";
    /** Free-text query for TYPE_GO. */
    public static final String QUERY = "q";
    /** OsmAnd profile for TYPE_GO: pedestrian or car. */
    public static final String PROFILE = "p";
}
