package kz.rokid.guitar;

/** Turns level and pitch frames (32 ms) into separate notes. Pure Java. */
final class NoteGate {
    private double floor = -1;
    private double p1, p2, p3;
    private int attackAge = 99;
    private int candidate = -1, same, last = -1;

    void reset() {
        p1 = p2 = p3 = 0;
        attackAge = 99;
        candidate = last = -1;
        same = 0;
    }

    boolean loud(double rms) {
        return rms > Math.max(8, Math.min(floor * 2.5, 400));
    }

    /** midi = -1: no pitch. Returns a note once, when it is sure, else -1. */
    int step(double rms, int midi) {
        floor = floor < 0 ? rms : rms < floor ? floor * 0.8 + rms * 0.2 : floor * 1.004 + 0.02;
        double before = Math.min(p1, Math.min(p2, p3));
        if (loud(rms) && rms > before * 1.5 + 2) {
            if (attackAge > 3) last = -1; // the same pitch may come again
            attackAge = 0;
        } else {
            attackAge++;
        }
        p3 = p2;
        p2 = p1;
        p1 = rms;
        if (midi < 0) {
            same = 0;
            candidate = -1;
            if (!loud(rms)) last = -1;
            return -1;
        }
        same = midi == candidate ? same + 1 : 1;
        candidate = midi;
        // the analysis window is 128 ms: right after an attack it still holds the old note
        if (same < 2 || attackAge < 2 || midi == last) return -1;
        last = midi;
        return midi;
    }
}
