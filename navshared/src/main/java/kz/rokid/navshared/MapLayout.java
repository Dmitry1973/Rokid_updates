package kz.rokid.navshared;

/**
 * Map window on the glasses and the own-position mark in it. Dmitry 12-28: the mark at 585 px
 * (of 640) was not visible, the lower strip of the HUD seems out of his sight. He wants it as
 * in ordinary navigation apps: about 5% of the map window's height above its lower edge. So the
 * map window ends at {@link #WINDOW_BOTTOM} (nothing is drawn below it) and the mark sits just
 * above that edge.
 */
public final class MapLayout {

    /** Lower edge of the map window, layout pixels. One constant: adjust after he has looked. */
    public static final float WINDOW_BOTTOM = 528;
    /** Mark above the lower edge, share of the window height (as in navigation apps). */
    public static final float ABOVE_EDGE = 0.05f;
    /** Half the mark's height (the mark is about 40 px tall); it must fit whole in the window. */
    public static final float MARK_HALF = 22;

    private MapLayout() {
    }

    /** Lower edge of the map window: the constant, or the view's height if that is less. */
    public static float bottom(float viewHeightLayout) {
        return viewHeightLayout > 100 ? Math.min(WINDOW_BOTTOM, viewHeightLayout) : WINDOW_BOTTOM;
    }

    public static float meRow(float top, float bottom) {
        return bottom - Math.max((bottom - top) * ABOVE_EDGE, MARK_HALF + 4);
    }

    /** The 3D reference row (screen row the camera looks at). */
    public static float lookRow(float top, float bottom) {
        return top + (bottom - top) * 0.35f;
    }
}
