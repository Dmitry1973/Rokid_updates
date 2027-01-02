package kz.rokid.navbridge;

import kz.rokid.navshared.Lang;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import kz.rokid.navshared.Fmt;
import kz.rokid.navshared.Geo;
import kz.rokid.navshared.OsmAndGpx;

/**
 * «Отправить на очки» in Android's share list: OsmAnd (route details → «Поделиться» →
 * «Поделиться файлом») hands its route as GPX; one tap sends it on, a short note confirms,
 * and he is back in OsmAnd.
 */
public final class ShareActivity extends Activity {

    static final String FILE = "shared_route.gpx";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String msg;
        try {
            String xml = read(getIntent());
            OsmAndGpx g = xml == null ? null : OsmAndGpx.parse(xml);
            if (g == null) {
                msg = Lang.t("В файле нет маршрута. Поделитесь из OsmAnd: Детали → Поделиться → Поделиться файлом", "No route in the file. Share from OsmAnd: Details → Share → Share file");
            } else {
                FileOutputStream o = new FileOutputStream(new File(getFilesDir(), FILE));
                o.write(xml.getBytes("UTF-8"));
                o.close();
                double len = 0;
                for (int i = 0; i + 3 < g.line.length; i += 2) len += Geo.distance(g.line[i], g.line[i + 1], g.line[i + 2], g.line[i + 3]);
                Intent s = new Intent(this, BridgeService.class).setAction(BridgeService.ACTION_SHARED_ROUTE);
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(s);
                else startService(s);
                msg = Lang.t("Отправлено на очки: ", "Sent to the glasses: ") + Fmt.distance((int) Math.round(len))
                        + (g.turns.isEmpty() ? "" : Lang.t(", поворотов ", ", turns: ") + g.turns.size());
            }
        } catch (Exception e) {
            msg = Lang.t("Не отправилось: ", "Not sent: ") + e.getClass().getSimpleName();
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        finish(); // back to OsmAnd
    }

    private String read(Intent in) throws Exception {
        Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) u = in.getData();
        if (u == null) {
            CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            return t == null ? null : t.toString();
        }
        InputStream s = getContentResolver().openInputStream(u);
        if (s == null) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = s.read(buf)) > 0) {
            o.write(buf, 0, n);
            if (o.size() > 20 * 1024 * 1024) break; // a route is far smaller
        }
        s.close();
        return o.toString("UTF-8");
    }
}
