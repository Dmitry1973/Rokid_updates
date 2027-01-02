package kz.rokid.guitar;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Built-in and saved tabs; recordings lie next to them as raw 16 kHz PCM. Pure Java. */
final class Store {
    private final File dir;

    Store(File dir) {
        this.dir = dir;
        dir.mkdirs();
    }

    static final class Entry {
        final String title;
        final File file; // null = built in
        final Tab builtIn;

        Entry(String title, File file, Tab builtIn) {
            this.title = title;
            this.file = file;
            this.builtIn = builtIn;
        }
    }

    synchronized List<Entry> list() {
        List<Entry> out = new ArrayList<Entry>();
        File[] f = dir.listFiles();
        List<File> mine = new ArrayList<File>();
        if (f != null) for (File x : f) if (x.getName().endsWith(".gtab")) mine.add(x);
        Collections.sort(mine, Collections.reverseOrder()); // newest first: names are times
        for (File x : mine) {
            Tab t = read(x);
            if (t != null) out.add(new Entry(t.name, x, null));
        }
        for (Tab t : Library.all()) out.add(new Entry(t.name, null, t));
        return out;
    }

    Tab load(Entry e) {
        return e.file == null ? e.builtIn : read(e.file);
    }

    private static Tab read(File f) {
        try {
            return Tab.decode(new String(bytes(f), "UTF-8"));
        } catch (IOException e) {
            return null;
        }
    }

    synchronized File save(Tab t, File old) throws IOException {
        File f = old;
        for (long id = System.currentTimeMillis(); f == null; id++) {
            File x = new File(dir, String.format(java.util.Locale.US, "%015d.gtab", id));
            if (!x.exists()) f = x;
        }
        write(f, t.encode().getBytes("UTF-8"));
        return f;
    }

    void savePcm(File tab, short[] pcm) throws IOException {
        byte[] b = new byte[pcm.length * 2];
        for (int i = 0; i < pcm.length; i++) {
            b[2 * i] = (byte) pcm[i];
            b[2 * i + 1] = (byte) (pcm[i] >> 8);
        }
        write(pcmFile(tab), b);
    }

    short[] loadPcm(File tab) {
        try {
            byte[] b = bytes(pcmFile(tab));
            short[] s = new short[b.length / 2];
            for (int i = 0; i < s.length; i++) s[i] = (short) ((b[2 * i] & 255) | b[2 * i + 1] << 8);
            return s;
        } catch (IOException e) {
            return null;
        }
    }

    synchronized void delete(File tab) {
        pcmFile(tab).delete();
        tab.delete();
    }

    private static File pcmFile(File tab) {
        return new File(tab.getPath().replace(".gtab", ".pcm"));
    }

    /** Through a temporary file, so a dead battery cannot leave half a tab. */
    private static void write(File f, byte[] b) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        try {
            o.write(b);
            o.getFD().sync();
        } finally {
            o.close();
        }
        if (!tmp.renameTo(f)) throw new IOException("rename");
    }

    private static byte[] bytes(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }
}
