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
        if (speedKmh < MIN_SPEED || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > MAX_TURN_RATE) return;
        double diff = wrap(course - yaw);
        if (Double.isNaN(offset) || now - offsetAt > OFFSET_TTL_MS || !offsetFromGps) offset = diff;
        else offset = wrap(offset + 0.15 * wrap(diff - offset));
        offsetAt = now;
        offsetFromGps = true;
    }

    /**
     * Phone compass while its screen is on (held in the hand, roughly where the head looks).
     * Aligns the head yaw when there is no recent GPS alignment, so the map turns with the head
     * also before walking. Never overrides a GPS alignment younger than a minute.
     */
    public void onPhoneCompass(int azimuth, long now) {
        if (azimuth < 0 || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > MAX_TURN_RATE) return;
        if (offsetFromGps && now - offsetAt < 60000) return;
        double diff = wrap(azimuth - yaw);
        if (Double.isNaN(offset) || offsetFromGps || now - offsetAt > OFFSET_TTL_MS) offset = diff;
        else offset = wrap(offset + 0.2 * wrap(diff - offset));
        offsetAt = now;
        offsetFromGps = false;
    }

    /** Heading for the map, degrees 0..359, or -1 for north up. */
    public int heading(int mode, long now) {
        if (mode == MODE_NORTH) {
            source = SRC_NORTH;
            return -1;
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
