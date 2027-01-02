package tv.gen.os.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import tv.gen.os.R
import tv.gen.os.cinema.Episode
import tv.gen.os.cinema.Images
import tv.gen.os.cinema.Title
import tv.gen.os.core.Motion
import tv.gen.os.core.Ramp
import tv.gen.os.core.Spring
import tv.gen.os.core.Ui
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.glass.Liquid
import tv.gen.os.ui.Shade
import kotlin.math.roundToInt

/** A near-black stage with a restrained Gen-coloured light, like the phone reference screens. */
class MobileBackdrop(ctx: Context) : View(ctx) {
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val echo = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        base.shader = Ramp(0xff050506.toInt(), 0xff111317.toInt(), 0xff050506.toInt())
            .between(0f, 0f, w * 0.7f, h.toFloat())
        light.shader = RadialGradient(w * 0.15f, h * 0.04f, w * 0.95f,
            0x2838c8dc.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        echo.shader = RadialGradient(w * 0.92f, h * 0.88f, w * 0.82f,
            0x207565b8.toInt(), 0x00000000, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), base)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), light)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), echo)
    }
}

fun Int.dp(ctx: Context): Int = (this * ctx.resources.displayMetrics.density).roundToInt()

/** The same shared spring clock as the TV, tuned for a finger rather than a remote. */
@SuppressLint("ClickableViewAccessibility") // False lets View perform click, long-press and accessibility actions.
fun View.mobileTouchFeedback() {
    if (Motion.reduced) return
    post { pivotX = width / 2f; pivotY = height / 2f }
    val press = Spring(0f, 0.18f, 0.68f) { value ->
        val f = value.coerceIn(0f, 1.15f)
        scaleX = 1f - 0.035f * f
        scaleY = 1f - 0.035f * f
    }
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> press.to(1f)
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> press.to(0f)
        }
        false
    }
}

fun Context.mobileText(text: String, size: Float = 18f, bold: Boolean = false, dim: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(if (dim) 0xffa7a7ad.toInt() else -1)
        typeface = Ui.face(context, if (bold) 700 else 500)
        includeFontPadding = false
    }

/** The TV's page transition, on a finger: a spring slide with a fade. [dir] is +1 entering deeper,
 * -1 coming back, 0 switching tabs — the way iOS carries you along the path you took. */
fun View.pageEnter(dir: Int = 0) {
    alpha = 0f
    translationX = 44.dp(context).toFloat() * dir * Ui.dir
    Spring(0f, if (dir == 0) 0.5f else 0.42f, 0.92f) {
        val t = it.coerceIn(0f, 1f)
        alpha = t
        translationX = (1 - t) * 44.dp(context) * dir * Ui.dir
    }.to(1f)
}

/** A compact round glass control, the way iOS floats a back chevron over its pages. */
fun mobileBackButton(ctx: Context, scene: GlassScene, onClick: () -> Unit): FrameLayout {
    val circle = GlassPanel(ctx, scene, 23.dp(ctx) / Ui.scale).apply {
        tint = 0x3d111114.toInt()
        blur = 10.dp(ctx).toFloat()
        depth = 16.dp(ctx).toFloat()
        refraction = 24.dp(ctx).toFloat()
        rim = 0.8f
        layoutParams = LinearLayout.LayoutParams(46.dp(ctx), 46.dp(ctx)).apply { topMargin = 2.dp(ctx); bottomMargin = 4.dp(ctx) }
    }
    circle.isClickable = true
    circle.isFocusable = true
    circle.contentDescription = ctx.getString(R.string.button_back)
    circle.setOnClickListener { onClick() }
    circle.addView(ctx.mobileIcon(R.drawable.ic_caret_left, 22))
    (circle.getChildAt(0) as View).let { arrow ->
        arrow.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
    }
    circle.mobileTouchFeedback()
    circle.popIn(0.82f)
    return circle
}

