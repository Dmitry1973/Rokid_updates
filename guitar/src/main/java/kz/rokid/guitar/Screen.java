package kz.rokid.guitar;

/** One screen. Input: wheel turn, press, menu button, back. */
abstract class Screen {
    final MainActivity a;

    Screen(MainActivity a) {
        this.a = a;
    }

    abstract void draw(Ui u);

    void wheel(int dir) {}

    void ok() {}

    void menu() {
        a.pop();
    }

    /** Swipe on the temple. */
    void templeTurn(int dir) {
        wheel(dir);
    }

    /** Tap on the temple. */
    void templeTap() {
        ok();
    }

    /** false = not used here: leave the screen. */
    boolean back() {
        return false;
    }

    /** On top again (also after the glasses wake up). */
    void enter() {}

    /** Covered, closed or the app is in the background: stop sound and microphone. */
    void leave() {}

    /** Removed for good. */
    void closed() {}

    boolean moving() {
        return false;
    }
}
