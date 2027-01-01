package tv.gen.os.ui

import android.graphics.Canvas
import android.view.InputDevice
import android.view.MotionEvent
import tv.gen.os.core.Wide
import tv.gen.os.core.Ui
import tv.gen.os.core.Touch
import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import tv.gen.os.settings.activity
import tv.gen.os.control.SystemControls
import tv.gen.os.HomeActivity
import tv.gen.os.core.place
import tv.gen.os.R
import tv.gen.os.cinema.CinemaPage
import tv.gen.os.control.ControlCenter
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.Os
import tv.gen.os.core.jelly
import tv.gen.os.core.lerp
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.HomePage
import tv.gen.os.home.ProfilePage
import tv.gen.os.home.Saver
import tv.gen.os.settings.Catalog
import tv.gen.os.settings.SettingsPage

/** Quiet ground for pages that ask for something: the wallpaper, molten, with glass on top. */
fun Page.den(dark: Float = 0.5f): GlassScene {
    val ground = GlassScene(context)
    ground.addView(tv.gen.os.home.Backdrop(context).apply {
        scene = ground
        melt = 1f
        dim = dark
        show("w") { tv.gen.os.home.Art.wallpaper(context, tv.gen.os.home.Art.current()) }
    }, FrameLayout.LayoutParams(-1, -1))
    addView(ground, 0, FrameLayout.LayoutParams(-1, -1))
    return ground
}

/** One full-screen place in the interface. Focus never leaves it while it is on top. */
abstract class Page(val stage: Stage) : FrameLayout(stage.context), Wide {
    /** Set while it fades out, so it cannot swallow or act on taps any more. */
    var leaving = false

    /** Whether Back leads somewhere, which shows the back button on touchscreens. */
    open val backable get() = stage.depth > 1
    open val heading get() = ""

    override fun dispatchTouchEvent(e: MotionEvent) = !leaving && super.dispatchTouchEvent(e)

    /** Pages are stacked, so touches must not reach the one below. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent) = true

    private var last: View? = null

    /** Appearance this page was built with. */
    var look = Ui.look

    /** The same page in the current appearance, or null when it does not depend on it. */
    open fun fresh(): Page? = null

    /** Where on the screen it came from, in pixels. It opens out of this shape and returns into it. */
    var origin: android.graphics.RectF? = null
    private var hole: android.graphics.Rect? = null
    private var holeRadius = 0f

    /** Shows only this part of the page; null shows everything. */
    fun window(r: android.graphics.Rect?, radius: Float = 0f) {
        hole = r
        holeRadius = radius
        if (r == null) {
            clipToOutline = false
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            return
        }
        if (!clipToOutline) {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    hole?.let { o.setRoundRect(it, holeRadius) }
                    o.alpha = 0f
                }
            }
            clipToOutline = true
        }
        invalidateOutline()
    }

    abstract fun focusFirst()
    open fun back(): Boolean = false
    open fun shown() {}

    /** Android or another app was in front, or a child page closed, and data may have changed. */
    open fun resumed() {}

    /** Hidden while Control Center shows its own clock in the same corner. */
    open val pill: View? = null
    protected var veiled = false
        private set

    fun veil(on: Boolean) {
        veiled = on
        pill?.alpha = if (on) 0f else pillAlpha
    }

    protected open val pillAlpha: Float get() = 1f
    open fun gone() {}
    open fun focusables(): List<View> = emptyList()

    /** The appearance this page should have now. */
    open fun wanted() = Ui.look

    fun rememberFocus() {
        last = findFocus()
    }

    fun restoreFocus() {
        val v = last
        if (v == null || !v.isAttachedToWindow || !v.requestFocus()) focusFirst()
    }

    override fun focusSearch(focused: View?, direction: Int): View? =
        FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: null.also {
            if (!Touch.active) focused?.jelly?.bump(Motion.towardsX, Motion.towardsY)
        }
}