/** What a long press offers, floating on glass the way the reference menus do. */
fun mobileContextMenu(
    ctx: Context,
    scene: GlassScene,
    items: List<Pair<String, Int>>,
    pick: (Int) -> Unit,
) {
    val display = ctx.resources.displayMetrics
    val scrim = View(ctx).apply { setBackgroundColor(0x66000000) }
    scrim.isClickable = true
    val panel = GlassPanel(ctx, scene, 22.dp(ctx) / Ui.scale).apply {
        tint = 0x8a111114.toInt()
        blur = 16.dp(ctx).toFloat()
        depth = 26.dp(ctx).toFloat()
        refraction = 34.dp(ctx).toFloat()
        rim = 0.85f
        floats = false
    }
    var close: () -> Unit = {}
    val sheet = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    items.forEachIndexed { index, (label, icon) ->
        if (index > 0) sheet.addView(View(ctx).apply { setBackgroundColor(0x1fffffff) }, LinearLayout.LayoutParams(-1, 1))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18.dp(ctx), 15.dp(ctx), 18.dp(ctx), 15.dp(ctx))
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { close(); pick(index) }
        }
        row.addView(ctx.mobileIcon(icon, 20, 0xffe8e8ee.toInt()))
        row.addView(ctx.mobileText(label, 16f).apply { setPadding(12.dp(ctx), 0, 0, 0) })
        row.mobileTouchFeedback()
        sheet.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    panel.addView(sheet, FrameLayout.LayoutParams(-1, -2))
    close = {
        panel.isEnabled = false
        scrim.isEnabled = false
        Spring(panel.alpha, 0.2f, 1f) { t ->
            panel.alpha = t.coerceIn(0f, 1f)
            panel.scaleX = 0.9f + 0.1f * t
            panel.scaleY = panel.scaleX
            scrim.alpha = t
        }.to(0f) {
            (panel.parent as? ViewGroup)?.removeView(panel)
            (scrim.parent as? ViewGroup)?.removeView(scrim)
        }
        close = {}
    }
    scrim.setOnClickListener { close() }
    val overlay = ctx as? Activity ?: return
    val root = overlay.window.decorView as ViewGroup
    root.addView(scrim, ViewGroup.LayoutParams(-1, -1))
    val wide = (display.widthPixels * 0.72f).toInt()
    root.addView(panel, ViewGroup.LayoutParams(wide, ViewGroup.LayoutParams.WRAP_CONTENT))
    panel.post {
        panel.x = (display.widthPixels - panel.width) / 2f
        panel.y = (display.heightPixels - panel.height) / 2.4f
        panel.alpha = 0f
        Spring(0f, 0.3f, 0.9f) { t ->
            panel.alpha = t.coerceIn(0f, 1f)
            panel.scaleX = 0.84f + 0.16f * t.coerceIn(0f, 1f)
            panel.scaleY = panel.scaleX
            scrim.alpha = t
        }.to(1f)
    }
}


/** A small pop for things that appear or get chosen, the way the TV tiles answer focus. */
fun View.popIn(from: Float = 0.86f) {
    scaleX = from
    scaleY = from
    Spring(from, 0.6f, 0.9f) { value ->
        val f = value.coerceIn(0f, 1.08f)
        scaleX = from + (1f - from) * f
        scaleY = scaleX
    }.to(1f)
}

fun Context.mobileIcon(resource: Int, size: Int = 24, color: Int = 0xffffffff.toInt()): ImageView {
    val ctx = this
    return ImageView(ctx).apply {
        setImageResource(resource)
        setColorFilter(color)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        layoutParams = LinearLayout.LayoutParams(size.dp(ctx), size.dp(ctx))
        contentDescription = null
    }
}

private fun mobileShape(color: Int, radius: Int = 22, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
    cornerRadius = radius.toFloat()
    setColor(color)
    if (stroke != 0) setStroke(1, stroke)
}

fun Context.mobileArtwork(url: String, width: Int, changed: () -> Unit): ImageView =
    ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(0xff202226.toInt())
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { Images.cancel(v) }
        })
        if (url.isNotEmpty()) Images.into(url, width, this) { picture ->
            setImageBitmap(picture)
            changed()
        }
    }

