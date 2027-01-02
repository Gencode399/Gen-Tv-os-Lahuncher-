package tv.gen.os.widgets

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import tv.gen.os.R
import tv.gen.os.cinema.History
import tv.gen.os.cinema.Http
import tv.gen.os.cinema.Images
import tv.gen.os.core.Boost
import tv.gen.os.core.Core
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Ui
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.ui.Shade
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun Int.wdp(ctx: Context): Int = (this * ctx.resources.displayMetrics.density).roundToInt()

/**
 * One widget card. It sizes its type from the bounds its shelf gives it, so the same card
 * reads rightly as a phone tile and as a television shelf card. Live kinds fetch on their
 * own rhythm while attached and stop the moment the card leaves the screen.
 */
class WidgetView(
    ctx: Context,
    private val spec: WidgetSpec,
    scene: GlassScene?,
    private val onOpen: () -> Unit = {},
) : FrameLayout(ctx) {

    private val handler = Handler(Looper.getMainLooper())
    private var alive = false
    private var photoIndex = 0

    private fun shape(color: Int, radiusPx: Float) = GradientDrawable().apply {
        cornerRadius = radiusPx
        setColor(color)
    }

    private val panel: View = if (scene == null) View(ctx).apply {
        background = shape(0x26111114.toInt(), 22.wdp(ctx).toFloat())
    } else GlassPanel(ctx, scene, 22.wdp(ctx) / Ui.scale).apply {
        tint = 0x2b111114.toInt()
        blur = 10.wdp(ctx).toFloat()
        depth = 20.wdp(ctx).toFloat()
        refraction = 30.wdp(ctx).toFloat()
        rim = 0.7f
    }

    private val caption = text(11f, true)
    private val title = text(20f, true)
    private val body = text(13f, false).apply {
        setTextColor(0xffa7a7ad.toInt())
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val picture = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    private fun text(size: Float, bold: Boolean): TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(-1)
        typeface = Ui.face(context, if (bold) 700 else 500)
        includeFontPadding = false
        maxLines = if (bold) 2 else 3
        ellipsize = TextUtils.TruncateAt.END
    }

    init {
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
        isClickable = true
        isFocusable = true
        contentDescription = spec.title.ifEmpty { context.getString(kindCaption(spec.kind)) }
        setOnClickListener { onOpen() }
        addView(panel, LayoutParams(-1, -1))
        val hasPicture = spec.kind == "continue" || spec.kind == "photos" ||
            (spec.kind == "ai" && (spec.imageUrl.isNotEmpty() || spec.imageFile.isNotEmpty()))
        if (hasPicture) {
            addView(picture, LayoutParams(-1, -1))
            addView(Shade(ctx, 0f, 0f, 0.92f), LayoutParams(-1, -1))
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
        }
        box.addView(caption)
        box.addView(title.apply { setPadding(0, 3.wdp(ctx), 0, 0) })
        box.addView(body.apply { setPadding(0, 4.wdp(ctx), 0, 0) })
        addView(box, LayoutParams(-1, -1))
        applyTexts(spec.title, spec.subtitle)
        paintAccent()
    }

    private fun paintAccent() {
        val accent = runCatching { Color.parseColor(spec.accent) }.getOrNull() ?: return
        caption.setTextColor(accent)
        title.setTextColor(accent)
    }

    private fun applyTexts(big: String, small: String) {
        caption.text = context.getString(kindCaption(spec.kind))
        if (big.isNotEmpty()) title.text = big
        if (small.isNotEmpty()) body.text = small
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return
        caption.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.085f)
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.19f)
        body.setTextSize(TypedValue.COMPLEX_UNIT_PX, h * 0.105f)
        val pad = (w * 0.07f).toInt().coerceAtLeast(8)
        (getChildAt(childCount - 1) as? LinearLayout)?.setPadding(pad, pad / 2, pad, (h * 0.08f).toInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        alive = true
        handler.removeCallbacks(ticker)
        step()
        handler.postDelayed(ticker, intervalMs())
    }

    override fun onDetachedFromWindow() {
        alive = false
        handler.removeCallbacks(ticker)
        Images.cancel(this)
        super.onDetachedFromWindow()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!alive) return
            step()
            handler.postDelayed(this, intervalMs())
        }
    }

    private fun intervalMs(): Long = when (spec.kind) {
        "clock" -> 1_000L
        "photos" -> 8_000L
        "stat" -> 30_000L
        "weather" -> 30 * 60_000L
        else -> 15 * 60_000L
    }

    private fun headers(): Map<String, String> {
        val at = spec.dataHeader.indexOf(':')
        if (at < 0) return emptyMap()
        val name = spec.dataHeader.substring(0, at).trim()
        val value = spec.dataHeader.substring(at + 1).trim()
        return if (name.isEmpty() || value.isEmpty()) emptyMap() else mapOf(name to value)
    }



    private fun step() {
        when (spec.kind) {
            "clock" -> {
                val now = Date()
                val clock24 = runCatching { Os.store[Prefs.clock24] }.getOrDefault(true)
                val fmt = SimpleDateFormat(if (clock24) "HH:mm" else "h:mm a", Locale.getDefault())
                applyTexts(fmt.format(now), SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now))
            }
            "stat" -> {
                val running = Core.services.count { it.phase == Core.Phase.RUNNING }
                val mb = runCatching { Boost.memory().first shr 20 }.getOrDefault(0L)
                applyTexts(spec.title.ifEmpty { context.getString(R.string.widget_stat) }, "$running/${Core.services.size} · $mb MB")
            }
            "continue" -> {
                val entry = History.open().firstOrNull()
                if (entry == null) {
                    applyTexts(spec.title.ifEmpty { context.getString(R.string.continue_watching) }, context.getString(R.string.widgets_empty_note))
                } else {
                    applyTexts(entry.title.name, entry.title.facts)
                    val art = entry.title.background.ifEmpty { entry.title.poster }
                    if (art.isNotEmpty()) Images.into(art, 720, this) { picture.setImageBitmap(it) }
                }
            }
            "photos" -> {
                val all = (spec.images + spec.imageUrl).filter { it.isNotEmpty() }.distinct()
                if (all.isEmpty()) return
                val url = all[photoIndex % all.size]
                photoIndex++
                Images.into(url, 720, this) { if (alive) picture.setImageBitmap(it) }
            }
            "weather" -> {
                val lat = spec.lat.takeIf { it != 0.0 } ?: 41.0082
                val lon = spec.lon.takeIf { it != 0.0 } ?: 28.9784
                val name = spec.city.ifEmpty { context.getString(R.string.widget_weather) }
                Os.async({
                    val cur = JSONObject(Http.get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code")).getJSONObject("current")
                    cur.optDouble("temperature_2m").roundToInt() to cur.optInt("weather_code")
                }) { result ->
                    if (!alive) return@async
                    result.onSuccess { (temp, code) ->
                        applyTexts(name, "$temp° · " + context.getString(weatherWord(code)))
                    }.onFailure {
                        applyTexts(name, context.getString(R.string.widget_data_failed))
                    }
                }
            }
            "rss" -> {
                if (spec.dataUrl.isEmpty()) return
                val name = spec.title.ifEmpty { context.getString(R.string.widget_news) }
                Os.async({ rssTitles(Http.send("GET", spec.dataUrl, headers(), null)) }) { result ->
                    if (!alive) return@async
                    val first = result.getOrNull()?.firstOrNull()
                    applyTexts(name, first ?: context.getString(R.string.widget_data_failed))
                }
            }
            else -> { // "ai": the AI's own card — a picture it chose, and live values it bound.
                if (spec.imageFile.isNotEmpty()) {
                    runCatching { BitmapFactory.decodeFile(WidgetStore.imageFile(context, spec.id).path) }
                        .getOrNull()?.let { picture.setImageBitmap(it) }
                } else if (spec.imageUrl.isNotEmpty()) {
                    Images.into(spec.imageUrl, 720, this) { if (alive) picture.setImageBitmap(it) }
                }
                if (spec.dataUrl.isNotEmpty()) {
                    val name = spec.title.ifEmpty { context.getString(R.string.widget_custom) }
                    Os.async({
                        val text = Http.send("GET", spec.dataUrl, headers(), null)
                        val root: Any = if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
                        WidgetSpec.bindPath(root, spec.valuePath) to
                            WidgetSpec.bindPath(root, spec.labelPath).ifEmpty { spec.subtitle }
                    }) { result ->
                        if (!alive) return@async
                        val (value, label) = result.getOrNull() ?: ("" to "")
                        applyTexts(
                            value.ifEmpty { name },
                            label.ifEmpty { context.getString(R.string.widget_data_failed) },
                        )
                    }
                }
            }
        }
    }

    private fun weatherWord(code: Int): Int = when (code) {
        0, 1 -> R.string.weather_clear
        2, 3 -> R.string.weather_cloudy
        45, 48 -> R.string.weather_fog
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> R.string.weather_rain
        71, 73, 75, 77, 85, 86 -> R.string.weather_snow
        95, 96, 99 -> R.string.weather_storm
        else -> R.string.weather_cloudy
    }

    private fun kindCaption(kind: String): Int = when (kind) {
        "clock" -> R.string.widget_clock
        "weather" -> R.string.widget_weather
        "continue" -> R.string.continue_watching
        "photos" -> R.string.widget_photos
        "rss" -> R.string.widget_news
        "stat" -> R.string.widget_stat
        else -> R.string.widget_custom
    }

    private fun rssTitles(xml: String): List<String> {
        val out = ArrayList<String>()
        val xpp = XmlPullParserFactory.newInstance().newPullParser()
        xpp.setInput(StringReader(xml))
        var item = false
        var inTitle = false
        val sb = StringBuilder()
        var ev = xpp.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.size < 4) {
            when (ev) {
                XmlPullParser.START_TAG -> when (xpp.name) {
                    "item", "entry" -> item = true
                    "title" -> if (item) { inTitle = true; sb.setLength(0) }
                }
                XmlPullParser.TEXT -> if (inTitle) sb.append(xpp.text)
                XmlPullParser.END_TAG -> when (xpp.name) {
                    "title" -> if (inTitle) {
                        inTitle = false
                        sb.toString().trim().takeIf { it.isNotEmpty() }?.let(out::add)
                    }
                    "item", "entry" -> item = false
                }
            }
            ev = xpp.next()
        }
        return out
    }
}

/** The phone's widget shelf: a sideways strip of cards under the home header. */
fun widgetShelf(
    ctx: Context,
    scene: GlassScene?,
    specs: List<WidgetSpec>,
    onOpen: (WidgetSpec) -> Unit,
): HorizontalScrollView {
    val strip = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
    }
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }
    specs.forEach { spec ->
        val card = WidgetView(ctx, spec, scene) { onOpen(spec) }
        row.addView(card, LinearLayout.LayoutParams(288.wdp(ctx), 148.wdp(ctx)).apply { rightMargin = 12.wdp(ctx) })
    }
    strip.addView(row, FrameLayout.LayoutParams(-2, -2))
    return strip
}

