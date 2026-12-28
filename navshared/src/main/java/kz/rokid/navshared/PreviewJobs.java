package kz.rokid.navshared;

import java.util.HashSet;
import java.util.Set;

/**
 * Bookkeeping of a preview's map work on the phone. Every new, replaced, reset or closed
 * preview gets a new generation: work of an older one is dropped before it starts and its
 * result is not sent. A cell is asked for once while pending or sent. Thread-safe.
 */
public final class PreviewJobs {

    private int gen;
    private boolean open;
    private final Set<String> pending = new HashSet<String>();
    private final Set<String> sent = new HashSet<String>();

    /** A preview opens (or replaces the one shown); returns its generation. */
    public synchronized int open() {
        gen++;
        open = true;
        pending.clear();
        sent.clear();
        return gen;
    }

    /** Closed, reset or ended: nothing of it may run or be sent any more. */
    public synchronized void close() {
        gen++;
        open = false;
        pending.clear();
        sent.clear();
    }

    public synchronized int gen() {
        return gen;
    }

    public synchronized boolean isOpen() {
        return open;
    }

    /** True while work of generation g may still run. */
    public synchronized boolean current(int g) {
        return open && g == gen;
    }

    /**
     * Claims a cell for generation g: false if the preview is gone, or the cell is already being
     * fetched or on the glasses (unless {@code again}: the glasses lost it).
     */
    public synchronized boolean claim(int g, String cell, boolean again) {
        if (!current(g) || pending.contains(cell)) return false;
        if (sent.contains(cell) && !again) return false;
        pending.add(cell);
        return true;
    }

    /** The cell's work ended; sent = it reached the glasses. */
    public synchronized void done(int g, String cell, boolean wasSent) {
        if (g != gen) return;
        pending.remove(cell);
        if (wasSent) sent.add(cell);
    }

    public synchronized int sentCount() {
        return sent.size();
    }
}
