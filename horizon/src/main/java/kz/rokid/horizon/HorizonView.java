package kz.rokid.horizon;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Glass-cockpit style attitude display for the mono green HUD (black = transparent).
 * All text sits at the top of the screen: the bottom of the HUD is hard to read.
 */
final class HorizonView extends View {
    private static final int GREEN = Color.rgb(0, 255, 0);
    private static final float PX_PER_DEG = 6f;

    static final int STYLE_ROUND = 0;
    static final int STYLE_BOEING = 1;
    static final int STYLE_AIRBUS = 2;
    static final int STYLE_GARMIN = 3;
    static final String[] STYLE_NAMES = {"круглый", "Boeing", "Airbus", "Garmin"};

    static String styleName(int style) {
        return style == STYLE_ROUND && Lang.english ? "round" : STYLE_NAMES[style];
    }

    // State set by the activity.
    int style = STYLE_ROUND;
    boolean hasData;
    double pitch;            // degrees, zeroed
    double roll;             // degrees, zeroed
    double slip;             // degrees, + = ball right
    boolean slipBall = true; // ball in a tube (default) or G1000 brick
    double heading = Double.NaN;
    boolean headingMagnetic;
    double turnRate = Double.NaN; // deg/s, + = right
    double gLoad = Double.NaN;
    boolean hasPressure;
    float pressureHpa = Float.NaN;
    double altM = Double.NaN;
    boolean altRelative;
    double vsMs = Double.NaN;
    String sourceName = "";
    String zeroNote = "";
    String flash;
    long flashUntil;

    // menu
    boolean menuOpen;
    int menuIndex;
    final List<String> menuItems = new ArrayList<String>();

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ground = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint black = new Paint();
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ladder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roseBig = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    HorizonView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        stroke.setColor(GREEN);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(4f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        thin.set(stroke);
        thin.setStrokeWidth(2.5f);
        fill.setColor(GREEN);
        fill.setStyle(Paint.Style.FILL);
        ground.setColor(Color.argb(45, 0, 255, 0));
        ground.setStyle(Paint.Style.FILL);
        black.setColor(Color.BLACK);
        big.setColor(GREEN);
        big.setTextSize(40f);
        big.setFakeBoldText(true);
        mid.setColor(GREEN);
        mid.setTextSize(25f);
        small.setColor(GREEN);
        small.setTextSize(19f);
        ladder.setColor(GREEN);
        ladder.setTextSize(20f);
        ladder.setTextAlign(Paint.Align.CENTER);
        roseBig.set(ladder);
        roseBig.setTextSize(25f);
        wide.set(stroke);
        wide.setStrokeWidth(6f);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        drawHorizon(c);
        if (menuOpen) drawMenu(c);
    }

    private void textRight(Canvas c, String s, float right, float y, Paint p) {
        c.drawText(s, right - p.measureText(s), y, p);
    }

    private void textCenter(Canvas c, String s, float cx, float y, Paint p) {
        c.drawText(s, cx - p.measureText(s) / 2f, y, p);
    }