/** A rounded, touch-friendly action using the same Glass engine as the TV launcher. */
fun mobileButton(
    ctx: Context,
    text: String,
    icon: Int? = null,
    primary: Boolean = false,
    wide: Boolean = true,
    scene: GlassScene? = null,
    onClick: () -> Unit,
): FrameLayout {
    val panel: FrameLayout = if (scene == null) FrameLayout(ctx).apply {
        background = mobileShape(if (primary) 0xfff2f2f4.toInt() else 0x26ffffff, 26, if (primary) 0 else 0x20ffffff)
    } else GlassPanel(ctx, scene, 26.dp(ctx) / Ui.scale).apply {
        tint = if (primary) 0xfff2f2f4.toInt() else 0x26111114.toInt()
        blur = 8.dp(ctx).toFloat()
        depth = 18.dp(ctx).toFloat()
        refraction = 28.dp(ctx).toFloat()
        lit = if (primary) 1f else 0f
        rim = 0.8f
    }
    panel.isClickable = true
    panel.isFocusable = true
    panel.contentDescription = text
    panel.setOnClickListener { onClick() }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(18.dp(ctx), 10.dp(ctx), 18.dp(ctx), 10.dp(ctx))
    }
    icon?.let { row.addView(ctx.mobileIcon(it, 21, if (primary) 0xff111114.toInt() else 0xffffffff.toInt())) }
    row.addView(ctx.mobileText(text, 16f, true).apply {
        gravity = Gravity.CENTER
        setTextColor(if (primary) 0xff111114.toInt() else -1)
    })
    panel.addView(row, FrameLayout.LayoutParams(-1, -1))
    panel.layoutParams = LinearLayout.LayoutParams(if (wide) -1 else -2, 52.dp(ctx)).apply { topMargin = 10.dp(ctx) }
    panel.mobileTouchFeedback()
    return panel
}

fun mobileCard(ctx: Context, title: String, body: String = "", scene: GlassScene? = null): FrameLayout {
    val card: FrameLayout = if (scene == null) FrameLayout(ctx).apply {
        background = mobileShape(0x24ffffff, 24, 0x18ffffff)
    } else GlassPanel(ctx, scene, 24.dp(ctx) / Ui.scale).apply {
        tint = 0x24111114.toInt()
        blur = 10.dp(ctx).toFloat()
        depth = 20.dp(ctx).toFloat()
        refraction = 30.dp(ctx).toFloat()
        rim = 0.65f
    }
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20.dp(ctx), 18.dp(ctx), 20.dp(ctx), 18.dp(ctx))
    }
    box.addView(ctx.mobileText(title, 20f, true))
    if (body.isNotEmpty()) box.addView(ctx.mobileText(body, 15f, dim = true).apply {
        setPadding(0, 8.dp(ctx), 0, 0)
        maxLines = 5
        ellipsize = TextUtils.TruncateAt.END
    })
    card.addView(box, FrameLayout.LayoutParams(-1, -2))
    return card
}

fun mobileInput(ctx: Context, hint: String, value: String = "", secret: Boolean = false): EditText =
    EditText(ctx).apply {
        this.hint = hint
        contentDescription = hint
        setText(value)
        setTextColor(-1)
        setHintTextColor(0xff8e8e96.toInt())
        textSize = 17f
        setPadding(18.dp(ctx), 14.dp(ctx), 18.dp(ctx), 14.dp(ctx))
        background = mobileShape(0x26ffffff, 18, 0x38ffffff)
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp(ctx) }
    }

/** A poster with a large rank, a readable title and an optional Continue Watching indicator. */
class MobilePoster(
    ctx: Context,
    private val title: Title,
    rank: Int = 0,
    part: Float = 0f,
    changed: () -> Unit,
    open: () -> Unit,
    menu: (() -> Unit)? = null,
) : FrameLayout(ctx) {
    init {
        background = mobileShape(0xff24272d.toInt(), 18, 0x24ffffff)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        isClickable = true
        isFocusable = true
        contentDescription = title.name
        setOnClickListener { open() }
        if (menu != null) {
            isLongClickable = true
            setOnLongClickListener { menu(); true }
        }

        addView(ctx.mobileArtwork(title.poster, 360, changed), FrameLayout.LayoutParams(-1, -1))
        addView(Shade(ctx, 0f, 0f, 0.9f), FrameLayout.LayoutParams(-1, -1))
        if (rank > 0) addView(ctx.mobileText(rank.toString(), 31f, true).apply {
            setPadding(12.dp(ctx), 8.dp(ctx), 0, 0)
            setShadowLayer(8f, 1f, 2f, 0xaa000000.toInt())
        }, FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.TOP or Gravity.START })
        addView(ctx.mobileText(title.name, 13f, true).apply {
            setPadding(11.dp(ctx), 30.dp(ctx), 11.dp(ctx), 12.dp(ctx))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(8f, 1f, 2f, 0xcc000000.toInt())
        }, FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.BOTTOM })
        if (part > 0f) addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = (part.coerceIn(0f, 1f) * 1000).toInt()
            progressDrawable = mobileShape(0xffffffff.toInt(), 2)
        }, FrameLayout.LayoutParams(-1, 4.dp(ctx)).apply {
            gravity = Gravity.BOTTOM
            leftMargin = 10.dp(ctx)
            rightMargin = 10.dp(ctx)
            bottomMargin = 5.dp(ctx)
        })
    }
}

