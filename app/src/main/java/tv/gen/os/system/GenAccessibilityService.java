package tv.gen.os.system;

import android.accessibilityservice.AccessibilityService;
import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import tv.gen.os.HomeActivity;
import tv.gen.os.control.GlobalPanel;
import tv.gen.os.control.SystemControls;
import tv.gen.os.core.Os;
import tv.gen.os.core.Pref;
import tv.gen.os.core.Prefs;

/**
 * Opens Control Center over any app when the Home button is held, and performs the few system
 * actions Android reserves for accessibility services (sleep, home). It does not read window
 * content: the service is declared without that capability.
 */
public final class GenAccessibilityService extends AccessibilityService {
    private static GenAccessibilityService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean holding;
    private boolean fired;
    private GlobalPanel panel;
    private CompanionPrompt companionPanel;
    private String companionId;

    public static boolean isRunning() {
        return instance != null;
    }

    public static boolean sleep() {
        return instance != null && instance.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    public static boolean powerMenu() {
        return instance != null && instance.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
    }

    /** Ask above any app; false lets the TV open its own dialog instead. */
    public static boolean askCompanion(String id) {
        if (instance == null) return false;
        instance.handler.post(() -> instance.showCompanion(id));
        return true;
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        CompanionService.start(this);
        // Right after the TV starts, take over from a Home app that cannot be replaced.
        if (SystemClock.elapsedRealtime() < 180_000 && on(Prefs.INSTANCE.getSetupDone()) && redirectsHome()) HomeActivity.Companion.open(this, "");
    }

    @Override
    public void onDestroy() {
        instance = null;
        closePanel();
        closeCompanion();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    private final Runnable held = () -> {
        fired = true;
        openPanel();
    };

    /** Many TVs keep their own Home app no matter what the user chooses, so the key is redirected here. */
    private boolean redirectsHome() {
        return on(Prefs.INSTANCE.getHomeButton()) && !SystemControls.INSTANCE.isDefaultHome(this);
    }

    private static boolean on(Pref<Boolean> pref) {
        return Os.INSTANCE.getStore().get(pref);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if ((key != KeyEvent.KEYCODE_HOME && key != KeyEvent.KEYCODE_BACK) || !on(Prefs.INSTANCE.getSetupDone())) return false;
        boolean back = "back".equals(Os.INSTANCE.getStore().get(Prefs.INSTANCE.getControlKey()));
        boolean control = on(Prefs.INSTANCE.getGlobalControl()) && key == (back ? KeyEvent.KEYCODE_BACK : KeyEvent.KEYCODE_HOME);
        boolean redirect = key == KeyEvent.KEYCODE_HOME && redirectsHome();
        if (!control && !redirect) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                holding = true;
                fired = false;
                if (control) handler.postDelayed(held, 450);
            }
            return true;
        }
        handler.removeCallbacks(held);
        if (holding && !fired) {
            // A short press keeps its normal meaning.
            if (panel != null) closePanel();
            else if (redirect) HomeActivity.Companion.open(this, "");
            else performGlobalAction(key == KeyEvent.KEYCODE_BACK ? GLOBAL_ACTION_BACK : GLOBAL_ACTION_HOME);
        }
        holding = false;
        return true;
    }

    private void showCompanion(String id) {
        if (companionPanel != null) {
            CompanionService.deny(companionId);
            closeCompanion();
        }
        if (panel != null) closePanel();
        companionId = id;
        if (Build.VERSION.SDK_INT >= 30) capture(behind -> attachCompanion(id, behind));
        else attachCompanion(id, null);
    }

    private void attachCompanion(String id, Bitmap behind) {
        if (companionPanel != null || instance == null) return;
        companionPanel = new CompanionPrompt(Os.INSTANCE.localized(this), behind,
                () -> {
                    CompanionService.accept(id);
                    closeCompanion();
                },
                () -> {
                    CompanionService.deny(id);
                    closeCompanion();
                });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        getSystemService(WindowManager.class).addView(companionPanel, lp);
        companionPanel.open();
    }

    private void closeCompanion() {
        final CompanionPrompt p = companionPanel;
        companionPanel = null;
        companionId = null;
        if (p == null) return;
        p.close(() -> {
            if (p.isAttachedToWindow()) getSystemService(WindowManager.class).removeView(p);
        });
    }

    private void openPanel() {
        if (panel != null) {
            closePanel();
            return;
        }
        if (HomeActivity.openControl()) return;
        if (Build.VERSION.SDK_INT >= 30) capture(this::attach);
        else attach(null);
    }

    /** Receives a still of the screen, or null when Android did not allow one. */
    public interface Picture {
        void got(Bitmap picture);
    }

    /** For Gen Keyboard. False when the service is off. */
    @TargetApi(30)
    public static boolean picture(Picture to) {
        if (instance == null) return false;
        instance.capture(to);
        return true;
    }

    /** One still of the current app, kept in memory only, so the glass has something to refract. */
    @TargetApi(30)
    private void capture(Picture to) {
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override
            public void onSuccess(ScreenshotResult result) {
                Bitmap copy = null;
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    if (hardware != null) copy = hardware.copy(Bitmap.Config.ARGB_8888, false);
                }
                to.got(copy);
            }

            @Override
            public void onFailure(int code) {
                to.got(null);
            }
        });
    }

    private void attach(Bitmap behind) {
        if (panel != null) return;
        panel = new GlobalPanel(Os.INSTANCE.localized(this), behind, this::closePanel);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        getSystemService(WindowManager.class).addView(panel, lp);
        panel.open();
    }

    private void closePanel() {
        final GlobalPanel p = panel;
        if (p == null) return;
        panel = null;
        p.close(() -> {
            if (p.isAttachedToWindow()) getSystemService(WindowManager.class).removeView(p);
        });
    }
}
