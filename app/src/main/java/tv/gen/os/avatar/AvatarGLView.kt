package tv.gen.os.avatar

import android.content.Context
import android.opengl.GLSurfaceView
import tv.gen.os.core.Motion

/** Runs only while the studio is visible; Reduce motion leaves a still, fully rendered avatar. */
class AvatarGLView(context: Context) : GLSurfaceView(context) {
    private val avatarRenderer = AvatarGLRenderer(AvatarConfig())
    private var running = false

    init {
        setEGLContextClientVersion(2)
        setPreserveEGLContextOnPause(true)
        setRenderer(avatarRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setAvatar(config: AvatarConfig) {
        avatarRenderer.update(config)
        requestRender()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        // GL deletion must run on the renderer thread while its EGL context is still current.
        queueEvent { avatarRenderer.delete() }
        sync(false)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changed: android.view.View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        sync()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        sync()
    }

    private fun sync(force: Boolean? = null) {
        val active = force ?: (isAttachedToWindow && isShown)
        if (active == running) {
            if (active) renderMode = if (Motion.reduced) RENDERMODE_WHEN_DIRTY else RENDERMODE_CONTINUOUSLY
            return
        }
        running = active
        if (active) {
            renderMode = if (Motion.reduced) RENDERMODE_WHEN_DIRTY else RENDERMODE_CONTINUOUSLY
            onResume()
            requestRender()
        } else {
            onPause()
        }
    }
}
