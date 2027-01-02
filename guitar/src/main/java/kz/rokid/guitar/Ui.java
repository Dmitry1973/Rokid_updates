package kz.rokid.guitar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

/**
 * Drawing helpers for the mono green HUD, in 480 x 640 units. Black = transparent.
 * Nothing goes below BOTTOM: that edge is hard to see on the RV101.
 */
final class Ui {
    static final int W = 480, BOTTOM = 528;
    static final int LEFT = 0, CENTER = 1, RIGHT = 2;
    private static final int FULL = Color.rgb(0, 255, 0), DIM = Color.argb(150, 0, 255, 0), FAINT = Color.argb(80, 0, 255, 0);

    Canvas c;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

    Ui() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        fill.setStyle(Paint.Style.FILL);
    }

    static int shade(int level) {
        return level >= 2 ? FULL : level == 1 ? DIM : level == 0 ? FAINT : Color.BLACK;
    }

    float width(String s, float size) {
        text.setTextSize(size);
        return text.measureText(s);
    }

    /** level: 2 bright, 1 dim, 0 faint, -1 black. Shrinks to fit maxW. */
    void text(String s, float x, float y, float size, int level, int align, float maxW) {
        float w = width(s, size);
        if (w > maxW) {
            size = Math.max(15, size * maxW / w);
            w = width(s, size);
            while (w > maxW && s.length() > 2) {
                s = s.substring(0, s.length() - 2) + "…";
                w = width(s, size);
            }
        }
        text.setColor(shade(level));
        c.drawText(s, align == LEFT ? x : align == CENTER ? x - w / 2 : x - w, y, text);
    }

    void text(String s, float x, float y, float size, int level, int align) {
        text(s, x, y, size, level, align, W - 24);
    }

    void line(float x1, float y1, float x2, float y2, float w, int level) {
        line.setColor(shade(level));
        line.setStrokeWidth(w);
        c.drawLine(x1, y1, x2, y2, line);
    }

    void dot(float x, float y, float r, int level) {
        fill.setColor(shade(level));
        c.drawCircle(x, y, r, fill);
    }

    void ring(float x, float y, float r, float w, int level) {
        line.setColor(shade(level));
        line.setStrokeWidth(w);
        c.drawCircle(x, y, r, line);
    }

    void box(float l, float t, float r, float b, int level) {
        fill.setColor(shade(level));
        c.drawRect(l, t, r, b, fill);
    }

    void frame(float l, float t, float r, float b, float w, int level) {
        line.setColor(shade(level));
        line.setStrokeWidth(w);
        c.drawRect(l, t, r, b, line);
    }

    /** dir +1 = down stroke, -1 = up stroke. */
    void arrow(float x, float top, float bottom, int dir, float w, int level) {
        line(x, top, x, bottom, w, level);
        float y = dir > 0 ? bottom : top, k = dir > 0 ? -1 : 1, s = (bottom - top) * 0.28f;
        line(x, y, x - s, y + k * s, w, level);
        line(x, y, x + s, y + k * s, w, level);
    }

    /** A tick drawn by lines: the glasses' font may lack the sign. */
    void tick(float x, float y, float size, int level) {
        float w = Math.max(2.5f, size * 0.14f);
        line(x - size * 0.4f, y - size * 0.35f, x - size * 0.1f, y, w, level);
        line(x - size * 0.1f, y, x + size * 0.45f, y - size * 0.75f, w, level);
    }

    void title(String s, String right) {
        text(s, 14, 38, 28, 2, LEFT, right.length() > 0 ? 270 : W - 28);
        if (right.length() > 0) text(right, W - 14, 36, 21, 1, RIGHT, 180);
        line(14, 52, W - 14, 52, 1.5f, 0);
    }

    void hint(String s) {
        text(s, W / 2f, BOTTOM - 8, 18, 1, CENTER);
    }

    /** Microphone level, thin bar. */
    void level(double v, float y) {
        line(120, y, 360, y, 4, 0);
        if (v > 0.02) line(120, y, 120 + (float) (240 * v), y, 4, 2);
    }

    /** Chord diagram, thick string on the left (on the right for a left-hander). */
    void chord(Chord.Shape s, Tuning t, float x, float y, float w, float h, boolean lefty, boolean bright) {
        int lv = bright ? 2 : 1, rows = Math.max(4, s.highest() - Math.max(1, s.lowest()) + 1);
        int top = s.highest() <= rows ? 1 : s.lowest();
        float dx = w / 5, dy = h / rows, r = Math.min(dx, dy) * 0.38f;
        line(x, y, x + w, y, top == 1 ? 7 : 2, lv);
        for (int i = 1; i <= rows; i++) line(x, y + i * dy, x + w, y + i * dy, 1.5f, 0);
        if (top > 1) text("" + top, x - r - 8, y + dy * 0.5f + h * 0.03f, h * 0.1f, lv, RIGHT);
        for (int i = 0; i < 6; i++) {
            float sx = x + dx * (lefty ? 5 - i : i);
            line(sx, y, sx, y + h, 1.5f + (5 - i) * 0.5f, 0);
        }
        if (s.barreFrom >= 0) {
            float a = x + dx * (lefty ? 5 - s.barreFrom : s.barreFrom), b = x + dx * (lefty ? 5 - s.barreTo : s.barreTo);
            line(a, y + (s.barreFret - top + 0.5f) * dy, b, y + (s.barreFret - top + 0.5f) * dy, r * 1.5f, lv);
        }
        for (int i = 0; i < 6; i++) {
            float sx = x + dx * (lefty ? 5 - i : i), ty = y - h * 0.045f;
            if (s.fret[i] < 0) {
                float q = h * 0.02f;
                line(sx - q, ty - 2 * q, sx + q, ty, 2.5f, lv);
                line(sx + q, ty - 2 * q, sx - q, ty, 2.5f, lv);
            } else if (s.fret[i] == 0) {
                ring(sx, ty - h * 0.02f, h * 0.022f, 2.5f, lv);
            } else {
                float cy = y + (s.fret[i] - top + 0.5f) * dy;
                dot(sx, cy, r, lv);
                if (s.finger[i] > 0) text("" + s.finger[i], sx, cy + r * 0.55f, r * 1.5f, -1, CENTER);
            }
            if (bright) {
                text(s.fret[i] < 0 ? "–" : Tuning.noteName(t.midi[i] + s.fret[i]), sx, y + h + 26, 20, 1, CENTER);
            }
        }
    }
}
