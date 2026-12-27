package kz.rokid.navshared;

/**
 * Head pitch moves the 3D camera: looking up shows farther ahead (flatter camera), looking
 * down shows the ground nearby (steeper camera). Pitch counts from a neutral position that
 * follows the head slowly (about 30 s), with a dead zone and smoothing, so walking does not
 * shake the map and a new resting head angle becomes the neutral one.
 */
public final class PitchCamera {
    static final double DEAD_ZONE = 4;
    static final double GAIN = 1.2;
    static final double MIN_TILT = 20;
    static final double MAX_TILT = 80;
    static final double NEUTRAL_TAU_MS = 30000;
    static final double SMOOTH_TAU_MS = 300;

    private double neutral = Double.NaN;
    private double smooth;
    private long at;

    /** Head pitch in degrees, positive = looking up. */
    public void onPitch(double deg, long now) {
        if (Double.isNaN(neutral) || now - at > 5000) {
            neutral = deg;
            smooth = 0;
            at = now;
            return;
        }
        double dt = Math.max(0, now - at);
        at = now;
        neutral += (deg - neutral) * Math.min(1, dt / NEUTRAL_TAU_MS);
        double d = deg - neutral;
        double a = Math.abs(d) - DEAD_ZONE;
        double target = a <= 0 ? 0 : Math.signum(d) * a;
        smooth += (target - smooth) * Math.min(1, dt / SMOOTH_TAU_MS);
    }

    /** Camera tilt (degrees down from horizontal) for the given base tilt. */
    public double tilt(double base) {
        return Math.max(MIN_TILT, Math.min(MAX_TILT, base - GAIN * smooth));
    }
}