fun mobilePosterRow(
    ctx: Context,
    titles: List<Title>,
    changed: () -> Unit,
    open: (Title) -> Unit,
    ranked: Boolean = false,
    parts: Map<String, Float> = emptyMap(),
    menu: ((Title) -> Unit)? = null,
): HorizontalScrollView {
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(0, 4.dp(ctx), 0, 0)
    }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    // A shelf is a preview, not another copy of the whole catalog. Library and Search open the rest.
    titles.take(12).forEachIndexed { index, title ->
        val poster = MobilePoster(ctx, title, if (ranked) index + 1 else 0, parts[title.id] ?: 0f, changed, { open(title) },
            menu?.let { m -> { m(title) } })
        row.addView(poster, LinearLayout.LayoutParams(132.dp(ctx), 190.dp(ctx)).apply { rightMargin = 12.dp(ctx) })
    }
    strip.addView(row, FrameLayout.LayoutParams(-2, -2))
    return strip
}

fun mobileListItem(
    ctx: Context,
    picture: String,
    title: String,
    subtitle: String,
    changed: () -> Unit,
    open: () -> Unit,
    menu: (() -> Unit)? = null,
): FrameLayout {
    val root = FrameLayout(ctx).apply {
        background = mobileShape(0x1cffffff, 18)
        isClickable = true
        isFocusable = true
        contentDescription = title
        setOnClickListener { open() }
        if (menu != null) {
            isLongClickable = true
            setOnLongClickListener { menu(); true }
        }
    }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(10.dp(ctx), 10.dp(ctx), 14.dp(ctx), 10.dp(ctx))
    }
    row.addView(ctx.mobileArtwork(picture, 180, changed), LinearLayout.LayoutParams(68.dp(ctx), 88.dp(ctx)))
    val texts = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(14.dp(ctx), 0, 0, 0)
    }
    texts.addView(ctx.mobileText(title, 17f, true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    })
    if (subtitle.isNotEmpty()) texts.addView(ctx.mobileText(subtitle, 13f, dim = true).apply {
        setPadding(0, 5.dp(ctx), 0, 0)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    })
    row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    row.addView(ctx.mobileText("›", 28f, dim = true))
    root.addView(row, FrameLayout.LayoutParams(-1, -2))
    root.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp(ctx) }
    return root
}

fun mobileTitleItem(ctx: Context, title: Title, changed: () -> Unit, open: () -> Unit, menu: (() -> Unit)? = null): FrameLayout =
    mobileListItem(ctx, title.poster, title.name, title.facts.ifEmpty { title.type }, changed, open, menu)

fun mobileEpisodeItem(ctx: Context, episode: Episode, changed: () -> Unit, open: () -> Unit, menu: (() -> Unit)? = null): FrameLayout =
    mobileListItem(ctx, episode.picture, episode.name, ctx.getString(R.string.episode_short, episode.season, episode.number), changed, open, menu)