    private void drawHorizon(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float cxw = w / 2f;

        // ---- row 1: labels
        float y = 22;
        c.drawText("PITCH", 14, y, small);
        textCenter(c, headingMagnetic ? "HDG" : Lang.t("HDG отн.", "HDG rel."), cxw, y, small);
        textRight(c, "ROLL", w - 14, y, small);
        // ---- row 2: big numbers
        y = 62;
        if (hasData) {
            c.drawText(String.format(Locale.US, "%+.1f°", pitch), 14, y, big);
            textRight(c, String.format(Locale.US, "%+.1f°", roll), w - 14, y, big);
        } else {
            c.drawText(Lang.t("нет данных", "no data"), 14, y, mid);
        }
        textCenter(c, Double.isNaN(heading) ? "---" : String.format(Locale.US, "%03d", Math.round(heading) % 360), cxw, y, big);
        // ---- row 3: turn rate, slip, G
        y += 30;
        String tr = Double.isNaN(turnRate) ? "TURN --" : String.format(Locale.US, "TURN %+.1f°/s", turnRate);
        c.drawText(tr, 14, y, mid);
        textRight(c, Double.isNaN(gLoad) ? "G --" : String.format(Locale.US, "G %.2f", gLoad), w - 14, y, mid);
        // ---- row 4: baro
        y += 28;
        if (hasPressure) {
            String alt = Double.isNaN(altM) ? "ALT --"
                    : String.format(Locale.US, "%s %d ft (%d m)", altRelative ? Lang.t("ALT отн.", "ALT rel.") : "ALT",
                    Math.round(altM * 3.28084), Math.round(altM));
            c.drawText(alt, 14, y, mid);
            textRight(c, Double.isNaN(vsMs) ? "VS --"
                    : String.format(Locale.US, "VS %+d fpm", Math.round(vsMs * 196.85 / 10.0) * 10), w - 14, y, mid);
            y += 24;
            c.drawText(String.format(Locale.US, "%.1f hPa", pressureHpa), 14, y, small);
            textRight(c, sourceName, w - 14, y, small);
        } else {
            c.drawText(sourceName, 14, y, small);
        }
        long now = System.currentTimeMillis();
        if (flash != null && now < flashUntil) {
            y += 26;
            c.drawText(flash, 14, y, mid);
        }

        // ---- attitude indicator, kept high on the screen
        float top = hasPressure ? 200f : 180f;
        if (style == STYLE_BOEING) drawBoeing(c, cxw, top);
        else if (style == STYLE_AIRBUS) drawAirbus(c, cxw, top);
        else if (style == STYLE_GARMIN) drawGarmin(c, cxw, top, w);
        else drawRound(c, cxw, top, w, h);
    }

    private void drawRound(Canvas c, float cxw, float top, float w, float h) {
        float r = Math.min(w / 2f - 30f, Math.min(165f, (h - top - 20f) / 2f));
        float cx = cxw;
        float cy = top + r;

        c.save();
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(path);
        c.save();
        c.rotate((float) -roll, cx, cy);
        float hy = cy + (float) (pitch * PX_PER_DEG);
        c.drawRect(cx - 2 * r, hy, cx + 2 * r, cy + 3 * r, ground);
        c.drawLine(cx - 2 * r, hy, cx + 2 * r, hy, stroke);
        for (int d = -90; d <= 90; d += 5) {
            if (d == 0) continue;
            float ly = hy - d * PX_PER_DEG;
            if (ly < cy - r - 20 || ly > cy + r + 20) continue;
            float half = (d % 10 == 0) ? 55f : 25f;
            if (d > 0) {
                c.drawLine(cx - half, ly, cx + half, ly, thin);
            } else {
                float seg = half / 3f;
                for (float x = -half; x < half; x += seg * 2) c.drawLine(cx + x, ly, cx + x + seg, ly, thin);
            }
            if (d % 10 == 0) {
                String t = String.valueOf(Math.abs(d));
                c.drawText(t, cx - half - 22, ly + 7, ladder);
                c.drawText(t, cx + half + 22, ly + 7, ladder);
            }
        }
        c.restore();
        c.restore();
        c.drawCircle(cx, cy, r, thin);

        // roll scale rotates with the horizon; pointer and slip indicator stay fixed (G1000 style)
        c.save();
        c.rotate((float) -roll, cx, cy);
        int[] ticks = {-60, -45, -30, -20, -10, 0, 10, 20, 30, 45, 60};
        for (int i = 0; i < ticks.length; i++) {
            int t = ticks[i];
            double a = Math.toRadians(t - 90);
            float len = (t % 30 == 0) ? 20f : 12f;
            c.drawLine(cx + (float) (Math.cos(a) * r), cy + (float) (Math.sin(a) * r),
                    cx + (float) (Math.cos(a) * (r - len)), cy + (float) (Math.sin(a) * (r - len)),
                    t == 0 ? stroke : thin);
        }
        c.restore();
        float py = cy - r + 22;
        path.reset();
        path.moveTo(cx, py);
        path.lineTo(cx - 11, py + 16);
        path.lineTo(cx + 11, py + 16);
        path.close();
        c.drawPath(path, fill);
        double s = Math.max(-10, Math.min(10, slip));
        if (!slipBall) {
            // slip / skid: G1000 brick under the pointer, full deflection at 10°
            float sx = cx + (float) (s * 2.6);
            path.reset();
            path.moveTo(sx - 11, py + 20);
            path.lineTo(sx + 11, py + 20);
            path.lineTo(sx + 15, py + 27);
            path.lineTo(sx - 15, py + 27);
            path.close();
            c.drawPath(path, Math.abs(slip) > 5 ? stroke : fill);
        }

        // fixed aircraft symbol
        float wing = r * 0.42f;
        path.reset();
        path.moveTo(cx - wing - 28, cy);
        path.lineTo(cx - 28, cy);
        path.lineTo(cx, cy + 20);
        path.lineTo(cx + 28, cy);
        path.lineTo(cx + wing + 28, cy);
        stroke.setStrokeWidth(6f);
        c.drawPath(path, stroke);
        stroke.setStrokeWidth(4f);
        c.drawCircle(cx, cy, 4f, fill);

        // turn rate bar under the bezel: marks at standard rate (3°/s)
        if (!Double.isNaN(turnRate)) {
            float ty = cy + r + 14;
            float std = 60f;
            c.drawLine(cx - std, ty - 6, cx - std, ty + 6, thin);
            c.drawLine(cx + std, ty - 6, cx + std, ty + 6, thin);
            double tr2 = Math.max(-6, Math.min(6, turnRate));
            float tx = cx + (float) (tr2 / 3.0 * std);
            c.drawLine(cx, ty, tx, ty, stroke);
        }
        if (slipBall) drawBall(c, cx, cy + r + 42, s);
    }