/** Owns the page stack, the overlays above it and everything they need to feel like one system. */
@SuppressLint("ViewConstructor")
class Stage(ctx: Context, private val restart: () -> Unit) : FrameLayout(ctx) {
    /** Overlays look through this scene at the pages. */
    val scene = GlassScene(ctx).apply { live = true }
    private val pages = ArrayList<Page>()
    private val overlays = ArrayList<Overlay>()
    private val lip = tv.gen.os.glass.Lip(ctx, scene)
    private var note: View? = null
    private var lastInput = SystemClock.uptimeMillis()
    var active = false
    val hasOverlay get() = overlays.isNotEmpty()
    val depth get() = pages.size
    private val backButton = BackButton()

    init {
        setBackgroundColor(0xff000000.toInt())
        clipChildren = false
        fill(scene)
        fill(lip)
        val at = LayoutParams(76.ui, 76.ui, Gravity.TOP or if (Ui.rtl) Gravity.RIGHT else Gravity.LEFT)
        at.topMargin = 12.ui
        at.leftMargin = (Ui.ox + 14).ui
        at.rightMargin = at.leftMargin
        addView(backButton, at)
    }

    /** Shows the back button while a finger is in use and there is somewhere to go back to. */
    fun refreshBack() = backButton.show(Touch.active && overlays.isEmpty() && pages.lastOrNull()?.backable == true)

