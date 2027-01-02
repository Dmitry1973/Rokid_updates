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
        onCourse(course, speedKmh, -1, now);
    }

    /** Walking must be proven this long before the GPS course aligns the head, ms. */
    static final long WALK_PROOF_MS = 5000;
    /** ... and this long when the course disagrees with the current heading by more than 90°. */
    static final long WALK_PROOF_FAR_MS = 10000;
    /** Worse position accuracy than this (m) proves nothing (indoors). */
    static final int MAX_ACCURACY_M = 25;

    private long walkSince = -1;
    private int walkCount;
    private int walkCourse = -1;
    private int lastSpeed = -1, lastAcc = -1;
    private long lastGoodAt = -1;
    private double walkDist;

    /**
     * Body motion from the glasses accelerometer: RMS of the linear acceleration (m/s²) over
     * about 2 s. Walking shakes the head with every step; glasses lying on a table or worn by
     * someone standing stay near zero. Indoors the GPS faked walking (3-6 km/h, course steady,
     * accuracy 13-15 m) with the glasses lying still (01-02), so numbers from the phone alone
     * prove nothing.
     */
    private double motion2 = 0;
    private long motionAt = -1;
    /** RMS at or above this (m/s²) counts as steps. Logged as "motion" for tuning. */
    static final double WALK_MOTION = 0.6;
    /** Faster than this (km/h) with good accuracy is a car or a bike: no steps needed. */
    static final int VEHICLE_SPEED = 15;
    static final int VEHICLE_ACCURACY_M = 15;

    /** Linear acceleration of the glasses (gravity removed), m/s². */
    public void onMotion(double ax, double ay, double az, long now) {
        double a2 = ax * ax + ay * ay + az * az;
        if (motionAt < 0 || now - motionAt > 1000) motion2 = a2;
        else {
            double k = Math.min(1, (now - motionAt) / 2000.0);
            motion2 += k * (a2 - motion2);
        }
        motionAt = now;
    }

    /** Current motion RMS, m/s²; -1 without accelerometer data. */
    public double motion(long now) {
        return motionAt < 0 || now - motionAt > 2000 ? -1 : Math.sqrt(motion2);
    }

    /**
     * GPS course with speed (km/h) and position accuracy (m), -1 unknown. The course aligns the
     * head only after proven walking: every update for 5 s (10 s against the current heading)
     * fast enough, accurate enough and in one direction. Indoors a standing phone gave a stale
     * course with noisy speed, and the map turned by about 180° (01-02).
     */
    public void onCourse(int course, int speedKmh, int accuracyM, long now) {
        lastSpeed = speedKmh;
        lastAcc = accuracyM;
        lastCourse = course;
        boolean vehicle = speedKmh >= VEHICLE_SPEED && accuracyM >= 0 && accuracyM <= VEHICLE_ACCURACY_M;
        boolean steps = motion(now) >= WALK_MOTION;
        boolean good = course >= 0 && speedKmh >= MIN_SPEED && (accuracyM < 0 || accuracyM <= MAX_ACCURACY_M)
                && (vehicle || steps);
        // the whole run must keep to the direction it started with (no slow drift through 30° steps)
        if (!good || walkCourse < 0 || Math.abs(wrap(course - walkCourse)) > 30) {
            walkSince = good ? now : -1;
            walkCount = good ? 1 : 0;
            walkCourse = good ? course : -1;
            walkDist = 0;
            lastGoodAt = good ? now : -1;
            return;
        }
        walkCount++;
        walkDist += speedKmh / 3.6 * Math.min(2000, now - lastGoodAt) / 1000.0;
        lastGoodAt = now;
        if (now < holdUntil || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > MAX_TURN_RATE) return;
        double diff = wrap(course - yaw);
        boolean far = !Double.isNaN(offset) && Math.abs(wrap(diff - offset)) > 90;
        if (walkCount < 4 || now - walkSince < (far ? WALK_PROOF_FAR_MS : WALK_PROOF_MS)) return;
        // covered well beyond the position error: 20 m or twice the accuracy on foot, 40 m or 3× by car
        int acc = Math.max(accuracyM, 0);
        if (walkDist < (vehicle ? Math.max(40, 3 * acc) : Math.max(20, 2 * acc))) return;
        if (Double.isNaN(offset) || now - offsetAt > OFFSET_TTL_MS || !offsetFromGps || far) offset = diff;
        else offset = wrap(offset + 0.15 * wrap(diff - offset));
        offsetAt = now;
        if (!offsetFromGps || far) {
            event = "align gps course=" + course + " speed=" + speedKmh + " acc=" + accuracyM
                    + " walked=" + (now - walkSince) + "ms dist=" + Math.round(walkDist) + "m motion="
                    + String.format(java.util.Locale.US, "%.2f", motion(now)) + (vehicle ? " vehicle" : "")
                    + " offset=" + Math.round(offset);
        }
        offsetFromGps = true;
    }

    /** The compass counts only after it held still this long (a phone just put down swings). */
    static final long COMPASS_SETTLE_MS = 3000;

    private int compassRef = -1;
    private long compassSince;
    private double compassYaw = Double.NaN;

    /**
     * Phone compass while its screen is on (held in the hand, roughly where the head looks).
     * Aligns the head yaw when there is no recent GPS alignment, so the map turns with the head
     * also before walking. Only a settled reading counts: within ±12° for 3 s with the head still.
     * No automatic re-align after that (01-02: picking the phone up from the table and holding it
     * 6 s turned the map 129° with the glasses lying still): a wrong first alignment is fixed by
     * the menu item or by the GPS course once walking is proven.
     */
    public void onPhoneCompass(int azimuth, long now) {
        if (azimuth < 0 || Double.isNaN(yaw) || now - yawAt > 2000 || yawRate > STEADY_RATE) {
            compassRef = -1;
            return;
        }
        if (compassRef < 0 || Math.abs(wrap(azimuth - compassRef)) > 12 || Math.abs(wrap(yaw - compassYaw)) > 10) {
            compassRef = azimuth;
            compassSince = now;
            compassYaw = yaw;
            return;
        }
        if (now - compassSince < COMPASS_SETTLE_MS || now < holdUntil) return;
        // The phone points wherever the hand holds it, not where the head looks, so it may
        // only give the first alignment (or one asked for in the menu), never pull it continuously:
        // that dragged the map back to the phone direction after each head turn.
        boolean first = Double.isNaN(offset) || compassWanted;
        if (!first) return;
        if (!compassWanted && offsetFromGps) return;
        compassWanted = false;
        offset = wrap(azimuth - yaw);
        offsetAt = now;
        offsetFromGps = false;
        event = "align compass az=" + azimuth
                + " settled=" + (now - compassSince) + "ms offset=" + Math.round(offset);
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
                + " rate=" + Math.round(yawRate) + " course=" + lastCourse + " speed=" + lastSpeed
                + " acc=" + lastAcc + " walk=" + (walkSince < 0 ? "-" : walkCount + "/" + Math.round(walkDist) + "m")
                + " motion=" + (motionAt < 0 ? "-" : String.format(java.util.Locale.US, "%.2f", Math.sqrt(motion2)));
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
            // the yaw change of the hold is not absorbed any more: on the device it always went
            // the same way (-2..-3 deg per swipe) and added up; the map just resumes
            holdUntil = 0;
        }
        if (mode == MODE_HEAD && !Double.isNaN(offset) && now < holdUntil) {
            source = SRC_HEAD;
            return norm(holdYaw + offset);
        }
        // the alignment is kept until GPS course or the menu changes it (game rotation vector
        // drifts slowly; dropping it after a timeout made the map jump)
        if (mode == MODE_HEAD && !Double.isNaN(offset) && !Double.isNaN(yaw) && now - yawAt < 2000) {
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
