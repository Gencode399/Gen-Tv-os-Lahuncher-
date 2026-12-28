package tv.gen.os.core

import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup

/**
 * Whether a finger or the remote drives the interface right now. The remote needs a visible focus;
 * under a finger the same highlight would only look like a stuck selection, so it is hidden until
 * the next key press.
 */
object Touch {
    var active = false
        private set

    /** The device has a touchscreen at all. Some TV boxes claim one without having it. */
    var screen = false
        private set

    /** A tablet, phone or board without a TV remote. */
    var only = false
        private set

    fun detect(ctx: Context) {
        val pm = ctx.packageManager
        screen = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        only = screen && !pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        active = only
    }

    /** Returns true when the mode changed. Views made by `focusable` keep their focus spring as tag. */
    fun use(finger: Boolean, root: View): Boolean {
        if (active == finger) return false
        active = finger
        refresh(root)
        return true
    }

    private fun refresh(v: View) {
        v.invalidate()
        if (v.isFocused) (v.tag as? Spring)?.to(if (active) 0f else 1f)
        if (v is ViewGroup) for (i in 0 until v.childCount) refresh(v.getChildAt(i))
    }
}
