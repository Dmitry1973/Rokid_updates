package kz.rokid.guitar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;

/** Draws the top screen and the short message over it. */
final class GuitarView extends View {
    private final MainActivity a;
    private final Ui ui = new Ui();

    GuitarView(Context c, MainActivity a) {
        super(c);
        this.a = a;
        setBackgroundColor(Color.BLACK);
    }

    @Override protected void onDraw(Canvas c) {
        float k = getWidth() / (float) Ui.W;
        c.save();
        c.scale(k, k);
        ui.c = c;
        Screen s = a.top();
        if (s != null) s.draw(ui);
        String f = a.flashText();
        if (f != null) {
            float w = Math.min(Ui.W - 20, ui.width(f, 25) + 40) / 2;
            ui.box(240 - w, 232, 240 + w, 288, -1);
            ui.frame(240 - w, 232, 240 + w, 288, 2.5f, 2);
            ui.text(f, 240, 269, 25, 2, Ui.CENTER, 2 * w - 20);
        }
        c.restore();
    }
}
