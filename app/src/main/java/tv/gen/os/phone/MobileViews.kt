package tv.gen.os.phone

import android.annotation.SuppressLint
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

/** The TV's page transition, on a finger: a spring slide with a fade. */
fun View.pageEnter() {
    alpha = 0f
    translationX = 44.dp(context).toFloat() * Ui.dir
    Spring(0f, 0.5f, 0.95f) {
        val t = it.coerceIn(0f, 1f)
        alpha = t
        translationX = (1 - t) * 44.dp(context) * Ui.dir
    }.to(1f)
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
) : FrameLayout(ctx) {
    init {
        background = mobileShape(0xff24272d.toInt(), 18, 0x24ffffff)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        isClickable = true
        isFocusable = true
        contentDescription = title.name
        setOnClickListener { open() }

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
        val poster = MobilePoster(ctx, title, if (ranked) index + 1 else 0, parts[title.id] ?: 0f, changed) { open(title) }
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
): FrameLayout {
    val root = FrameLayout(ctx).apply {
        background = mobileShape(0x1cffffff, 18)
        isClickable = true
        isFocusable = true
        contentDescription = title
        setOnClickListener { open() }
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

fun mobileTitleItem(ctx: Context, title: Title, changed: () -> Unit, open: () -> Unit): FrameLayout =
    mobileListItem(ctx, title.poster, title.name, title.facts.ifEmpty { title.type }, changed, open)

fun mobileEpisodeItem(ctx: Context, episode: Episode, changed: () -> Unit, open: () -> Unit): FrameLayout =
    mobileListItem(ctx, episode.picture, episode.name, ctx.getString(R.string.episode_short, episode.season, episode.number), changed, open)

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

/** One floating Liquid dock; Search is a destination like every other tab. */
fun mobileTabBar(
    ctx: Context,
    scene: GlassScene,
    tabs: List<Pair<String, Int>>,
    selected: Int,
    onSelect: (Int) -> Unit,
): FrameLayout {
    val root = FrameLayout(ctx)
    val liquid = Liquid(ctx, scene)
    liquid.melt = 14.dp(ctx).toFloat()
    root.addView(liquid, FrameLayout.LayoutParams(-1, -1))
    val bar = GlassPanel(ctx, scene, 30.dp(ctx) / Ui.scale).apply {
        tint = 0x65111114.toInt()
        blur = 12.dp(ctx).toFloat()
        depth = 24.dp(ctx).toFloat()
        refraction = 36.dp(ctx).toFloat()
        floats = false
    }
    liquid.add(bar)
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(5.dp(ctx), 4.dp(ctx), 5.dp(ctx), 4.dp(ctx))
    }
    tabs.forEachIndexed { index, (label, icon) ->
        val selectedInk = if (index == selected) 0xff75c9f2.toInt() else 0xffc7c7cd.toInt()
        val item = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = label
            background = mobileShape(if (index == selected) 0x24ffffff else 0x00000000, 18)
            setOnClickListener { onSelect(index) }
        }
        item.mobileTouchFeedback()
        item.addView(ctx.mobileIcon(icon, 22, selectedInk))
        item.addView(ctx.mobileText(label, 11f, index == selected).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(selectedInk)
        })
        row.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
    }
    bar.addView(row, FrameLayout.LayoutParams(-1, -1))
    root.addView(bar, FrameLayout.LayoutParams(-1, 68.dp(ctx)).apply {
        leftMargin = 12.dp(ctx)
        rightMargin = 12.dp(ctx)
        bottomMargin = 12.dp(ctx)
        gravity = Gravity.BOTTOM
    })
    // The chosen tab answers the way the TV answers a focus move: a small spring pop.
    (row.getChildAt(selected) as? View)?.also { picked -> picked.post { picked.popIn(0.9f) } }
    return root
}
