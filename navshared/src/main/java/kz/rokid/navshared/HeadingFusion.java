package kz.rokid.navshared;

/**
 * Map heading on the glasses. The glasses have no magnetometer, so the head yaw from the
 * gyro (game rotation vector) is only relative. While walking, the GPS course tells where the
 * head points (people mostly look where they go), which gives the yaw offset; after that the
 * map turns with the head, also when standing. Without that, the last GPS course is held.
 */
public final class HeadingFusion {

    /** Map follows the head (aligned by the GPS course while moving). */
    public static final int MODE_HEAD = 0;
    /** Map follows the GPS course only (held while standing). */
    public static final int MODE_COURSE = 1;
    /** North up. */
    public static final int MODE_NORTH = 2;

    /** Where the heading came from, for the hint on the map. */
    public static final int SRC_NONE = 0;
    public static final int SRC_COURSE = 1;
    public static final int SRC_HEAD = 2;
    public static final int SRC_NORTH = 3;

    /** Minimum speed for trusting the GPS course, km/h. */
    static final int MIN_SPEED = 3;
    /** Head turning faster than this (deg/s) means looking around: no alignment. */
    static final double MAX_TURN_RATE = 20;
    /** An alignment older than this is dropped (gyro drift). */
    static final long OFFSET_TTL_MS = 10 * 60 * 1000L;

    private double yaw = Double.NaN;
    private long yawAt;
    private double yawRate;
    private double offset = Double.NaN;
    private long offsetAt;
    private int lastCourse = -1;
    /** The offset came from walking with a GPS course (better than the phone compass). */
    private boolean offsetFromGps;
    private int source = SRC_NONE;
    private long holdUntil;
    private double holdYaw;
    private String event;
    private boolean compassWanted;
    static final long HOLD_MS = 1000;
    /** Head slower than this (deg/s) counts as steady for a compass alignment. */
    static final double STEADY_RATE = 8;
    /** A compass alignment is refreshed after this long (gyro drift is slow). */
    static final long COMPASS_REFRESH_MS = 5 * 60 * 1000L;

    /** Head yaw from the gyro, degrees (any zero). */
    public void onHead(double yawDeg, long now) {
        if (!Double.isNaN(yaw) && now > yawAt) {
            double rate = Math.abs(wrap(yawDeg - yaw)) * 1000.0 / (now - yawAt);
            yawRate = yawRate * 0.8 + rate * 0.2;
        }
        yaw = yawDeg;
        yawAt = now;
    }

    /** GPS course from the phone (degrees, -1 unknown) and speed (km/h, -1 unknown). */
    public void onCourse(int course, int speedKmh, long now) {
        if (course < 0) return;
        int prev = lastCourse;
        lastCourse = course;
        // GPS noise while standing gives random courses: need two in a row that agree
        if (prev < 0 || Math.abs(wrap(course - prev)) > 30) return;
        if (now < holdUntil || speedKmh < MIN_SPEED || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > MAX_TURN_RATE) return;
        double diff = wrap(course - yaw);
        if (Double.isNaN(offset) || now - offsetAt > OFFSET_TTL_MS || !offsetFromGps) offset = diff;
        else offset = wrap(offset + 0.15 * wrap(diff - offset));
        offsetAt = now;
        if (!offsetFromGps) event = "align gps course=" + course + " offset=" + Math.round(offset);
        offsetFromGps = true;
    }

    /**
     * Phone compass while its screen is on (held in the hand, roughly where the head looks).
     * Aligns the head yaw when there is no recent GPS alignment, so the map turns with the head
     * also before walking. Never overrides a GPS alignment younger than a minute.
     */
    public void onPhoneCompass(int azimuth, long now) {
        if (azimuth < 0 || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > STEADY_RATE) return;
        if (now < holdUntil) return;
        // The phone points wherever the hand holds it, not where the head looks, so it may
        // only give the first alignment (or refresh an old one), never pull it continuously:
        // that dragged the map back to the phone direction after each head turn.
        boolean stale = Double.isNaN(offset) || now - offsetAt > COMPASS_REFRESH_MS || compassWanted;
        if (!stale) return;
        if (!compassWanted && offsetFromGps && now - offsetAt < OFFSET_TTL_MS) return;
        compassWanted = false;
        offset = wrap(azimuth - yaw);
        offsetAt = now;
        offsetFromGps = false;
        event = "align compass az=" + azimuth + " offset=" + Math.round(offset);
    }

    /**
     * A temple swipe or tap: the finger can nudge the glasses on the head. Hold the shown
     * heading for a second, then keep the yaw change of that second out of the map (up to 15°).
     */
    public void hold(long now) {
        if (Double.isNaN(yaw)) return;
        if (now >= holdUntil) holdYaw = yaw;
        holdUntil = now + HOLD_MS;
    }

    /** Menu «Выровнять по телефону»: the next steady compass reading sets the alignment. */
    public void requestCompass() {
        compassWanted = true;
    }

    public String debug() {
        return "yaw=" + (Double.isNaN(yaw) ? "-" : String.valueOf(Math.round(yaw)))
                + " offset=" + (Double.isNaN(offset) ? "-" : String.valueOf(Math.round(offset)))
                + " from=" + (Double.isNaN(offset) ? "-" : offsetFromGps ? "gps" : "compass")
                + " rate=" + Math.round(yawRate) + " course=" + lastCourse;
    }

    /** Last alignment change as text for the log, or null; cleared by the call. */
    public String takeEvent() {
        String e = event;
        event = null;
        return e;
    }

    public int heading(int mode, long now) {
        if (mode == MODE_NORTH) {
            source = SRC_NORTH;
            return -1;
        }
        if (holdUntil > 0 && now >= holdUntil) {
            double nudge = Double.isNaN(yaw) ? 0 : wrap(yaw - holdYaw);
            if (!Double.isNaN(offset) && Math.abs(nudge) <= 15 && Math.abs(nudge) >= 1) {
                offset = wrap(offset - nudge);
                event = "touch nudge " + Math.round(nudge) + " absorbed, offset=" + Math.round(offset);
            }
            holdUntil = 0;
        }
        if (mode == MODE_HEAD && !Double.isNaN(offset) && now < holdUntil && now - offsetAt < OFFSET_TTL_MS) {
            source = SRC_HEAD;
            return norm(holdYaw + offset);
        }
        if (mode == MODE_HEAD && !Double.isNaN(offset) && !Double.isNaN(yaw) && now - offsetAt < OFFSET_TTL_MS
                && now - yawAt < 2000) {
            source = SRC_HEAD;
            return norm(yaw + offset);
        }
        if (lastCourse >= 0) {
            source = SRC_COURSE;
            return lastCourse;
        }
        source = SRC_NONE;
        return -1;
    }

    /** Source of the last heading() result. */
    public int source() {
        return source;
    }

    public boolean aligned() {
        return !Double.isNaN(offset);
    }

    static double wrap(double d) {
        d = d % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    static int norm(double d) {
        int v = (int) Math.round(d) % 360;
        return v < 0 ? v + 360 : v;
    }
}