    private inner class BackButton : GlassPanel(context, scene, 38) {
        private val arrow = context.glyph(R.drawable.ic_caret_right)
        private val shown = Spring(0f, 0.3f, 1f) {
            alpha = it.coerceIn(0f, 1f)
            visibility = if (it > 0.02f) View.VISIBLE else View.INVISIBLE
        }

        init {
            tint = 0x59181b20
            blur = 12.u
            depth = 16.u
            visibility = View.INVISIBLE
            contentDescription = context.getString(R.string.button_back)
            isSoundEffectsEnabled = false
            setOnClickListener { this@Stage.back() }
            isFocusable = false // Only for fingers; the remote has its own Back key.
        }

        fun show(on: Boolean) = shown.to(if (on) 1f else 0f)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.save()
            if (!Ui.rtl) canvas.scale(-1f, 1f, width / 2f, 0f)
            arrow.drawIn(canvas, width / 2f - 17.u, height / 2f - 18.u, 36.u)
            canvas.restore()
        }
    }

    fun isTop(p: Page) = pages.lastOrNull() === p

    /** Heading of the page in view, where it has one. */
    val showing get() = pages.lastOrNull()?.heading.orEmpty()

    /** Something behind the page in view changed, such as an account that finished loading. */
    fun changed() {
        pages.lastOrNull()?.shown()
    }

    /** Grows out of [r] like a drop, or shrinks back into it. The width runs ahead of the height. */
    private fun pour(p: Page, r: android.graphics.RectF, open: Boolean, done: () -> Unit) {
        val hole = android.graphics.Rect()
        val full = android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat())
        val from = if (open) 0f else 1f
        val fluid = Motion.stretch > 0f
        var tx = from
        val across = Spring(from, if (open) 0.42f else 0.36f, if (fluid) 0.8f else 1f) { tx = it }
        val down = Spring(from, if (open) 0.54f else 0.4f, if (fluid && open) 0.84f else 1f) { ty ->
            val x = tx.coerceIn(0f, 1f)
            val y = ty.coerceIn(0f, 1f)
            hole.set(lerp(r.left, full.left, x).toInt(), lerp(r.top, full.top, y).toInt(), lerp(r.right, full.right, x).toInt(), lerp(r.bottom, full.bottom, y).toInt())
            val corner = lerp(r.height() * 0.17f, 0f, minOf(x, y) * minOf(x, y)) + 90.u * 4 * y * (1 - y)
            p.window(hole, corner)
            val k = minOf(x, y)
            lip.around(hole, corner, (1f - k * k * k) * (ty * 4f).coerceIn(0f, 1f))
            p.alpha = (ty * 4f).coerceIn(0f, 1f)
        }
        across.snap(from)
        down.snap(from)
        across.to(1f - from)
        down.to(1f - from) {
            p.window(null)
            lip.around(hole, 0f, 0f)
            done()
        }
    }

    /** Swaps a page for a new one that looks the same apart from the changed appearance. */
    private fun renew(p: Page, always: Boolean = false): Page {
        val i = pages.indexOf(p)
        val n = if (i >= 0 && (always || p.look != p.wanted())) p.fresh() else null
        if (n == null) return p
        val focused = pages.lastOrNull() === p && overlays.isEmpty()
        n.origin = p.origin
        pages[i] = n
        scene.addView(n, scene.indexOfChild(p) + 1, LayoutParams(-1, -1))
        n.visibility = p.visibility
        n.veil(overlays.any { it is ControlCenter })
        p.leaving = true
        p.gone()
        n.shown()
        if (focused) n.focusFirst()
        Spring(0f, 0.3f, 1f) { n.alpha = it.coerceIn(0f, 1f) }.also { it.snap(0f) }.to(1f) { scene.removeView(p) }
        return n
    }

    /** Applies a changed text size, colour or icon style to the page in view. */
    fun renew(always: Boolean = false) {
        pages.lastOrNull()?.let { renew(it, always) }
    }

    /** The cinematic drift of a plain push: the page arrives from where the user acted, with depth. */
    private fun drift(open: Boolean, towards: Float = 1f): Float =
        (if (Ui.rtl) -1 else 1) * 26.ui * towards * (if (open) 1f else -1f)

    fun push(p: Page, from: android.graphics.RectF? = null) {
        p.origin = from
        val below = pages.lastOrNull()
        below?.rememberFocus()
        pages += p
        scene.addView(p, LayoutParams(-1, -1))
        p.alpha = 0f
        p.shown()
        p.focusFirst()
        refreshBack()
        if (from != null && !Motion.reduced && width > 0) {
            val b = below
            pour(p, from, true) { if (b != null && pages.lastOrNull() !== b) b.visibility = View.INVISIBLE }
            return
        }
        val side = if (Motion.reduced) 0f else drift(true)
        val deep = if (Motion.reduced) 0f else drift(true, 0.55f)
        p.translationX = side
        // Apple's .snappy: the page answers like a navigation push on the iPhone.
        Spring(0f, Motion.snappy.first, Motion.snappy.second) {
            p.alpha = it.coerceIn(0f, 1f)
            p.scaleX = 0.94f + 0.06f * it
            p.scaleY = 0.94f + 0.06f * it
            p.translationX = side * (1f - it)
            below?.let { b ->
                b.scaleX = 1f + 0.05f * it
                b.scaleY = 1f + 0.05f * it
                // The page underneath gives way and recedes, the way depth feels on a stage.
                b.translationX = -deep * it
            }
        }.to(1f) {
            if (below != null && pages.lastOrNull() !== below) below.visibility = View.INVISIBLE
            below?.let { b -> b.translationX = 0f }
        }
    }

    fun pop() {
        if (pages.size < 2) return
        val top = pages.removeAt(pages.size - 1)
        pages.last().visibility = View.VISIBLE
        var below = renew(pages.last())
        top.leaving = true
        top.gone()
        below.shown()
        // A child page can return after Android or another package changed the data behind it.
        // Resume the revealed page as well as redrawing it, so settings reload their state.
        below.resumed()
        // resumed() may renew the page for a new appearance; do not focus or animate the old one.
        below = pages.last()
        below.restoreFocus()
        refreshBack()
        Os.sounds.back()
        val into = top.origin
        if (into != null && !Motion.reduced) {
            below.scaleX = 1f
            below.scaleY = 1f
            return pour(top, into, false) { scene.removeView(top) }
        }
        // And .smooth on the way back: arriving home never bounces.
        Spring(1f, Motion.smooth.first, Motion.smooth.second) {
            top.alpha = it.coerceIn(0f, 1f)
            top.scaleX = 0.94f + 0.06f * it
            top.scaleY = 0.94f + 0.06f * it
            top.translationX = drift(true) * (1f - it)
            below.scaleX = 1f + 0.05f * it
            below.scaleY = 1f + 0.05f * it
            below.translationX = -drift(true, 0.55f) * it
        }.to(0f) {
            scene.removeView(top)
            below.translationX = 0f
        }

    }

    /** Replaces the whole stack, for setup and profile switches. */
    fun reset(p: Page) {
        overlays.toList().forEach { dismiss(it) }
        val old = pages.toList()
        pages.clear()
        old.forEach {
            it.leaving = true
            it.gone()
        }
        push(p)
        Os.main.postDelayed({ old.forEach { scene.removeView(it) } }, 500)
    }

    /** True while a locked profile has not been opened yet; nothing else may be reached meanwhile. */
    val guarded get() = Os.profiles.current.locked && pages.any { it is ProfilePage }

    private fun needsPicker() = Os.profiles.current.locked || (Os.store[Prefs.askProfile] && Os.profiles.all.size > 1)

    fun home() {
        if (guarded || pages.firstOrNull() !is HomePage) return
        overlays.toList().forEach { dismiss(it) }
        val home = pages.firstOrNull() as? HomePage ?: return
        if (pages.size == 1) home.toTop()
        while (pages.size > 1) pop()
    }

    fun show(o: Overlay) {
        if (overlays.isEmpty()) pages.lastOrNull()?.rememberFocus()
        overlays += o
        if (o is ControlCenter) pages.lastOrNull()?.veil(true)
        o.close = { dismiss(o) }
        if (o is Dialog && o.origin == null) o.origin = focusedRect()
        addView(o, LayoutParams(-1, -1))
        o.enter()
        refreshBack()
    }

    /** Where the control in focus is, so that what it opens can grow out of it. */
    fun focusedRect(): android.graphics.RectF? {
        val v = (overlays.lastOrNull()?.takeIf { !it.leaving } ?: pages.lastOrNull())?.findFocus() ?: return null
        return v.screenRect().takeIf { it.width() > 4f && it.width() < width * 0.7f && it.height() < height * 0.5f }
    }

    fun dismiss(o: Overlay) {
        if (!overlays.remove(o)) return
        // Hand focus back first so the closing overlay cannot swallow the next key press.
        o.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val under = overlays.lastOrNull()
        if (under != null) under.enter() else pages.lastOrNull()?.restoreFocus()
        o.leaving = true
        o.leave {
            removeView(o)
            // Its glass has run back into the pill by now.
            if (o is ControlCenter && overlays.none { it is ControlCenter }) pages.forEach { it.veil(false) }
        }
        refreshBack()
    }

    fun dialog(title: String, message: String = "", vararg buttons: Pair<String, () -> Unit>) =
        show(Dialog(context, scene, title, message, buttons.toList()))

    fun toast(text: String) {
        note?.let { removeView(it) }
        val p = GlassPanel(context, scene, 44).apply {
            blur = 20.u
            tint = 0x70181a1f
            alpha = 0f
        }
        val l = context.label(text, 28, 550).apply {
            gravity = Gravity.CENTER
            setPadding(44.ui, 0, 44.ui, 0)
        }
        p.addView(l, LayoutParams(-2, -1))
        addView(p, LayoutParams(-2, 88.ui, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        note = p
        val s = Spring(0f, 0.5f, 0.66f) {
            p.emerge(it)
            p.translationY = lerpY(it)
            // Falls out of the top edge as a narrow drop and widens when it lands.
            p.scaleX = if (Motion.reduced) 1f else lerp(0.55f, 1f, it)
        }
        s.to(1f)
        Os.main.postDelayed({
            s.to(0f) {
                removeView(p)
                if (note === p) note = null
            }
        }, Motion.stay(3200))
    }

    /** Asks Android to make Gen TV OS the Home app, and says so when the TV does not allow it. */
    fun chooseHome() {
        val ok = (context.activity() as? HomeActivity)?.let { SystemControls.requestDefaultHome(it) } ?: false
        // Checked when the system screen closes, or soon after if none opened.
        homeAsked = ok
        if (ok) Os.main.postDelayed({ if (hasWindowFocus()) checkHome() }, 1500) else toast(context.getString(R.string.home_fixed))
    }

    private var homeAsked = false

    private fun checkHome() {
        if (!homeAsked) return
        homeAsked = false
        if (!SystemControls.isDefaultHome(context)) toast(context.getString(R.string.home_fixed))
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) postDelayed({ // Android applies the choice a moment later.
            checkHome()
            if (overlays.isEmpty()) pages.lastOrNull()?.resumed()
        }, 400)
    }

    private fun lerpY(t: Float) = (-100 + 156 * t).u

    // Destinations -------------------------------------------------------------------------------

    fun openControl() {
        if (guarded || pages.firstOrNull() !is HomePage || overlays.any { it is ControlCenter }) return
        show(ControlCenter(context, scene, object : ControlCenter.Host {
            override fun search() = push(tv.gen.os.home.SearchPage(this@Stage))
            override fun profiles() = push(ProfilePage(this@Stage))
            override fun settings(section: String) = openSettings(section)
            override fun message(text: String) = toast(text)
            override fun choose(p: tv.gen.os.core.Profile) = this@Stage.choose(p)
            override fun addProfile() = this@Stage.addProfile()
            override fun changed() = renew()
        }))
    }

    /** Whoever sits in front of the TV has to know the PIN of the first profile, if it has one. */
    private fun askOwner(act: () -> Unit) {
        val owner = Os.profiles.owner
        push(PinPage(this, context.getString(R.string.owner_pin, owner.name)) { pin ->
            owner.unlocks(pin).also { ok ->
                if (ok) {
                    pop()
                    act()
                }
            }
        })
    }

    /** For what only the owner may change. Without a PIN everybody may. */
    fun asOwner(act: () -> Unit) = if (!Os.profiles.owner.locked || Os.profiles.owner.id == Os.profiles.current.id) act() else askOwner(act)

    fun openSettings(section: String = "", from: android.graphics.RectF? = null) = if (Os.profiles.current.child) asOwner { settings(section, null) } else settings(section, from)

    private fun settings(section: String, from: android.graphics.RectF?) {
        Os.applyTheme()
        val c = Catalog(this)
        push(SettingsPage(this, c.root()), if (section.isEmpty()) from else null)
        if (section.isNotEmpty()) c.section(section)?.let { push(SettingsPage(this, it)) }
    }

    fun openCinema(from: android.graphics.RectF? = null) {
        if (Os.profiles.current.cinema) push(CinemaPage(this), from)
    }

    fun openHome() {
        val first = HomePage(this)
        reset(first)
        if (needsPicker()) push(ProfilePage(this))
    }

    fun openSwitcher() {
        if (guarded || pages.firstOrNull() !is HomePage || overlays.any { it is tv.gen.os.home.Switcher }) return
        overlays.toList().forEach { dismiss(it) }
        val apps = Os.apps.recent()
        if (apps.isEmpty()) return toast(context.getString(R.string.no_recent))
        show(tv.gen.os.home.Switcher(context, apps) { a -> open(a) })
    }

    /** Opens an app or one of the built-in places. [from] is where its icon is on the screen. */
    fun open(a: tv.gen.os.home.AppEntry, from: android.graphics.RectF? = null) {
        if (a.id in Os.profiles.current.blocked) {
            if (Os.profiles.owner.locked) return askOwner { enter(a, null) }
            return dialog(a.label, context.getString(R.string.app_blocked), context.getString(R.string.done) to {})
        }
        enter(a, from)
    }

    private fun enter(a: tv.gen.os.home.AppEntry, from: android.graphics.RectF?) {
        Os.apps.opened(a.id)
        when (a.id) {
            tv.gen.os.home.Apps.CINEMA -> openCinema(from)
            tv.gen.os.home.Apps.STORE -> push(tv.gen.os.store.StorePage(this), from)
            tv.gen.os.home.Apps.SETTINGS -> openSettings(from = from)
            tv.gen.os.home.Apps.SEARCH -> push(tv.gen.os.home.SearchPage(this), from)
            else -> if (!Os.apps.launch(context, a, from)) toast(context.getString(R.string.app_failed))
        }
    }

    fun choose(p: tv.gen.os.core.Profile) {
        if (p.locked) push(PinPage(this, context.getString(R.string.enter_pin)) { pin ->
            p.unlocks(pin).also { ok -> if (ok) switchProfile(p.id) }
        }) else switchProfile(p.id)
    }

    fun addProfile() = if (Os.profiles.current.child) asOwner { newProfile() } else newProfile()

    private fun newProfile() = push(TextPage(this, context.getString(R.string.profile_name), "") { name ->
        val p = Os.profiles.create(name)
        Os.profiles.put(p)
        switchProfile(p.id)
    })

    fun switchProfile(id: String) {
        Os.profiles.activate(id)
        Os.applyProfile()
        reset(HomePage(this))
    }

    fun wake() {
        if (pages.firstOrNull() !is HomePage || pages.any { it is ProfilePage }) return
        if (needsPicker()) push(ProfilePage(this))
    }

    fun recreate() = restart()

    // Input --------------------------------------------------------------------------------------

    private val idle = object : Runnable {
        override fun run() {
            val minutes = Os.store[Prefs.saverAfter]
            val quiet = SystemClock.uptimeMillis() - lastInput
            if (active && minutes > 0 && quiet > minutes * 60_000L && !keepAwake && overlays.none { it is Saver } && pages.firstOrNull() is HomePage) {
                show(Saver(context))
            }
            postDelayed(this, 10_000)
        }
    }

    /** Set by the player so the screen saver never interrupts a film. */
    var keepAwake = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(idle, 10_000)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(idle)
        super.onDetachedFromWindow()
    }

    private fun finger(on: Boolean) {
        if (Touch.use(on, this)) refreshBack()
    }

    private var edge = Edge.NONE
    private var swiped = false
    private var sideBack = 0L
    private var x0 = 0f
    private var y0 = 0f

    private enum class Edge { NONE, SIDE, TOP }

    /** Swipe in from the leading edge to go back, down from the top for Control Center. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        lastInput = SystemClock.uptimeMillis()
        val top = overlays.lastOrNull()
        if (top is Saver) {
            if (e.actionMasked == MotionEvent.ACTION_UP) dismiss(top)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finger(!e.isFromSource(InputDevice.SOURCE_MOUSE))
                swiped = false
                x0 = e.x
                y0 = e.y
                edge = when {
                    !Touch.active -> Edge.NONE
                    y0 < 36.u -> Edge.TOP
                    (if (Ui.rtl) width - x0 else x0) < 36.u -> Edge.SIDE
                    else -> Edge.NONE
                }
            }
            // On a busy device a quick swipe may consist of nothing but its two ends.
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (edge != Edge.NONE && !swiped) {
                val inward = (e.x - x0) * Ui.dir
                val down = e.y - y0
                swiped = if (edge == Edge.SIDE) inward > 90.u && inward > kotlin.math.abs(down) else down > 90.u && down > kotlin.math.abs(e.x - x0)
                if (swiped) {
                    // Whatever the finger started on must let go of it.
                    val c = MotionEvent.obtain(e)
                    c.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(c)
                    c.recycle()
                    if (edge == Edge.TOP) openControl() else {
                        sideBack = SystemClock.uptimeMillis()
                        back()
                    }
                }
            }
        }
        return swiped || super.dispatchTouchEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        lastInput = SystemClock.uptimeMillis()
        // Volume keys and the navigation bar's Back also exist on tablets.
        if (e.keyCode != KeyEvent.KEYCODE_BACK && !e.isSystem) finger(false)
        Motion.towards(e)
        val top = overlays.lastOrNull()
        if (top is Saver) {
            if (e.action == KeyEvent.ACTION_UP) dismiss(top)
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                // Android's own back gesture may recognise the swipe that already went back here.
                if (e.action == KeyEvent.ACTION_UP && SystemClock.uptimeMillis() - sideBack > 500) back()
                return true
            }
            KeyEvent.KEYCODE_APP_SWITCH -> {
                if (e.action == KeyEvent.ACTION_UP) openSwitcher()
                return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                if (e.action == KeyEvent.ACTION_UP && pages.firstOrNull() is HomePage) {
                    if (top is ControlCenter) dismiss(top) else openControl()
                }
                return true
            }
        }
        if (top != null) return top.dispatchKeyEvent(e) || arrows(top, e)
        return super.dispatchKeyEvent(e)
    }

    /** Moves focus inside an overlay without letting it escape to the page below. */
    private fun arrows(o: Overlay, e: KeyEvent): Boolean {
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return false
        }
        if (e.action == KeyEvent.ACTION_DOWN) {
            val now = o.findFocus()
            val next = FocusFinder.getInstance().findNextFocus(o, now, dir)
            if (next != null) next.requestFocus(dir) else if (e.repeatCount == 0) now?.jelly?.bump(Motion.towardsX, Motion.towardsY)
        }
        return true
    }

    fun back() {
        val o = overlays.lastOrNull()
        if (o != null) {
            if (!o.back()) {
                Os.sounds.back()
                dismiss(o)
            }
            return
        }
        val p = pages.lastOrNull() ?: return
        if (!p.back()) pop()
    }
}

