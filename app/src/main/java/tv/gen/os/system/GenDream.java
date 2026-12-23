package tv.gen.os.system;

import android.service.dreams.DreamService;

import tv.gen.os.core.Os;
import tv.gen.os.home.SaverView;

/** Offers the Gen TV OS landscapes as an Android system screen saver. */
public final class GenDream extends DreamService {
    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setContentView(new SaverView(Os.INSTANCE.localized(this)));
    }
}
