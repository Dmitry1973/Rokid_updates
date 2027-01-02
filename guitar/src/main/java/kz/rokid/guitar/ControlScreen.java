package kz.rokid.guitar;

/**
 * A screen that can be used with the temple alone, which has only a tap and a swipe (double tap is
 * the system exit). The bottom row holds the controls: swipe chooses one, tap runs it; an adjustable
 * one then takes the swipes until the next tap. The ring keeps its direct wheel and buttons, and
 * sees the hint line in that place.
 */
abstract class ControlScreen extends Screen {
    private int focus;
    private boolean adjusting;

    ControlScreen(MainActivity a) {
        super(a);
    }

    /** Names of the controls, in the current language. */
    abstract String[] controls();

    abstract boolean adjustable(int i);

    abstract void run(int i);

    void adjust(int i, int dir) {
        wheel(dir);
    }

    /** The control got the focus. */
    void focused(int i) {}

    final boolean adjusting() {
        return adjusting;
    }

    void resetControls() {
        focus = 0;
        adjusting = false;
    }

    @Override final void templeTurn(int dir) {
        int n = controls().length;
        if (adjusting) {
            adjust(focus, dir);
            return;
        }
        focus = (focus + dir + n) % n;
        focused(focus);
    }

    @Override final void templeTap() {
        int i = focus;
        if (adjustable(i)) {
            adjusting = !adjusting;
            focused(i);
        } else {
            run(i);
        }
    }

    final void bottom(Ui u, String ringHint) {
        if (a.ringLast) {
            u.hint(ringHint);
            return;
        }
        String[] c = controls();
        float w = (Ui.W - 16f) / c.length;
        for (int i = 0; i < c.length; i++) {
            float x = 8 + (i + 0.5f) * w;
            boolean on = i == focus;
            if (on) u.frame(x - w / 2 + 3, 494, x + w / 2 - 3, Ui.BOTTOM - 2, adjusting ? 4 : 2, 2);
            u.text(on && adjusting ? "‹ " + c[i] + " ›" : c[i], x, 518, 22, on ? 2 : 1, Ui.CENTER, w - 14);
        }
    }
}
