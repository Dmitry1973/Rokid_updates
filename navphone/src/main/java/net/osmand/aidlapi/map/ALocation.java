package net.osmand.aidlapi.map;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * Minimal copy of OsmAnd's ALocation (same package and parcel layout: one Bundle), used to send
 * a position to OsmAnd with setLocation().
 */
public class ALocation implements Parcelable {

    private final Bundle b = new Bundle();

    public ALocation(double lat, double lon, long time, float speed, float bearing, float accuracy) {
        b.putDouble("latitude", lat);
        b.putDouble("longitude", lon);
        b.putLong("time", time);
        b.putBoolean("hasAltitude", false);
        b.putDouble("altitude", 0);
        b.putBoolean("hasSpeed", speed >= 0);
        b.putFloat("speed", Math.max(0, speed));
        b.putBoolean("hasBearing", bearing >= 0);
        b.putFloat("bearing", Math.max(0, bearing));
        b.putBoolean("hasAccuracy", true);
        b.putFloat("accuracy", accuracy);
        b.putBoolean("hasVerticalAccuracy", false);
        b.putFloat("verticalAccuracy", 0);
    }

    private ALocation(Parcel in) {
        Bundle r = in.readBundle(ALocation.class.getClassLoader());
        if (r != null) b.putAll(r);
    }

    public static final Creator<ALocation> CREATOR = new Creator<ALocation>() {
        @Override
        public ALocation createFromParcel(Parcel in) {
            return new ALocation(in);
        }

        @Override
        public ALocation[] newArray(int size) {
            return new ALocation[size];
        }
    };

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeBundle(b);
    }

    @Override
    public int describeContents() {
        return 0;
    }
}
