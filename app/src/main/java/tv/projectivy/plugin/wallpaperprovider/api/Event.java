package tv.projectivy.plugin.wallpaperprovider.api;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * Projectivy's wallpaper request event. The wire format matches the Kotlin API: a type followed
 * by its fields, with nullable integers represented by a presence flag and then the value.
 */
public final class Event implements Parcelable {
    public static final int TIME_ELAPSED = 1;
    public static final int NOW_PLAYING_CHANGED = 2;
    public static final int CARD_FOCUSED = 4;
    public static final int PROGRAM_CARD_FOCUSED = 8;
    public static final int LAUNCHER_IDLE_MODE_CHANGED = 16;

    private final int type;
    private final Object[] fields;

    private Event(int type, Object... fields) {
        this.type = type;
        this.fields = fields;
    }

    public static Event timeElapsed() {
        return new Event(TIME_ELAPSED);
    }

    public static Event nowPlayingChanged(boolean playing, String title, String artist,
                                          String album, String iconUri) {
        return new Event(NOW_PLAYING_CHANGED, playing, title, artist, album, iconUri);
    }

    public static Event cardFocused(int lightColor, int darkColor, String title, String packageName) {
        return new Event(CARD_FOCUSED, lightColor, darkColor, title, packageName);
    }

    public static Event programCardFocused(String title, Integer programType, String iconUri,
                                           int aspectRatio) {
        return new Event(PROGRAM_CARD_FOCUSED, title, new NullableInt(programType), iconUri, aspectRatio);
    }

    public static Event launcherIdle(boolean idle) {
        return new Event(LAUNCHER_IDLE_MODE_CHANGED, idle);
    }

    public int getEventType() {
        return type;
    }

    private static final class NullableInt {
        final Integer value;
        NullableInt(Integer value) {
            this.value = value;
        }
    }

    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeInt(type);
        for (Object field : fields) {
            if (field instanceof Integer) {
                out.writeInt((Integer) field);
            } else if (field instanceof Boolean) {
                out.writeInt((Boolean) field ? 1 : 0);
            } else if (field instanceof NullableInt) {
                Integer value = ((NullableInt) field).value;
                out.writeInt(value == null ? 0 : 1);
                if (value != null) out.writeInt(value);
            } else {
                out.writeString((String) field);
            }
        }
    }

    @Override public int describeContents() {
        return 0;
    }

    public static final Parcelable.Creator<Event> CREATOR = new Parcelable.Creator<Event>() {
        @Override public Event createFromParcel(Parcel in) {
            int type = in.readInt();
            switch (type) {
                case TIME_ELAPSED:
                    return new Event(type);
                case NOW_PLAYING_CHANGED:
                    return new Event(type, in.readInt() != 0, in.readString(), in.readString(),
                            in.readString(), in.readString());
                case CARD_FOCUSED:
                    return new Event(type, in.readInt(), in.readInt(), in.readString(), in.readString());
                case PROGRAM_CARD_FOCUSED: {
                    String title = in.readString();
                    Integer programType = readNullableInt(in);
                    String iconUri = in.readString();
                    int aspectRatio = in.readInt();
                    return new Event(type, title, new NullableInt(programType), iconUri, aspectRatio);
                }
                case LAUNCHER_IDLE_MODE_CHANGED:
                    return new Event(type, in.readInt() != 0);
                default:
                    return null;
            }
        }

        private Integer readNullableInt(Parcel in) {
            return in.readInt() == 0 ? null : in.readInt();
        }

        @Override public Event[] newArray(int size) {
            return new Event[size];
        }
    };
}
