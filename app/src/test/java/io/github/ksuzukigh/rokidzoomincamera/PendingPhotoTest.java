package io.github.ksuzukigh.rokidzoomincamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class PendingPhotoTest {
    @Test public void nameRoundTrips() {
        PendingPhoto p = new PendingPhoto("20261229_122909", 1.73f, 16f / 9f, 2000, 95);
        PendingPhoto q = PendingPhoto.parse(p.fileName());
        assertEquals("20261229_122909", q.timestamp);
        assertEquals(1.73f, q.zoom, 0.001f);
        assertEquals(16f / 9f, q.aspect, 0.0001f);
        assertEquals(2000, q.maxSide);
        assertEquals(95, q.quality);
    }

    @Test public void otherFilesAreIgnored() {
        assertNull(PendingPhoto.parse("crop123.jpg"));
        assertNull(PendingPhoto.parse("pending~x~1~2~3~4.jpg.try"));
        assertNull(PendingPhoto.parse("pending~x~a~2~3~4.jpg"));
        assertNull(PendingPhoto.parse(null));
    }
}
