package io.github.ksuzukigh.rokidzoomincamera;

import java.util.Locale;

/**
 * A raw camera JPEG spooled to app storage before it is processed. Its
 * settings live in the file name, so if the process dies while cropping (the
 * low-memory killer did this during a photo on 2.11.1) the next start can
 * still finish and save it. Pure Java for tests.
 *
 * Name: {@code pending~<timestamp>~<zoom>~<aspect>~<maxSide>~<quality>.jpg}
 */
final class PendingPhoto {
    static final String PREFIX = "pending~";
    static final String SUFFIX = ".jpg";
    /** Created next to the raw file while it is being processed. */
    static final String TRY_SUFFIX = ".try";

    final String timestamp;
    final float zoom;
    final float aspect;
    final int maxSide;
    final int quality;

    PendingPhoto(String timestamp, float zoom, float aspect, int maxSide, int quality) {
        this.timestamp = timestamp;
        this.zoom = zoom;
        this.aspect = aspect;
        this.maxSide = maxSide;
        this.quality = quality;
    }

    String fileName() {
        return String.format(Locale.US, "%s%s~%.3f~%.5f~%d~%d%s",
                PREFIX, timestamp, zoom, aspect, maxSide, quality, SUFFIX);
    }

    /** Returns null for any name that is not a pending photo. */
    static PendingPhoto parse(String name) {
        if (name == null || !name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) return null;
        String body = name.substring(PREFIX.length(), name.length() - SUFFIX.length());
        String[] parts = body.split("~");
        if (parts.length != 5) return null;
        try {
            return new PendingPhoto(parts[0], Float.parseFloat(parts[1]), Float.parseFloat(parts[2]),
                    Integer.parseInt(parts[3]), Integer.parseInt(parts[4]));
        } catch (NumberFormatException error) {
            return null;
        }
    }
}
