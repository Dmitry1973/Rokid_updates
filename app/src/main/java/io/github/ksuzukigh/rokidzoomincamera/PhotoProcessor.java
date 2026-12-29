package io.github.ksuzukigh.rokidzoomincamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Applies the digital zoom and the chosen aspect ratio to a full-sensor JPEG.
 * The camera is asked for the full frame and the crop is done here, so the
 * saved photo always matches the zoom shown in the preview, whatever the
 * camera HAL does with SCALER_CROP_REGION for JPEG captures.
 */
final class PhotoProcessor {
    private static final String TAG = "RokidZoomRu";
    private static final String[] EXIF_TAGS = {
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
    };

    static final class Result {
        /** The finished JPEG: either the raw file itself (nothing to do) or a new temp file. */
        final File file;
        /** Raw pixel size (before EXIF rotation). */
        final int width;
        final int height;
        final boolean cropped;
        /** True when the photo is viewed turned by 90/270 degrees (EXIF). */
        final boolean rotated;

        Result(File file, int width, int height, boolean cropped, boolean rotated) {
            this.file = file;
            this.width = width;
            this.height = height;
            this.cropped = cropped;
            this.rotated = rotated;
        }
    }

    private PhotoProcessor() {}

    /**
     * Works from files so that no JPEG byte arrays sit on the heap next to the
     * big decoded bitmap (the camera was killed by the low-memory killer during
     * a photo on 2.11.1). The raw file is never modified.
     *
     * @param maxLongSide limit for the long side of the saved photo, 0 = no limit
     * @param quality     JPEG quality 1..100 used when the photo has to be re-encoded
     */
    static Result process(File raw, float zoom, float aspect, int maxLongSide, int quality,
                          File cacheDir) {
        String path = raw.getAbsolutePath();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int rawWidth = bounds.outWidth;
        int rawHeight = bounds.outHeight;
        boolean rotated = isRotated(raw);
        int[] crop = PhotoCrop.crop(rawWidth, rawHeight, zoom, aspect, rotated);
        int[] region = crop == null ? new int[]{0, 0, rawWidth, rawHeight} : crop;
        int regionWidth = region[2] - region[0];
        int regionHeight = region[3] - region[1];
        int[] target = PhotoCrop.limitSize(regionWidth, regionHeight, maxLongSide);
        boolean resize = target[0] != regionWidth || target[1] != regionHeight;
        // Nothing to do: the camera already encoded the full frame at the chosen quality.
        if (crop == null && !resize) return new Result(raw, rawWidth, rawHeight, false, rotated);
        int q = Math.max(1, Math.min(100, quality));

        Bitmap.Config[] configs = {Bitmap.Config.ARGB_8888, Bitmap.Config.RGB_565};
        for (Bitmap.Config config : configs) {
            Bitmap bitmap = null;
            File temp = null;
            boolean done = false;
            try {
                @SuppressWarnings("deprecation")
                BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(path, false);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = config;
                options.inSampleSize = PhotoCrop.sampleSize(
                        Math.max(regionWidth, regionHeight), Math.max(target[0], target[1]));
                bitmap = decoder.decodeRegion(new Rect(region[0], region[1], region[2], region[3]), options);
                decoder.recycle();
                if (bitmap == null) throw new IOException("decodeRegion returned null");
                if (bitmap.getWidth() != target[0] || bitmap.getHeight() != target[1]) {
                    Bitmap scaled = Bitmap.createScaledBitmap(bitmap, target[0], target[1], true);
                    if (scaled != bitmap) bitmap.recycle();
                    bitmap = scaled;
                }
                temp = File.createTempFile("crop", ".jpg", cacheDir);
                try (FileOutputStream output = new FileOutputStream(temp)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, q, output)) {
                        throw new IOException("JPEG compression failed");
                    }
                }
                int width = bitmap.getWidth();
                int height = bitmap.getHeight();
                bitmap.recycle();
                bitmap = null;
                copyExif(raw, temp);
                done = true;
                return new Result(temp, width, height, true, rotated);
            } catch (OutOfMemoryError error) {
                Log.w(TAG, "Out of memory while processing with " + config + ", retrying", error);
            } catch (Exception error) {
                Log.e(TAG, "Photo processing failed; saving the full frame", error);
                break;
            } finally {
                if (bitmap != null) bitmap.recycle();
                if (!done && temp != null && !temp.delete()) temp.deleteOnExit();
            }
        }
        return new Result(raw, rawWidth, rawHeight, false, rotated);
    }

    /** True when EXIF says the picture is viewed turned by 90/270 degrees. */
    static boolean isRotated(File jpeg) {
        try {
            ExifInterface exif = new ExifInterface(jpeg.getAbsolutePath());
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            return o == ExifInterface.ORIENTATION_ROTATE_90 || o == ExifInterface.ORIENTATION_ROTATE_270
                    || o == ExifInterface.ORIENTATION_TRANSPOSE || o == ExifInterface.ORIENTATION_TRANSVERSE;
        } catch (Exception error) {
            return false;
        }
    }

    private static void copyExif(File source, File target) {
        try {
            ExifInterface in = new ExifInterface(source.getAbsolutePath());
            ExifInterface out = new ExifInterface(target.getAbsolutePath());
            for (String tag : EXIF_TAGS) {
                String value = in.getAttribute(tag);
                if (value != null) out.setAttribute(tag, value);
            }
            out.saveAttributes();
        } catch (Exception error) {
            Log.w(TAG, "Could not copy EXIF data", error);
        }
    }
}
