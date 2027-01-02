package tv.gen.os.home

import kotlin.math.roundToInt
import kotlin.math.abs
import android.view.MotionEvent
import tv.gen.os.ui.Drag
import tv.gen.os.core.Touch
import tv.gen.os.core.Layer
import android.annotation.SuppressLint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.cinema.Cinema
import tv.gen.os.core.Jelly
import tv.gen.os.core.Motion
import tv.gen.os.core.jelly
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.ui
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import android.widget.LinearLayout
import tv.gen.os.ui.ContextMenu
import tv.gen.os.ui.Page
import tv.gen.os.ui.focusable
import tv.gen.os.widgets.WidgetSpec
import tv.gen.os.widgets.WidgetStore
import tv.gen.os.widgets.WidgetView
import tv.gen.os.ui.Shade
import tv.gen.os.ui.Stage
import tv.gen.os.ui.StatusPill
import tv.gen.os.ui.TextPage
import tv.gen.os.ui.lines

/** The Home Screen: Top Shelf, a glass dock with the first row of apps, and the grid below it. */
@SuppressLint("ViewConstructor")
class HomePage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val backdrop = Backdrop(context).also { it.scene = ground }
    private val dock = GlassPanel(context, ground, 58).apply {
        tint = white(0.13f)
        blur = 9.u
        depth = 34.u
        refraction = 62.u
        floats = true
        visibility = if (Os.store[Prefs.dockGlass]) VISIBLE else INVISIBLE
    }
    /** The app in focus lights the dock from within, and the light glides along with the focus. */
    private val glow = Spring(0f, 0.6f, 1f) { shine() }
    private val glowAt = Spring(-1f, 0.42f, 0.86f) { shine() }

    private fun shine() {
        dock.spot = if (glow.value > 0.01f) tv.gen.os.glass.Spot(glowAt.value, dockH.u / 2, 260.u, glow.value) else null
    }

    private fun light(t: AppTile?) {
        val on = t != null && !Touch.active && where[t]?.get(1) == 0
        if (on) {
            val x = t!!.goal + tileW.u / 2 - (Ui.ox + 45).u
            if (glow.target < 0.5f) glowAt.snap(x) else glowAt.to(x)
        }
        glow.to(if (on) 1f else 0f)
    }

    private val haze = Os.store[Prefs.wallBlur] / 100f

    /** The dock is one drop: it leans and stretches when focus pushes against its ends. */
    private val gel = Jelly(dock, 0.22f) { _, _ -> placeDock() }
    private val shelf = Layer(context)
    private val shelfTitle = context.label("", 78, 750).lines(1)
    private val shelfNote = context.label("", 30, 500, white(0.8f)).lines(2)
    private val grid = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
    }
    override val pill = StatusPill(context, ground) { stage.openControl() }
    private val tiles = ArrayList<AppTile>()
    private var focusId: String? = null
    private var settled = false
    private var moving: AppTile? = null
    private var columns = 6

    /**
     * The dock is a window over every app: a finger pages it sideways, focus pages it, and the
     * grid below holds every app that is not on the page. [where] remembers each tile's column
     * and row in that visual grid — the dock is row 0 — so the arrows and the finger agree.
     */
    private var dockPage = 0
    private var dockShift = 0f
    private var dockMax = 0
    private var gridSeq: List<AppTile> = emptyList()
    private val where = HashMap<AppTile, IntArray>()

    /** Room for names under the icons in the dock. Normally the Top Shelf already says what is in focus. */
    private val below = if (Os.store[Prefs.iconNames] == "always" || (Touch.active && Os.store[Prefs.iconNames] != "never")) 30f else 0f
    private val dockH = DOCK_H + below
    private var tileW = 0f
    private var tileH = 0f

    /** The widget shelf: the user's cards between the dock and the grid. Empty store, no shelf, no shift. */
    private val widgetSpecs = if (Os.store[Prefs.widgetsOn]) WidgetStore.all() else emptyList()
    private val widgetShift = if (widgetSpecs.isEmpty()) 0f else 238f
    private val widgetShelf = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }

    private val scroll: Spring = Spring(0f, 0.5f, 0.95f) {
        grid.translationY = -it
        widgetShelf.translationY = -it
        placeDock()
        backdrop.melt = maxOf(haze, it / 420.u)
        shelf.alpha = (1f - it / 220.u).coerceIn(0f, 1f) * shelfIn
        shelf.translationY = -it * 0.6f
        if (!veiled) pill.alpha = pillAlpha
    }
    private fun placeDock() {
        dock.translationX = gel.dx
        dock.translationY = gel.dy - scroll.value
    }

    override fun wanted() = Os.homeLook()

    override fun fresh() = HomePage(stage).also {
        it.focusId = focusId
        it.backdrop.adopt(backdrop)
        it.scroll.snap(scroll.target)
        it.settled = true
    }

    override val pillAlpha: Float get() = (1f - scroll.value / 160.u).coerceIn(0f, 1f)
    private var shelfIn = 0f
    private val shelfShow = Spring(0f, 0.45f, 1f) {
        shelfIn = it
        shelf.alpha = it * (1f - scroll.value / 220.u).coerceIn(0f, 1f)
        shelfTitle.translationX = (1f - it) * 24.u * Ui.dir
        shelfNote.translationX = (1f - it) * 40.u * Ui.dir
    }
    private val changeShelf = Runnable { showShelf() }

    init {
        clipChildren = false
        look = wanted()
        backdrop.melt = haze
        backdrop.dim = Os.store[Prefs.wallDim] / 100f * 0.75f
        ground.fill(backdrop)
        fill(ground)
        shelf.fill(Shade(context, 0.45f, 0f, 0.45f))
        shelf.place(shelfTitle, 76, 560 + Ui.below, 1300, 100)
        shelf.place(shelfNote, 78, 668 + Ui.below, 1000, 84)
        fill(shelf)
        place(dock, 45, DOCK_Y + Ui.below, 1830, dockH)
        if (widgetSpecs.isNotEmpty()) {
            widgetSpecs.forEach { spec ->
                val card = WidgetView(context, spec, ground) { openWidget(spec) }
                val spring = Spring(0f, 0.5f, 0.9f) { v ->
                    val s = 1f + 0.045f * v.coerceIn(0f, 1f)
                    card.scaleX = s
                    card.scaleY = s
                }
                card.focusable(spring, onClick = { openWidget(spec) })
                card.contentDescription = spec.title.ifEmpty { spec.kind }
                widgetShelf.addView(card, LinearLayout.LayoutParams(392.ui, 172.ui).apply { rightMargin = 24.ui })
            }
            place(widgetShelf, 45, DOCK_Y + dockH + 24 + Ui.below, 1830, 172)
        }
        fill(grid)
        val clock = Os.store[Prefs.showClock]
        place(pill, if (clock) 1640 else 1760, 56, if (clock) 224 else 104, 60)
        rebuild()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The first time the dock takes shape out of nothing.
        if (!settled && dock.lensed && !Motion.reduced) Spring(0f, 0.9f, 0.68f) { dock.form = it }.also { it.snap(0f) }.to(1f)
        settled = true
        Os.apps.watch(this) { rebuild() }
        rebuild() // The list may have arrived between construction and now.
        Os.store.watch(this) { p ->
            when (p) {
                Prefs.columns -> rebuild()
                Prefs.wallpaper, Prefs.topShelf, Prefs.wallShuffle -> showShelf()
                Prefs.wallBlur, Prefs.wallDim -> Unit // Applied when the page comes back into view.
                Prefs.widgets, Prefs.widgetsOn -> if (stage.isTop(this)) stage.renew()
                Prefs.clock24, Prefs.doNotDisturb -> pill.refresh()
            }
        }
    }

    override fun onDetachedFromWindow() {
        Os.apps.unwatch(this)
        Os.store.unwatch(this)
        removeCallbacks(changeShelf)
        super.onDetachedFromWindow()
    }

    /** Applies the active profile's layout. */
    fun profileChanged() {
        moving = null
        focusId = null
        tiles.forEach { grid.removeView(it) }
        tiles.clear()
        pill.refresh()
        rebuild()
    }

    /** The app list changed while apps were being moved. */
    private var stale = false

    private fun rebuild() {
        // Replacing the tiles now would take the moved app out of the user's hand.
        if (moving != null) {
            stale = true
            return
        }
        // Without tiles the pill holds focus only because nothing else could.
        val hadFocus = tiles.isEmpty() || grid.hasFocus() || (hasWindowFocus() && findFocus() == null && stage.isTop(this))
        val cols = Os.store[Prefs.columns]
        val resized = cols != columns || tileW == 0f
        columns = cols
        val gap = if (columns == 5) 34f else if (columns == 7) 25f else 29f
        tileW = (ROW - (columns - 1) * gap) / columns
        tileH = tileW * 0.6f

        val old = tiles.associateBy { it.app.id }
        val apps = Os.apps.visible()
        val next = apps.map { a ->
            val same = old[a.id]
            if (same != null && same.app === a && !resized) same else make(a)
        }
        // Removing a focused tile would hand focus, and with it focusId, to its neighbours one by one.
        val keep = focusId
        grid.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        tiles.filter { it !in next }.forEach { grid.removeView(it) }
        focusId = keep
        tiles.clear()
        tiles += next
        next.forEach {
            if (it.parent == null) grid.addView(it, LayoutParams(tileW.ui, (tileH + 60).ui))
        }
        // The dock pages over every app; one page of rows below it at least, or none.
        dockMax = if (tiles.isEmpty()) 0 else (tiles.size - 1) / columns
        dockPage = dockPage.coerceIn(0, dockMax)
        grid.descendantFocusability = FOCUS_AFTER_DESCENDANTS
        layoutTiles()
        val target = tiles.firstOrNull { it.app.id == focusId } ?: tiles.firstOrNull()
        if (target != null && (hadFocus || focusId == null)) {
            focusId = target.app.id
            if (stage.isTop(this) && !stage.hasOverlay) target.requestFocus()
            if (!Touch.active) reveal(tiles.indexOf(target))
        }
        // A finger scrolled here itself; only correct it when the list became shorter.
        if (Touch.active && scroll.target > deepest().u) scroll.to(deepest().u)
    }

    private fun make(a: AppEntry): AppTile {
        lateinit var t: AppTile
        t = AppTile(context, a, tileW.u, tileH.u, { if (moving != null) endMove() else open(t) }, { if (moving == null) menu(t) })
        val spring = t.onFocusChangeListener
        t.setOnFocusChangeListener { v, has ->
            spring.onFocusChange(v, has)
            if (has) {
                focusId = a.id
                light(t)
                if (!Touch.active) reveal(tiles.indexOf(t))
                removeCallbacks(changeShelf)
                postDelayed(changeShelf, 260)
            }
        }
        return t
    }

    private fun rowTop(row: Int): Float = Ui.below + if (row == 0) DOCK_Y + (dockH - below - tileH) / 2 else GRID_Y + widgetShift + below + (row - 1) * (tileH + 74)

    /** Where a widget goes when chosen: films to the cinema, pictures to the dream, the rest to their own settings. */
    private fun openWidget(spec: WidgetSpec) {
        when (spec.kind) {
            "continue" -> stage.openCinema()
            "photos" -> stage.openSettings("saver")
            else -> stage.openSettings("widgets")
        }
    }

    private val pitch get() = (ROW - tileW) / (columns - 1)

    /** Where a column sits, in design units — the dock row and every grid row share it. */
    private fun tileX(col: Int): Float = Ui.ox + if (Ui.rtl) 1920 - (LEFT + col * pitch) - tileW else LEFT + col * pitch

    private fun layoutTiles() {
        // The dock shows one page of apps; the grid holds every app that is not on that page,
        // in their order. A swipe or a focus move pages the dock and the grid follows.
        val start = dockPage.coerceIn(0, dockMax) * columns
        val seq = ArrayList<AppTile>(tiles.size)
        where.clear()
        tiles.forEachIndexed { i, t ->
            if (i >= start && i < start + columns) {
                t.docked = Os.store[Prefs.topShelf] == "app"
                where[t] = intArrayOf(i - start, 0)
                if (t !== held) t.moveTo(tileX(i - start).u, rowTop(0).u)
            } else seq.add(t)
        }
        gridSeq = seq
        seq.forEachIndexed { r, t ->
            t.docked = false
            where[t] = intArrayOf(r % columns, 1 + r / columns)
            if (t !== held) t.moveTo(tileX(r % columns).u, rowTop(1 + r / columns).u)
        }
        // Scrolled tiles only receive touches inside the grid's own bounds.
        val last = if (seq.isEmpty()) 0 else 1 + (seq.size - 1) / columns
        val h = maxOf(Ui.height, rowTop(last) + tileH + 80).ui
        if (grid.layoutParams?.height != h) grid.layoutParams = LayoutParams(-1, h)
    }

    /** How far the grid scrolls, in design units. */
    private fun deepest() = (rowTop(if (gridSeq.isEmpty()) 0 else 1 + (gridSeq.size - 1) / columns) + tileH - 960 - Ui.below).coerceAtLeast(0f)

    private fun reveal(index: Int) {
        if (index < 0) return
        val spot = where[tiles.getOrNull(index) ?: return] ?: return
        val want = if (spot[1] == 0) 0f else (rowTop(spot[1]) - 400 - Ui.below / 2).coerceIn(0f, deepest().u)
        if (scroll.target != want.u) scroll.to(want.u)
    }

    private fun showShelf() {
        val app = tiles.firstOrNull { it.app.id == focusId }?.app
        val wall = Art.current()
        val apart = Os.store[Prefs.topShelf] == "app"
        val hero = if (app?.id == Apps.CINEMA && apart) Cinema.hero else null
        when {
            hero != null -> backdrop.show("c:${hero.key}") { hero.art() }
            app == null || app.builtin || !apart -> backdrop.show("w:$wall") { Art.wallpaper(context, wall) }
            else -> backdrop.show("m:${app.id}") { Art.mesh(app.id, app.palette) }
        }
        if (app == null || !apart) {
            shelfShow.to(0f)
            return
        }
        val title = hero?.title ?: app.label
        val note = hero?.note ?: when (app.id) {
            Apps.SETTINGS -> context.getString(R.string.shelf_settings)
            Apps.STORE -> context.getString(R.string.shelf_store)
            Apps.SEARCH -> context.getString(R.string.shelf_search)
            Apps.CINEMA -> context.getString(R.string.shelf_cinema)
            else -> if (app.folder) app.members.joinToString("  ·  ") { it.label } else context.getString(R.string.shelf_open)
        }
        if (shelfTitle.text.toString() != title) {
            shelfShow.snap(0f)
            shelfTitle.text = title
            shelfNote.text = note
        }
        shelfShow.to(1f)
    }

    private fun open(t: AppTile) {
        if (t.app.folder) stage.show(FolderView(context, stage, t.app, t.frame(), t)) else stage.open(t.app, t.frame())
    }

    private fun menu(t: AppTile) {
        val a = t.app
        val r = t.frame()
        val items = ArrayList<Triple<Int, String, () -> Unit>>()
        fun add(icon: Int, name: Int, act: () -> Unit) {
            items += Triple(icon, context.getString(name), act)
        }
        add(R.drawable.ic_arrow_square_out, R.string.open) { open(t) }
        add(R.drawable.ic_arrows_out_cardinal, R.string.move) { beginMove(t) }
        if (a.folder) {
            add(R.drawable.ic_pencil_simple, R.string.rename) {
                stage.push(TextPage(stage, context.getString(R.string.folder_name), a.label) { Os.apps.rename(a.id, it) })
            }
            add(R.drawable.ic_folder_open, R.string.ungroup) {
                focusId = a.members.first().id
                Os.apps.dissolve(a.id)
            }
        } else add(R.drawable.ic_folder_simple_fill, R.string.to_folder) { folderMenu(t, r) }
        if (a.id != Apps.SETTINGS && !a.folder) add(R.drawable.ic_eye_slash, R.string.hide) {
            val i = tiles.indexOf(t)
            focusId = tiles.getOrNull(if (i > 0) i - 1 else 1)?.app?.id
            Os.apps.setHidden(a.id, true)
        }
        a.packageName?.let { pkg ->
            add(R.drawable.ic_info, R.string.app_info) { careful { Os.apps.openInfo(context, pkg) } }
            add(R.drawable.ic_trash, R.string.uninstall) { careful { Os.apps.uninstall(context, pkg) } }
        }
        stage.show(ContextMenu(context, stage.scene, r, items))
    }

    /** Which folder the app goes into. */
    private fun folderMenu(t: AppTile, r: RectF) {
        val a = t.app
        val items = ArrayList<Triple<Int, String, () -> Unit>>()
        items += Triple(R.drawable.ic_folder_simple_plus, context.getString(R.string.new_folder)) {
            Os.apps.newFolder(context.getString(R.string.folder), a.id)
            focusId = Os.apps.folders().last().id
            focusFirst()
        }
        Os.apps.folders().filter { it.apps.size < FolderView.MAX }.take(6).forEach { f ->
            items += Triple(R.drawable.ic_folder_simple_fill, f.name) {
                focusId = f.id
                Os.apps.addToFolder(f.id, a.id)
                focusFirst()
            }
        }
        stage.show(ContextMenu(context, stage.scene, r, items))
    }

    private fun beginMove(t: AppTile) {
        // Reordering works in the plain list order, so the dock comes home to its first page.
        if (dockPage != 0 || dockShift != 0f) {
            dockPage = 0
            dockShift = 0f
            layoutTiles()
        }
        moving = t
        t.moving = true
        t.requestFocus()
        stage.toast(context.getString(if (Touch.active) R.string.move_hint_touch else R.string.move_hint))
    }

    private fun endMove() {
        moving?.moving = false
        moving = null
        Os.apps.saveOrder(tiles.map { it.app.id })
        if (stale) {
            stale = false
            rebuild()
        }
    }

    // Touch --------------------------------------------------------------------------------------

    private val pan = Drag(context, true, { by -> scroll.snap(Drag.pull(scroll.value, by, deepest().u)) }) { v ->
        val rest = (scroll.value + v * 0.22f).coerceIn(0f, deepest().u)
        // Between the Top Shelf and the grid there is no good place to stop.
        scroll.fling(if (rest < 130.u) 0f else rest, v)
    }

    /** The dock pages sideways under a finger: the shift collects here and snaps whole pages. */
    private val dockPan = Drag(context, false, { by -> dockShift += by }) { v -> snapDock(v) }

    private fun snapDock(v: Float) {
        val shift = dockShift
        dockShift = 0f
        val pageW = columns * pitch * Ui.scale
        val pages = Math.round((shift + v * 0.18f) * Ui.dir / pageW)
        if (pages == 0 || dockMax == 0) return
        val was = dockPage
        dockPage = (dockPage + pages).coerceIn(0, dockMax)
        if (dockPage != was) {
            layoutTiles()
            Os.sounds.move()
        }
    }

    /** The tile under the finger while apps are being moved, and where the finger holds it. */
    private var held: AppTile? = null
    private var gripX = 0f
    private var gripY = 0f

    private fun grab(e: MotionEvent) {
        val y = e.y + scroll.value
        held = tiles.firstOrNull { e.x >= it.translationX && e.x < it.translationX + tileW.u && y >= it.translationY && y < it.translationY + tileH.u } ?: return
        gripX = e.x - held!!.translationX
        gripY = y - held!!.translationY
    }

    /** Carries the held tile and makes room for it where it hovers. */
    private fun carry(e: MotionEvent) {
        val t = held ?: return
        if (moving !== t) {
            moving?.moving = false
            moving = t
            t.moving = true
        }
        val x = e.x - gripX
        val y = e.y + scroll.value - gripY
        t.hold(x, y)
        val left = x / Ui.scale - Ui.ox
        val col = (((if (Ui.rtl) 1920 - left - tileW else left) - LEFT) / pitch).roundToInt().coerceIn(0, columns - 1)
        val row = (0..(tiles.size - 1) / columns).minByOrNull { abs(rowTop(it) - y / Ui.scale) } ?: 0
        val to = (row * columns + col).coerceAtMost(tiles.size - 1)
        val from = tiles.indexOf(t)
        if (to == from || from < 0) return
        tiles.add(to, tiles.removeAt(from))
        focusId = t.app.id
        layoutTiles()
        if (to / columns != from / columns) reveal(to)
    }

    private fun drop() {
        if (held == null) return
        held = null
        layoutTiles()
    }

    private val move = Drag(context, true, {}, {})
    private val moveAcross = Drag(context, false, {}, {})

    /** True once the gesture is a drag and no longer belongs to the tile it started on. */
    private fun drag(e: MotionEvent): Boolean {
        if (stage.hasOverlay) return false // The finger that opened the menu may still move.
        val down = e.actionMasked == MotionEvent.ACTION_DOWN
        if (down && moving != null) grab(e)
        // Above the grid the dock answers a sideways finger with a page of apps.
        if (moving == null && e.y < (GRID_Y - 20).u) {
            if (dockPan.feed(e)) return true
        }
        if (down && abs(scroll.value - scroll.target) > 12.u) {
            // A finger on a moving grid stops it and does not open what happens to be under it.
            scroll.snap(scroll.value.coerceIn(0f, deepest().u))
            pan.feed(e)
            return true
        }
        if (moving == null || held == null) return pan.feed(e)
        val on = move.feed(e) or moveAcross.feed(e)
        if (on && e.actionMasked == MotionEvent.ACTION_MOVE) carry(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) drop()
        return on
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = drag(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dragged = drag(e)
        if (!dragged && moving != null && e.actionMasked == MotionEvent.ACTION_UP) endMove()
        return true
    }

    /** A child does not remove apps. */
    private fun careful(act: () -> Unit) = if (Os.profiles.current.child) stage.asOwner(act) else act()

    override fun focusFirst() {
        (tiles.firstOrNull { it.app.id == focusId } ?: tiles.firstOrNull())?.requestFocus()
    }

    override fun shown() {
        pill.refresh()
        showShelf()
    }

    /** Home button while already here: back to the top left, like tvOS. */
    fun toTop() {
        if (moving != null) endMove()
        if (dockPage != 0 || dockShift != 0f) {
            dockPage = 0
            dockShift = 0f
            layoutTiles()
        }
        focusId = tiles.firstOrNull()?.app?.id
        focusFirst()
        if (scroll.target != 0f) scroll.to(0f)
    }

    override fun back(): Boolean {
        if (moving != null) endMove()
        else {
            val fi = tiles.indexOfFirst { it.app.id == focusId }
            if ((fi >= 0 && where[tiles[fi]]?.get(1) != 0) || dockPage != 0 || pill.hasFocus() || scroll.target > 0f) toTop()
        }
        return true // The launcher is the bottom of the stack.
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val dx = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -Ui.dir
            KeyEvent.KEYCODE_DPAD_RIGHT -> Ui.dir
            else -> 0
        }
        val dy = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> 0
        }
        if (dx == 0 && dy == 0) return super.dispatchKeyEvent(e)
        if (e.action != KeyEvent.ACTION_DOWN) return true
        if (pill.hasFocus()) {
            if (dy > 0) focusFirst()
            return true
        }
        val i = tiles.indexOfFirst { it.isFocused }
        val here = if (i >= 0) where[tiles[i]] else null
        if (i < 0 || here == null) {
            focusFirst()
            return true
        }
        val col = here[0] + dx
        val row = here[1] + dy
        if (row < 0) {
            if (moving == null) pill.requestFocus()
            return true
        }
        // The arrows walk the visual grid — the dock is its first row, whatever page it is on.
        val target = tiles.firstOrNull { where[it]?.get(0) == col && where[it]?.get(1) == row }
        if (target == null) {
            // Nothing there: the interface gives a little and springs back.
            if (e.repeatCount > 0 || Motion.reduced) return true
            if (dy > 0) scroll.push(620.u * Motion.stretch) else {
                tiles[i].jelly?.bump(dx * Ui.dir, 0)
                if (here[1] == 0) gel.bump(dx * Ui.dir, 0)
            }
            return true
        }
        if (moving != null) {
            val carried = moving
            tiles.add(tiles.indexOf(target), tiles.removeAt(i))
            layoutTiles()
            reveal(tiles.indexOf(carried))
            Os.sounds.move()
        } else {
            target.requestFocus()
            target.arrive(dx * Ui.dir)
            if (dx != 0 && here[1] == 0) gel.kick(dx, 0)
        }
        return true
    }

    override fun focusables(): List<View> = tiles

    companion object {
        const val DOCK_Y = 790f
        const val DOCK_H = 211f
        const val GRID_Y = 1060f

        /** Icons run from [LEFT] over [ROW], as on tvOS. */
        const val LEFT = 74f
        const val ROW = 1772f
    }
}
