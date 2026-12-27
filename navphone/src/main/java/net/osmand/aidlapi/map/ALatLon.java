package net.osmand.aidlapi.map;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * Minimal copy of OsmAnd's ALatLon (same package and parcel layout: one Bundle with
 * "latitude" / "longitude"). It must exist under this exact name so the Bundle returned by
 * getAppInfo() can be unparcelled; only lat/lon are kept.
 */
public class ALatLon implements Parcelable {

    private double latitude;
    private double longitude;

    public ALatLon(Parcel in) {
        Bundle b = in.readBundle(ALatLon.class.getClassLoader());
        if (b != null) {
            latitude = b.getDouble("latitude");
            longitude = b.getDouble("longitude");
        }
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }

    public static final Creator<ALatLon> CREATOR = new Creator<ALatLon>() {
        @Override
        public ALatLon createFromParcel(Parcel in) {
            return new ALatLon(in);
        }

        @Override
        public ALatLon[] newArray(int size) {
            return new ALatLon[size];
        }
    };

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        Bundle b = new Bundle();
        b.putDouble("latitude", latitude);
        b.putDouble("longitude", longitude);
        dest.writeBundle(b);
    }

    @Override
    public int describeContents() {
        return 0;
    }
}
