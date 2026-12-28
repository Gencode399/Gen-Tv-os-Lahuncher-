package tv.gen.os.system;

import android.service.dreams.DreamService;

import tv.gen.os.core.Os;
import tv.gen.os.home.SaverView;

/** Gen Dream: the project's own fullscreen Android system screen saver. */
public final class GenDream extends DreamService {
    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setContentView(new SaverView(Os.INSTANCE.localized(this)));
    }
}