/** Clock, Do Not Disturb mark and profile picture in the top corner; opens Control Center. */
@SuppressLint("ViewConstructor")
class StatusPill(ctx: Context, scene: GlassScene, open: () -> Unit) : GlassPanel(ctx, scene, 30) {
    private val roomy = Os.store[Prefs.showClock]
    private val clock = ctx.label("", 27, 600, fixed = true).apply { gravity = Gravity.CENTER_VERTICAL }
    private val moon = View(ctx).apply { background = ctx.glyph(R.drawable.ic_moon_fill) }
    private var face: Avatar? = null
    private val jelly = Jelly(this)
    private val focus = Spring(0f, 0.3f, 0.7f) {
        lit = it.coerceIn(0f, 1f)
        jelly.lift(1f + 0.08f * it, 1f + 0.08f * it)
        val ink = tv.gen.os.core.mix(-1, 0xff0b0c0e.toInt(), it)
        clock.setTextColor(ink)
        moon.background.setTint(ink)
    }
    private val tick = object : Runnable {
        override fun run() {
            clock.text = Clock.now(context)
            postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    init {
        tint = 0x33000000
        blur = 12.u
        depth = 16.u
        focusable(focus, open)
        contentDescription = ctx.getString(R.string.control_center)
        place(clock, 28, 0, null, 60)
        clock.gravity = Gravity.CENTER_VERTICAL
        place(moon, if (roomy) 136 else 16, 17, 26, 26)
        if (!roomy) clock.visibility = View.INVISIBLE
        refresh()
    }

    fun refresh() {
        face?.let { removeView(it) }
        val p = Os.profiles.current
        face = place(Avatar(context, p.initial, p.color, p.avatar), if (roomy) 172 else 52, 8, 44, 44)
        moon.visibility = if (Os.store[Prefs.doNotDisturb]) View.VISIBLE else View.INVISIBLE
        clock.text = Clock.now(context)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}

object Clock {
    fun now(ctx: Context): String {
        val pattern = if (Os.store[Prefs.clock24]) "HH:mm" else "h:mm a"
        return java.text.SimpleDateFormat(pattern, ctx.resources.configuration.locales[0]).format(java.util.Date(tv.gen.os.core.Motion.clock))
    }

    fun date(ctx: Context): String {
        val l = ctx.resources.configuration.locales[0]
        return java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(l, "EEEEdMMMM"), l).format(java.util.Date())
    }
}
