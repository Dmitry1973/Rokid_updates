package kz.rokid.navshared;

import java.util.List;
import java.util.Locale;

/**
 * Phone-side model of the current guidance. Fed by OsmAnd callbacks (next-turn info and voice
 * prompts) and the phone GPS, it produces the {@link NavMessage} sent to the glasses.
 * Pure Java so it can be unit-tested; time is passed in by the caller.
 */
public final class Guidance {

    /** No next-turn update for this long means navigation has stopped. */
    public static final long ACTIVE_TIMEOUT_MS = 12000;
    /** How long "arrived" stays on the HUD. */
    public static final long ARRIVED_SHOW_MS = 30000;

    private long lastDirectionAt = -1;
    private int distance = -1;
    private int turnType;
    private boolean leftSide;
    private int exit;
    private String street;
    private String say;
    private int leftDistance = -1;
    private int leftTime = -1;
    private boolean hasLeftFields;

    // fallback for OsmAnd builds without leftTime / leftDistance in ADirectionInfo
    private int routeDistance = -1;
    private int routeTime = -1;
    private long routeAt = -1;

    private int nextTurn = -1;
    private int nextDist = -1;
    private long appInfoAt = -1;

    private long arrivedAt = -1;
    private int speedKmh = -1;
    private long speedAt = -1;
    private String osmand = "wait";

    /**
     * Next-turn update. leftDistance / leftTime / street are null when this OsmAnd build does
     * not send them.
     */
    public void onDirection(long now, int distanceTo, int turnType, boolean leftSide, int exit,
                            String street, Integer leftDistance, Integer leftTime) {
        this.lastDirectionAt = now;
        this.distance = distanceTo;
        this.turnType = turnType;
        this.leftSide = leftSide;
        this.exit = exit;
        if (street != null && street.trim().length() > 0) this.street = street.trim();
        else if (street != null) this.street = null;
        if (leftDistance != null && leftTime != null && (leftDistance > 0 || leftTime > 0)) {
            hasLeftFields = true;
            this.leftDistance = leftDistance;
            this.leftTime = leftTime;
        }
        if (arrivedAt >= 0 && now - arrivedAt > 5000) arrivedAt = -1; // a new route started
    }

    /**
     * Polled OsmAnd state (getAppInfo, about once a second): the reliable source, because
     * OsmAnd fires next-turn callbacks only when the position passes a route point.
     *
     * @param distanceTo distance to the next turn, or -1 if OsmAnd has no next turn
     * @param nextTurnType turn after the next one, -1 if none
     * @param nextDistance distance between the two turns, -1 if unknown
     */
    public void onAppInfo(long now, int distanceTo, int turnType, int exit, String street,
                          int leftDistance, int leftTime, int nextTurnType, int nextDistance) {
        appInfoAt = now;
        lastDirectionAt = now;
        if (distanceTo >= 0) {
            this.distance = distanceTo;
            this.turnType = turnType;
            this.exit = exit;
            this.street = street != null && street.trim().length() > 0 ? street.trim() : null;
        }
        this.nextTurn = nextTurnType;
        this.nextDist = nextDistance;
        if (leftDistance > 0 || leftTime > 0) {
            hasLeftFields = true;
            this.leftDistance = leftDistance;
            this.leftTime = leftTime;
        }
        if (arrivedAt >= 0 && now - arrivedAt > 5000 && leftDistance > 50) arrivedAt = -1;
    }

    /** True when getAppInfo data arrived recently, so callbacks must not overwrite it. */
    public boolean hasFreshAppInfo(long now) {
        return appInfoAt >= 0 && now - appInfoAt < 3000;
    }

    /** Voice prompt from OsmAnd: raw command tokens and the phrases it spoke. */
    public void onVoice(long now, List<String> commands, List<String> played) {
        if (played != null && !played.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String p : played) {
                if (p == null) continue;
                String t = p.replaceAll("<[^>]*>", "").trim();
                if (t.length() == 0) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(t);
            }
            if (sb.length() > 0) say = sb.toString();
        }
        if (commands == null) return;
        for (int i = 0; i < commands.size(); i++) {
            String c = commands.get(i);
            if ("route_new_calc".equals(c) || "route_recalc".equals(c)) {
                routeDistance = parseInt(commands, i + 1);
                routeTime = parseInt(commands, i + 2);
                routeAt = now;
            } else if ("reached_destination".equals(c)) {
                arrivedAt = now;
            }
        }
    }

    public void onSpeed(long now, float metersPerSecond) {
        speedKmh = metersPerSecond < 0 ? -1 : Math.round(metersPerSecond * 3.6f);
        speedAt = now;
    }

    public void setOsmAndState(String state) {
        osmand = state;
    }

    /** The route ended on purpose (e.g. handed to another app): stop showing turns at once. */
    public void clear() {
        lastDirectionAt = -1;
    }

    public boolean isActive(long now) {
        return lastDirectionAt >= 0 && now - lastDirectionAt < ACTIVE_TIMEOUT_MS;
    }

    public boolean isArrived(long now) {
        return arrivedAt >= 0 && now - arrivedAt < ARRIVED_SHOW_MS;
    }

    public int leftTimeAt(long now) {
        if (hasLeftFields) return leftTime;
        if (routeTime >= 0 && routeAt >= 0) return Math.max(0, routeTime - (int) ((now - routeAt) / 1000));
        return -1;
    }

    /**
     * Builds the message for the glasses.
     *
     * @param clockMinutesNow local wall-clock time of the phone, minutes since midnight
     */
    public NavMessage toMessage(long now, int clockMinutesNow) {
        NavMessage m = new NavMessage(NavMessage.TYPE_NAV);
        m.put(NavKeys.VERSION, NavMessage.VERSION);
        m.put(NavKeys.OSMAND, osmand);
        boolean active = isActive(now);
        boolean arrived = isArrived(now);
        m.put(NavKeys.ACTIVE, active && !arrived);
        m.put(NavKeys.ARRIVED, arrived);
        if (speedAt >= 0 && now - speedAt < 5000) m.put(NavKeys.SPEED, speedKmh);
        if (!active) return m;
        m.put(NavKeys.DIST, distance);
        m.put(NavKeys.TURN, turnType);
        m.put(NavKeys.LEFT_SIDE, leftSide);
        m.put(NavKeys.EXIT, exit);
        m.put(NavKeys.STREET, street);
        m.put(NavKeys.SAY, say);
        if (nextTurn > 0) {
            m.put(NavKeys.NEXT_TURN, nextTurn);
            if (nextDist >= 0) m.put(NavKeys.NEXT_DIST, nextDist);
        }
        if (hasLeftFields) m.put(NavKeys.LEFT_DIST, leftDistance);
        int lt = leftTimeAt(now);
        if (lt >= 0) {
            m.put(NavKeys.LEFT_TIME, lt);
            m.put(NavKeys.ETA, clock(clockMinutesNow + (lt + 30) / 60));
        }
        return m;
    }

    public static String clock(int minutes) {
        int m = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60);
    }

    private static int parseInt(List<String> list, int i) {
        if (i >= list.size()) return -1;
        try {
            return (int) Math.round(Double.parseDouble(list.get(i).trim()));
        } catch (NumberFormatException e) {
            return -1;
        } catch (NullPointerException e) {
            return -1;
        }
    }
}
