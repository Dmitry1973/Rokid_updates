package kz.rokid.navshared;

/**
 * Where the own-position mark sits on the glasses map. Dmitry 12-28: at 585 px (55 px above
 * the 640 px edge) it was not visible; the lower edge of the HUD may be cut by the window or the
 * optics. The mark now sits at 70% of the map height, at least {@link #MIN_GAP} px above the
 * lower edge, so the road ahead still takes most of the map.
 */
public final class MapLayout {

    public static final float FRACTION = 0.70f;
    /** Menu «Метка»: share of the map height above the mark, highest first; default = index 2. */
    public static final float[] STEPS = {0.55f, 0.62f, 0.70f, 0.77f, 0.84f};
    public static final int DEFAULT_STEP = 2;
    public static final float MIN_GAP = 110;
    /** Half the mark's height (the mark is about 40 px tall). */
    public static final float MARK_HALF = 22;

    private MapLayout() {
    }

    /** Usable bottom: the view's height in layout pixels, never beyond 640. */
    public static float bottom(float viewHeightLayout) {
        return viewHeightLayout > 100 ? Math.min(640, viewHeightLayout) : 640;
    }

    public static float meRow(float top, float bottom) {
        return meRow(top, bottom, DEFAULT_STEP);
    }

    /** Row for a menu step; never closer than {@link #MIN_GAP_LOWEST} to the lower edge. */
    public static float meRow(float top, float bottom, int step) {
        int k = Math.max(0, Math.min(STEPS.length - 1, step));
        float r = top + (bottom - top) * STEPS[k];
        float gap = k <= DEFAULT_STEP ? MIN_GAP : MIN_GAP_LOWEST;
        return Math.max(top + (bottom - top) * 0.5f, Math.min(r, bottom - gap));
    }

    /** The lowest steps (chosen by him in the menu) may come this close to the lower edge. */
    public static final float MIN_GAP_LOWEST = 50;

    /** The 3D horizon reference row (screen row the camera looks at). */
    public static float lookRow(float top, float bottom) {
        return top + (bottom - top) * 0.35f;
    }
}
