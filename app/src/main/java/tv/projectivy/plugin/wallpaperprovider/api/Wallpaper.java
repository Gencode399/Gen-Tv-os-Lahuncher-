package tv.projectivy.plugin.wallpaperprovider.api;

import android.os.Parcel;
import android.os.Parcelable;

/** A Projectivy wallpaper. Field order is part of the inter-process contract. */
public final class Wallpaper implements Parcelable {
    public static final int IMAGE = 0;
    public static final int DRAWABLE = 1;
    public static final int ANIMATED_DRAWABLE = 2;
    public static final int LOTTIE = 3;
    public static final int VIDEO = 4;
    public static final int COLOR = 5;

    public static final int DEFAULT = 0;
    public static final int CROP = 1;
    public static final int STRETCH = 2;
    public static final int BLUR = 3;
    public static final int FIT_CENTER = 4;
    public static final int FIT_CENTER_BLURRED_BG = 5;

    public final String uri;
    public final int type;
    public final int displayMode;
    public final String title;
    public final String source;
    public final String author;
    public final String actionUri;

    public Wallpaper(String uri, int type, int displayMode, String title, String source,
                     String author, String actionUri) {
        this.uri = uri;
        this.type = type;
        this.displayMode = displayMode;
        this.title = title;
        this.source = source;
        this.author = author;
        this.actionUri = actionUri;
    }

    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeString(uri);
        out.writeInt(type);
        out.writeInt(displayMode);
        out.writeString(title);
        out.writeString(source);
        out.writeString(author);
        out.writeString(actionUri);
    }

    @Override public int describeContents() {
        return 0;
    }

    public static final Parcelable.Creator<Wallpaper> CREATOR = new Parcelable.Creator<Wallpaper>() {
        @Override public Wallpaper createFromParcel(Parcel in) {
            return new Wallpaper(
                    in.readString(),
                    in.readInt(),
                    in.readInt(),
                    in.readString(),
                    in.readString(),
                    in.readString(),
                    in.readString()
            );
        }

        @Override public Wallpaper[] newArray(int size) {
            return new Wallpaper[size];
        }
    };
}
