package tv.projectivy.plugin.wallpaperprovider.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Wire-format checks against the hand-written copies of Projectivy's Parcelize classes. */
@RunWith(AndroidJUnit4.class)
public final class ProjectivyParcelTest {
    @Test
    public void wallpaperRoundTrip() {
        Wallpaper original = new Wallpaper(
                "android.resource://example/drawable/background", Wallpaper.IMAGE, Wallpaper.CROP,
                "Background", "https://example.test/source", "Author", "https://example.test/action");
        Wallpaper copy = roundTrip(original, Wallpaper.CREATOR);
        assertEquals(original.uri, copy.uri);
        assertEquals(original.type, copy.type);
        assertEquals(original.displayMode, copy.displayMode);
        assertEquals(original.title, copy.title);
        assertEquals(original.source, copy.source);
        assertEquals(original.author, copy.author);
        assertEquals(original.actionUri, copy.actionUri);
    }

    @Test
    public void timeElapsedEventRoundTrip() {
        Event original = Event.timeElapsed();
        Event copy = roundTrip(original, Event.CREATOR);
        assertEquals(Event.TIME_ELAPSED, copy.getEventType());
        assertTrue(java.util.Arrays.equals(parcelBytes(original), parcelBytes(copy)));
    }

    @Test
    public void programEventKeepsNullableIntegerEncoding() {
        Event original = Event.programCardFocused("A film", null, "content://icon", 2);
        Event copy = roundTrip(original, Event.CREATOR);
        assertEquals(Event.PROGRAM_CARD_FOCUSED, copy.getEventType());
        assertTrue(java.util.Arrays.equals(parcelBytes(original), parcelBytes(copy)));
    }

    @Test
    public void nowPlayingFieldOrderMatchesProjectivy() {
        Parcel parcel = Parcel.obtain();
        try {
            Event.nowPlayingChanged(true, "Song", "Artist", "Album", "content://icon")
                    .writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            assertEquals(Event.NOW_PLAYING_CHANGED, parcel.readInt());
            assertEquals(1, parcel.readInt());
            assertEquals("Song", parcel.readString());
            assertEquals("Artist", parcel.readString());
            assertEquals("Album", parcel.readString());
            assertEquals("content://icon", parcel.readString());
        } finally {
            parcel.recycle();
        }
    }

    @Test
    public void cardAndProgramFieldOrderMatchesProjectivy() {
        Parcel parcel = Parcel.obtain();
        try {
            Event.cardFocused(0x11223344, 0x55667788, "App", "example.app")
                    .writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            assertEquals(Event.CARD_FOCUSED, parcel.readInt());
            assertEquals(0x11223344, parcel.readInt());
            assertEquals(0x55667788, parcel.readInt());
            assertEquals("App", parcel.readString());
            assertEquals("example.app", parcel.readString());

            Parcel program = Parcel.obtain();
            try {
                Event.programCardFocused("Film", 7, null, 2).writeToParcel(program, 0);
                program.setDataPosition(0);
                assertEquals(Event.PROGRAM_CARD_FOCUSED, program.readInt());
                assertEquals("Film", program.readString());
                assertEquals(1, program.readInt());
                assertEquals(7, program.readInt());
                assertNull(program.readString());
                assertEquals(2, program.readInt());
            } finally {
                program.recycle();
            }
        } finally {
            parcel.recycle();
        }
    }

    @Test
    public void launcherIdleFieldOrderMatchesProjectivy() {
        Parcel parcel = Parcel.obtain();
        try {
            Event.launcherIdle(true).writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            assertEquals(Event.LAUNCHER_IDLE_MODE_CHANGED, parcel.readInt());
            assertEquals(1, parcel.readInt());
        } finally {
            parcel.recycle();
        }
    }

    private static <T> T roundTrip(Parcelable value, Parcelable.Creator<T> creator) {
        Parcel parcel = Parcel.obtain();
        try {
            value.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            T copy = creator.createFromParcel(parcel);
            assertNotNull(copy);
            return copy;
        } finally {
            parcel.recycle();
        }
    }

    private static byte[] parcelBytes(Parcelable value) {
        Parcel parcel = Parcel.obtain();
        try {
            value.writeToParcel(parcel, 0);
            return parcel.marshall();
        } finally {
            parcel.recycle();
        }
    }
}