    /**
     * Classic inclinometer: a ball in a slightly curved tube with two reference
     * lines. Full deflection (ball at the end of the tube) at 10°.
     */
    private void drawBall(Canvas c, float cx, float by, double s) {
        float half = 88f;     // half length of the tube
        float tubeR = 15f;    // half height of the tube
        float sag = 10f;      // how much the tube curves down in the middle
        path.reset();
        path.moveTo(cx - half, by - tubeR - sag);
        path.quadTo(cx, by - tubeR + sag, cx + half, by - tubeR - sag);
        path.lineTo(cx + half, by + tubeR - sag);
        path.quadTo(cx, by + tubeR + sag, cx - half, by + tubeR - sag);
        path.close();
        c.drawPath(path, thin);
        // reference lines: ball between them = coordinated
        float ref = tubeR + 3f;
        c.drawLine(cx - ref, by - tubeR - 6, cx - ref, by + tubeR + 6, stroke);
        c.drawLine(cx + ref, by - tubeR - 6, cx + ref, by + tubeR + 6, stroke);
        // ball follows the tube curve (quadratic: lowest in the middle)
        float travel = half - tubeR + 1f;
        float dx = (float) (s / 10.0 * travel);
        float t = dx / half;
        float yOff = -sag * t * t; // tube centre line: by at the middle, by - sag at the ends
        c.drawCircle(cx + dx, by + yOff, tubeR - 3f, fill);
    }

    // ------------------------------------------------------------------ airliner styles

    /**
     * Boeing 737NG / 777 style: rounded square, fixed bank scale with a moving sky pointer,
     * slip / skid bar under the pointer, L-shaped wings with a square between them, and the
     * upper part of a compass rose below.
     */
    private void drawBoeing(Canvas c, float cx, float top) {
        float halfW = 160f, halfH = 150f, corner = 34f;
        float cy = top + halfH;
        float scaleR = 124f;

        path.reset();
        path.moveTo(cx - halfW + corner, cy - halfH);
        path.lineTo(cx + halfW - corner, cy - halfH);
        path.quadTo(cx + halfW, cy - halfH, cx + halfW, cy - halfH + corner);
        path.lineTo(cx + halfW, cy + halfH - corner);
        path.quadTo(cx + halfW, cy + halfH, cx + halfW - corner, cy + halfH);
        path.lineTo(cx - halfW + corner, cy + halfH);
        path.quadTo(cx - halfW, cy + halfH, cx - halfW, cy + halfH - corner);
        path.lineTo(cx - halfW, cy - halfH + corner);
        path.quadTo(cx - halfW, cy - halfH, cx - halfW + corner, cy - halfH);
        path.close();
        c.drawPath(path, thin); // the sky is transparent: without a frame the shape is lost
        c.save();
        c.clipPath(path);
        drawSphere(c, cx, cy, 240f, scaleR - 36f, false, halfW, halfH, 1000f);
        c.restore();
        drawBankTicks(c, cx, cy, scaleR, new int[]{10, 20, 30, 45, 60}, 30);
        triangleDown(cx, cy - scaleR, 10f, 16f);
        c.drawPath(path, fill);
        drawPointer(c, cx, cy, scaleR, (float) -roll, fill, 0f, Math.abs(slip) >= 10 ? fill : thin);
        drawWings(c, cx, cy, 128f, 72f, 20f);

        drawRose(c, cx, cy + halfH + 20, 190f, halfW);
    }