/** Full-width artwork with the title, metadata and a white Play action. */
fun mobileHero(
    ctx: Context,
    title: Title,
    changed: () -> Unit,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    showInfo: Boolean = true,
    scene: GlassScene? = null,
): FrameLayout {
    val root = FrameLayout(ctx).apply {
        background = mobileShape(0xff17191d.toInt(), 26)
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
        isClickable = true
        contentDescription = title.name
        setOnClickListener { onOpen() }
    }
    root.addView(ctx.mobileArtwork(title.background.ifEmpty { title.poster }, 1000, changed), FrameLayout.LayoutParams(-1, -1))
    root.addView(Shade(ctx, 0f, 0f, 0.98f), FrameLayout.LayoutParams(-1, -1))
    val content = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20.dp(ctx), 18.dp(ctx), 20.dp(ctx), 20.dp(ctx))
    }
    content.addView(ctx.mobileText(title.name, 32f, true).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(10f, 1f, 2f, 0xaa000000.toInt())
    })
    if (title.facts.isNotEmpty()) content.addView(ctx.mobileText(title.facts, 14f, dim = true).apply {
        setPadding(0, 7.dp(ctx), 0, 0)
        maxLines = 2
    })
    if (title.description.isNotEmpty()) content.addView(ctx.mobileText(title.description, 14f, dim = true).apply {
        setPadding(0, 8.dp(ctx), 0, 0)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    })
    val actions = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 14.dp(ctx), 0, 0)
    }
    actions.addView(mobileButton(ctx, ctx.getString(R.string.phone_play), R.drawable.ic_play_fill, primary = true, wide = false, scene = scene, onClick = onPlay))
    if (showInfo) actions.addView(mobileButton(ctx, ctx.getString(R.string.info), R.drawable.ic_info, wide = false, scene = scene, onClick = onOpen))
    content.addView(actions)
    root.addView(content, FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.BOTTOM })
    return root
}

/** The reference dock: a floating pill of tabs and a detached round Search, molten into one liquid. */
fun mobileTabBar(
    ctx: Context,
    scene: GlassScene,
    tabs: List<Pair<String, Int>>,
    selected: Int,
    onSelect: (Int) -> Unit,
): FrameLayout {
    val root = FrameLayout(ctx)
    val liquid = Liquid(ctx, scene)
    liquid.melt = 6.dp(ctx).toFloat()
    root.addView(liquid, FrameLayout.LayoutParams(-1, -1))
    val ink = 0xff0a84ff.toInt() // the system blue the reference app marks the chosen tab with
    val bar = GlassPanel(ctx, scene, 31.dp(ctx) / Ui.scale).apply {
        tint = 0x65111114.toInt()
        blur = 14.dp(ctx).toFloat()
        depth = 26.dp(ctx).toFloat()
        refraction = 38.dp(ctx).toFloat()
        floats = false
    }
    liquid.add(bar)
    val main = tabs.dropLast(1)
    // Each tab's slot is decided up front, from the screen the pill will float on (the pill
    // keeps 12dp on the left and 88dp for the search lens on the right): the pill's width
    // shared evenly, at least a readable slot per tab so a narrow phone scrolls instead of
    // squeezing labels into truncations. Explicit widths, never weights — inside a scroll
    // view a weighted row is wrap-measured and squeezes every tab to its icon, the crowded
    // corner this replaces. Rotation rebuilds the activity, and with it these numbers.
    val pillWidth = ctx.resources.displayMetrics.widthPixels - 100.dp(ctx)
    val slotWidth = maxOf(pillWidth / main.size, 76.dp(ctx))
    val rowWidth = slotWidth * main.size
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(6.dp(ctx), 4.dp(ctx), 6.dp(ctx), 4.dp(ctx))
    }
    main.forEachIndexed { index, (label, icon) ->
        val picked = index == selected
        val selectedInk = if (picked) ink else 0xffc7c7cd.toInt()
        val item = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = label
            background = mobileShape(if (picked) 0x2bffffff else 0x00000000, 18)
            setOnClickListener { onSelect(index) }
        }
        item.mobileTouchFeedback()
        item.addView(ctx.mobileIcon(icon, 22, selectedInk))
        item.addView(ctx.mobileText(label, 11f, picked).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(selectedInk)
        })
        row.addView(item, LinearLayout.LayoutParams(slotWidth, -1))
    }
    // The dock swipes: when the tabs do not fit, the pill scrolls them and the chosen one
    // glides to the middle. When they fit, the strip spreads exactly as it always did.
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
    }
    strip.addView(row, FrameLayout.LayoutParams(rowWidth, -1))
    bar.addView(strip, FrameLayout.LayoutParams(-1, -1))
    // The chosen tab glides to the middle once, when the strip first knows its size.
    var centered = false
    strip.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        if (v.width == 0 || centered || selected >= main.size) return@addOnLayoutChangeListener
        centered = true
        val pick = row.getChildAt(selected) as? View
        pick?.let { strip.smoothScrollTo((it.left + it.width / 2 - strip.width / 2).coerceAtLeast(0), 0) }
    }
    root.addView(bar, FrameLayout.LayoutParams(-1, 64.dp(ctx)).apply {
        leftMargin = 12.dp(ctx)
        rightMargin = 88.dp(ctx)
        bottomMargin = 12.dp(ctx)
        gravity = Gravity.BOTTOM
    })
    // Search stands apart, a round lens beside the pill, the way the reference docks draw it.
    val searchLabel = tabs.last()
    val searchPicked = selected == tabs.lastIndex
    val circle = GlassPanel(ctx, scene, 31.dp(ctx) / Ui.scale).apply {
        tint = if (searchPicked) 0x7a111114.toInt() else 0x65111114.toInt()
        blur = 14.dp(ctx).toFloat()
        depth = 26.dp(ctx).toFloat()
        refraction = 38.dp(ctx).toFloat()
        floats = false
    }
    liquid.add(circle)
    circle.isClickable = true
    circle.isFocusable = true
    circle.contentDescription = searchLabel.first
    circle.setOnClickListener { onSelect(tabs.lastIndex) }
    val lens = ctx.mobileIcon(searchLabel.second, 24, if (searchPicked) ink else 0xffffffff.toInt())
    circle.addView(lens, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    circle.mobileTouchFeedback()
    root.addView(circle, FrameLayout.LayoutParams(64.dp(ctx), 64.dp(ctx)).apply {
        rightMargin = 12.dp(ctx)
        bottomMargin = 12.dp(ctx)
        gravity = Gravity.BOTTOM or Gravity.END
    })
    // The chosen tab answers the way the TV answers a focus move: a small spring pop.
    ((if (searchPicked) circle else row.getChildAt(selected)) as? View)?.also { picked -> picked.post { picked.popIn(0.9f) } }
    return root
}