    /** Compass rose: only the top of a large circle, current heading under the pointer. */
    private void drawRose(Canvas c, float cx, float ry, float rr, float halfW) {
        if (Double.isNaN(heading)) return;
        float ccy = ry + rr;
        c.save();
        c.clipRect(cx - halfW, ry - 4, cx + halfW, ry + 72);
        c.drawCircle(cx, ccy, rr, thin);
        for (int d = 0; d < 360; d += 5) {
            float off = (float) Attitude.wrap180(d - heading);
            if (Math.abs(off) > 60) continue;
            c.save();
            c.rotate(off, cx, ccy);
            c.drawLine(cx, ry, cx, ry + (d % 10 == 0 ? 14f : 8f), thin);
            if (d % 30 == 0) c.drawText(String.valueOf(d / 10), cx, ry + 37, roseBig);
            c.restore();
        }
        c.restore();
        triangleDown(cx, ry, 9f, 15f);
        c.drawPath(path, fill);
    }

    /**
     * Airbus A320 style: ball with cut-off sides, fixed bank scale to 45° outside of it, roll
     * index with the sideslip trapezoid, heading marks on the horizon line and a heading tape.
     */
    private void drawAirbus(Canvas c, float cx, float top) {
        float r = 148f, side = 128f;
        float cy = top + 20 + r;
        float a = (float) Math.toDegrees(Math.acos(side / r));

        path.reset();
        for (int i = 0; i <= 60; i++) { // top arc, left to right
            double t = Math.toRadians(180 + a + (180 - 2 * a) * i / 60);
            float x = cx + (float) (Math.cos(t) * r), y = cy + (float) (Math.sin(t) * r);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        for (int i = 0; i <= 60; i++) { // bottom arc, right to left
            double t = Math.toRadians(a + (180 - 2 * a) * i / 60);
            path.lineTo(cx + (float) (Math.cos(t) * r), cy + (float) (Math.sin(t) * r));
        }
        path.close();
        c.drawPath(path, thin);
        c.save();
        c.clipPath(path);
        drawSphere(c, cx, cy, 240f, r - 36f, true, side, r, r);
        c.restore();
        drawBankTicks(c, cx, cy, r, new int[]{10, 20, 30, 45}, 30);
        triangleDown(cx, cy - r, 10f, 17f);
        c.drawPath(path, fill);
        drawPointer(c, cx, cy, r, (float) -roll, thin, 5f, thin);
        drawWings(c, cx, cy, 112f, 62f, 20f);

        // heading tape
        if (Double.isNaN(heading)) return;
        float ty = cy + r + 16;
        float tb = ty + 42;
        c.drawRect(cx - side, ty, cx + side, tb, thin);
        c.save();
        c.clipRect(cx - side, ty, cx + side, tb);
        for (int d = 0; d < 360; d += 5) {
            float x = cx + (float) (Attitude.wrap180(d - heading) * PX_PER_DEG);
            if (x < cx - side - 20 || x > cx + side + 20) continue;
            c.drawLine(x, ty, x, ty + (d % 10 == 0 ? 12f : 7f), thin);
            if (d % 10 == 0) c.drawText(String.valueOf(d / 10), x, ty + 34, d % 30 == 0 ? roseBig : ladder);
        }
        c.restore();
        c.drawLine(cx, ty - 10, cx, ty + 14, wide);
    }

    /**
     * Sky / ground with the horizon line and a 2.5° pitch ladder; the caller sets the clip.
     * ladderTop: how far above the centre the ladder may reach, so it stays off the pointer.
     * maxX, maxY, maxR: size of the visible shape around the centre.
     */
    private void drawSphere(Canvas c, float cx, float cy, float reach, float ladderTop, boolean airbus,
                            float maxX, float maxY, float maxR) {
        c.save();
        c.rotate((float) -roll, cx, cy);
        float hy = cy + (float) (pitch * PX_PER_DEG);
        c.drawRect(cx - reach, Math.max(hy, cy - reach), cx + reach, cy + reach, ground);
        c.drawLine(cx - reach, hy, cx + reach, hy, stroke);
        if (airbus && !Double.isNaN(heading)) {
            for (int d = 0; d < 360; d += 10) {
                float x = cx + (float) (Attitude.wrap180(d - heading) * PX_PER_DEG);
                if (Math.abs(x - cx) < reach) c.drawLine(x, hy, x, hy + 9, thin);
            }
        }
        drawLadder(c, cx, cy, hy, 50f, ladderTop, reach, maxX, maxY, maxR);
        c.restore();
    }

    /**
     * Pitch ladder with a mark every 2.5°, in the rolled frame. A number is drawn only when it
     * fits whole into the visible shape and below ladderTop.
     */
    private void drawLadder(Canvas c, float cx, float cy, float hy, float major, float ladderTop, float reach,
                            float maxX, float maxY, float maxR) {
        double a = Math.toRadians(-roll);
        c.save();
        c.clipRect(cx - reach, cy - ladderTop, cx + reach, cy + reach);
        for (int i = -36; i <= 36; i++) {
            if (i == 0) continue;
            float ly = hy - i * 2.5f * PX_PER_DEG;
            if (ly < cy - reach || ly > cy + reach) continue;
            float half = i % 4 == 0 ? major : i % 2 == 0 ? major / 2 : major / 4;
            c.drawLine(cx - half, ly, cx + half, ly, thin);
            if (i % 4 != 0 || ly - 9 < cy - ladderTop) continue;
            String t = String.valueOf(Math.abs(i) * 5 / 2);
            for (int sign = -1; sign <= 1; sign += 2) {
                double lx = sign * (half + 20), dy = ly - cy;
                double sx = lx * Math.cos(a) - dy * Math.sin(a); // where it lands on the screen
                double sy = lx * Math.sin(a) + dy * Math.cos(a);
                if (Math.abs(sx) > maxX - 14 || Math.abs(sy) > maxY - 14 || Math.hypot(sx, sy) > maxR - 14) continue;
                c.drawText(t, cx + (float) lx, ly + 7, ladder);
            }
        }
        c.restore();
    }

    /**
     * Garmin G1000 style: no frame, the horizon runs from edge to edge. The bank arc turns with
     * the sky against a fixed pointer, the slip brick sits under the pointer, a wide chevron is
     * the aircraft. The ground is only a narrow band under the line, to keep the view clear.
     */
    private void drawGarmin(Canvas c, float cx, float top, float w) {
        float r = 142f;
        float cy = top + 22 + r;
        float below = 146f;           // the attitude area ends here, the rose starts
        float reach = w;

        c.save();
        c.clipRect(0, top - 4, w, cy + below);
        c.save();
        c.rotate((float) -roll, cx, cy);
        float hy = cy + (float) (pitch * PX_PER_DEG);
        // past the edge the line stays there, dashed, to show where the horizon is
        float lim = 128f;
        float line = Math.max(cy - lim, Math.min(cy + lim, hy));
        c.drawRect(cx - reach, line, cx + reach, line + 26, ground);
        if (line == hy) {
            c.drawLine(cx - reach, line, cx + reach, line, stroke);
        } else {
            for (float x = -reach; x < reach; x += 40) c.drawLine(cx + x, line, cx + x + 20, line, stroke);
        }
        drawLadder(c, cx, cy, hy, 40f, r - 36f, below, w / 2f, below, 1000f);

        // bank arc, turning with the sky
        path.reset();
        for (int d = -60; d <= 60; d += 2) {
            double t = Math.toRadians(d - 90);
            float x = cx + (float) (Math.cos(t) * r), y = cy + (float) (Math.sin(t) * r);
            if (d == -60) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        c.drawPath(path, thin);
        drawBankTicks(c, cx, cy, r, new int[]{10, 20, 30, 45, 60}, 30);
        triangleDown(cx, cy - r, 10f, 17f);
        c.drawPath(path, fill);
        c.restore();
        c.restore();

        drawPointer(c, cx, cy, r, 0f, fill, 4f, fill);

        // aircraft: chevron with its tip at the centre, wing marks at the sides
        for (int sign = -1; sign <= 1; sign += 2) {
            path.reset();
            path.moveTo(cx, cy);
            path.lineTo(cx + sign * 84, cy + 32);
            path.lineTo(cx + sign * 40, cy + 32);
            path.close();
            c.drawPath(path, fill);
            c.drawLine(cx + sign * 130, cy, cx + sign * 160, cy, wide);
        }
        drawRose(c, cx, cy + below + 20, 150f, 150f);
    }

    /** Fixed bank marks on both sides, drawn outwards from radius r; longer at multiples of major. */
    private void drawBankTicks(Canvas c, float cx, float cy, float r, int[] marks, int major) {
        for (int i = 0; i < marks.length; i++) {
            float len = marks[i] % major == 0 ? 18f : 11f;
            for (int sign = -1; sign <= 1; sign += 2) {
                c.save();
                c.rotate(sign * marks[i], cx, cy);
                c.drawLine(cx, cy - r, cx, cy - r - len, thin);
                c.restore();
            }
        }
    }

    /**
     * Bank pointer turned by rot degrees, with the slip mark under it (full deflection at 10°).
     * flare: how much wider the foot of the slip mark is, 0 = plain bar.
     */
    private void drawPointer(Canvas c, float cx, float cy, float r, float rot, Paint pointer, float flare, Paint bar) {
        c.save();
        c.rotate(rot, cx, cy);
        float y = cy - r + 3;
        path.reset();
        path.moveTo(cx, y);
        path.lineTo(cx - 11, y + 16);
        path.lineTo(cx + 11, y + 16);
        path.close();
        c.drawPath(path, pointer);
        float sx = cx + (float) (Math.max(-10, Math.min(10, slip)) * 2.6);
        path.reset();
        path.moveTo(sx - 11, y + 20);
        path.lineTo(sx + 11, y + 20);
        path.lineTo(sx + 11 + flare, y + 27);
        path.lineTo(sx - 11 - flare, y + 27);
        path.close();
        c.drawPath(path, bar);
        c.restore();
    }

    /** Fixed aircraft symbol: L-shaped wings and a centre square, black inside a green outline. */
    private void drawWings(Canvas c, float cx, float cy, float outer, float inner, float drop) {
        float t = 5f; // half thickness
        for (int sign = -1; sign <= 1; sign += 2) {
            path.reset();
            path.moveTo(cx + sign * outer, cy - t);
            path.lineTo(cx + sign * (inner - t), cy - t);
            path.lineTo(cx + sign * (inner - t), cy + drop);
            path.lineTo(cx + sign * (inner + t), cy + drop);
            path.lineTo(cx + sign * (inner + t), cy + t);
            path.lineTo(cx + sign * outer, cy + t);
            path.close();
            c.drawPath(path, black);
            c.drawPath(path, thin);
        }
        c.drawRect(cx - t, cy - t, cx + t, cy + t, black);
        c.drawRect(cx - t, cy - t, cx + t, cy + t, thin);
    }

    /** Puts a triangle standing on its tip at (cx, tipY) into the shared path. */
    private void triangleDown(float cx, float tipY, float half, float height) {
        path.reset();
        path.moveTo(cx, tipY);
        path.lineTo(cx - half, tipY - height);
        path.lineTo(cx + half, tipY - height);
        path.close();
    }

    private void drawMenu(Canvas c) {
        float w = getWidth();
        float rowH = 38;
        float boxH = 74 + rowH * menuItems.size();
        c.drawRect(0, 0, w, boxH, black);
        c.drawLine(0, boxH, w, boxH, thin);
        c.drawText(Lang.t("МЕНЮ  ", "MENU  ") + zeroNote, 14, 28, small);
        c.drawText(Lang.t("колесо — выбор, OK — выполнить", "wheel: select, OK: run"), 14, 52, small);
        float y = 74;
        for (int i = 0; i < menuItems.size(); i++) {
            float base = y + rowH - 10;
            if (i == menuIndex) {
                c.drawRect(8, y + 2, w - 8, y + rowH - 2, thin);
                c.drawText("›", 16, base, mid);
            }
            c.drawText(menuItems.get(i), 38, base, mid);
            y += rowH;
        }
    }
}