/** One line of the ranked list the reference app shows: poster, big number, title, kind. */
class MobileTopRow(
    ctx: Context,
    title: Title,
    rank: Int,
    changed: () -> Unit,
    open: () -> Unit,
) : LinearLayout(ctx) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = title.name
        setOnClickListener { open() }
        setPadding(2.dp(ctx), 7.dp(ctx), 2.dp(ctx), 7.dp(ctx))
        addView(ctx.mobileArtwork(title.poster, 220, changed), LinearLayout.LayoutParams(62.dp(ctx), 88.dp(ctx)).apply {
            rightMargin = 12.dp(ctx)
        })
        addView(ctx.mobileText(rank.toString(), 24f, true).apply {
            setTextColor(0x99ffffff.toInt())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(30.dp(ctx), -2).apply { rightMargin = 10.dp(ctx) })
        val texts = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        texts.addView(ctx.mobileText(title.name, 16f, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (title.facts.isNotEmpty()) texts.addView(ctx.mobileText(title.facts, 12f, dim = true).apply {
            setPadding(0, 4.dp(ctx), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    }
}

/** The ranked list, with the hairline separators the reference draws between its lines. */
fun mobileTop10List(
    ctx: Context,
    titles: List<Title>,
    changed: () -> Unit,
    open: (Title) -> Unit,
): LinearLayout {
    val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
    }
    titles.take(10).forEachIndexed { index, title ->
        box.addView(MobileTopRow(ctx, title, index + 1, changed) { open(title) })
        box.addView(View(ctx).apply { setBackgroundColor(0x14ffffff) }, LinearLayout.LayoutParams(-1, 1))
    }
    return box
}

/** The wide rank card of the reference home: artwork with its big number worn on the corner. */
class MobileRankCard(
    ctx: Context,
    title: Title,
    rank: Int,
    part: Float,
    changed: () -> Unit,
    open: () -> Unit,
    menu: (() -> Unit)? = null,
) : LinearLayout(ctx) {
    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = title.name
        setOnClickListener { open() }
        val art = FrameLayout(ctx).apply {
            background = mobileShape(0xff24272d.toInt(), 16, 0x24ffffff)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            clipChildren = false
        }
        if (menu != null) {
            art.isLongClickable = true
            art.setOnLongClickListener { menu(); true }
            art.mobileTouchFeedback()
        }
        art.addView(ctx.mobileArtwork(title.background.ifEmpty { title.poster }, 420, changed), FrameLayout.LayoutParams(-1, -1))
        art.addView(Shade(ctx, 0f, 0f, 0.85f), FrameLayout.LayoutParams(-1, -1))
        art.addView(ctx.mobileText(rank.toString(), 30f, true).apply {
            setShadowLayer(9f, 1f, 2f, 0xcc000000.toInt())
        }, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            leftMargin = 10.dp(ctx)
            bottomMargin = 6.dp(ctx)
        })
        if (part > 0f) art.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = (part.coerceIn(0f, 1f) * 1000).toInt()
            progressDrawable = mobileShape(0xffffffff.toInt(), 2)
        }, FrameLayout.LayoutParams(-1, 4.dp(ctx)).apply {
            gravity = Gravity.BOTTOM
            leftMargin = 10.dp(ctx)
            rightMargin = 10.dp(ctx)
            bottomMargin = 5.dp(ctx)
        })
        addView(art, LinearLayout.LayoutParams(168.dp(ctx), 102.dp(ctx)))
        addView(ctx.mobileText(title.name, 12f, true).apply {
            setPadding(2.dp(ctx), 7.dp(ctx), 6.dp(ctx), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(168.dp(ctx), -2))
    }
}

/** The wide ranked strip: Continue Watching and Top Chart wear this shape on the reference home. */
fun mobileRankRow(
    ctx: Context,
    titles: List<Title>,
    parts: Map<String, Float> = emptyMap(),
    changed: () -> Unit,
    open: (Title) -> Unit,
    menu: ((Title) -> Unit)? = null,
): HorizontalScrollView {
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        clipChildren = false
    }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    titles.take(12).forEachIndexed { index, title ->
        val card = MobileRankCard(ctx, title, index + 1, parts[title.id] ?: 0f, changed, { open(title) },
            menu?.let { m -> { m(title) } })
        row.addView(card, LinearLayout.LayoutParams(168.dp(ctx), -2).apply { rightMargin = 12.dp(ctx) })
        card.popIn(0.94f)
    }
    strip.addView(row, FrameLayout.LayoutParams(-2, -2))
    return strip
}

/** A source of films, the way the reference app shows its channels: artwork with a nameplate. */
class MobileChannelCard(
    ctx: Context,
    name: String,
    art: String,
    changed: () -> Unit,
    open: () -> Unit,
) : LinearLayout(ctx) {
    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = name
        setOnClickListener { open() }
        val tile = FrameLayout(ctx).apply {
            background = mobileShape(0xff1d2026.toInt(), 16, 0x24ffffff)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        if (art.isNotEmpty()) tile.addView(ctx.mobileArtwork(art, 420, changed), FrameLayout.LayoutParams(-1, -1))
        else tile.addView(View(ctx).apply {
            background = android.graphics.drawable.PaintDrawable().apply {
                paint.shader = Ramp(0xff2a3f63.toInt(), 0xff16324a.toInt(), 0xff0d1a26.toInt()).between(0f, 0f, 420f, 260f)
            }
        }, FrameLayout.LayoutParams(-1, -1))
        tile.addView(Shade(ctx, 0f, 0f, 0.8f), FrameLayout.LayoutParams(-1, -1))
        tile.addView(ctx.mobileText(name, 13f, true).apply {
            setShadowLayer(8f, 1f, 2f, 0xaa000000.toInt())
            gravity = Gravity.BOTTOM or Gravity.START
            setPadding(12.dp(ctx), 0, 12.dp(ctx), 10.dp(ctx))
        }, FrameLayout.LayoutParams(-1, -1))
        addView(tile, LinearLayout.LayoutParams(150.dp(ctx), 96.dp(ctx)))
    }
}

fun mobileChannelRow(
    ctx: Context,
    channels: List<Triple<String, String, () -> Unit>>,
    changed: () -> Unit,
): HorizontalScrollView {
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        clipChildren = false
    }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    channels.forEach { (name, art, open) ->
        val card = MobileChannelCard(ctx, name, art, changed, open)
        row.addView(card, LinearLayout.LayoutParams(150.dp(ctx), -2).apply { rightMargin = 12.dp(ctx) })
        card.popIn(0.94f)
    }
    strip.addView(row, FrameLayout.LayoutParams(-2, -2))
    return strip
}
