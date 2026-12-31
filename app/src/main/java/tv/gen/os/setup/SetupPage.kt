package tv.gen.os.setup

import android.view.MotionEvent
import tv.gen.os.core.Touch
import tv.gen.os.core.Layer
import android.annotation.SuppressLint
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import tv.gen.os.core.Ui
import tv.gen.os.R
import tv.gen.os.control.SystemControls
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.core.Spring
import tv.gen.os.core.fill
import tv.gen.os.core.label
import tv.gen.os.core.place
import tv.gen.os.core.u
import tv.gen.os.core.white
import tv.gen.os.glass.GlassPanel
import tv.gen.os.glass.GlassScene
import tv.gen.os.home.Art
import tv.gen.os.home.Backdrop
import tv.gen.os.settings.Catalog
import tv.gen.os.system.PairServer
import tv.gen.os.ui.Page
import tv.gen.os.ui.PillList
import tv.gen.os.ui.PillRow
import tv.gen.os.ui.QrView
import tv.gen.os.ui.Stage
import tv.gen.os.ui.TextPage
import tv.gen.os.ui.Wordmark
import tv.gen.os.ui.glyph

/** First run: greeting, language, phone or remote, network, home app, Control Center. */
@SuppressLint("ViewConstructor")
class SetupPage(stage: Stage) : Page(stage) {
    private val ground = GlassScene(context)
    private val backdrop = Backdrop(context).also { it.scene = ground }
    private var content: FrameLayout = Layer(context, 0.5f)
    override val backable get() = step > 0
    private var step = Os.store.raw("setup.step", "0").toInt()
    private var server: PairServer? = null
    private var focus: View? = null
    private var panel: AccessPanel? = null
    private val greet = arrayOf("Merhaba", "Hello", "Hola", "Bonjour", "Hallo", "Ciao", "Olá", "Привет", "مرحبا", "你好", "こんにちは", "안녕하세요", "नमस्ते")
    private var word = 0

    private val melt = Spring(0f, 0.8f, 1f) {
        backdrop.melt = it
        backdrop.dim = it * 0.5f
    }

    init {
        backdrop.show("w") { Art.wallpaper(context, "alpine") }
        ground.fill(backdrop)
        fill(ground)
        fill(content)
        isFocusableInTouchMode = true
        build()
    }

    private fun go(to: Int) {
        step = to
        Os.store.raw("setup.step", to.toString(), Unit)
        server?.stop()
        server = null
        val old = content
        old.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        content = Layer(context, 0.5f)
        fill(content)
        build()
        focusFirst()
        stage.refreshBack()
        val next = content
        Spring(0f, 0.5f, 0.95f) {
            next.alpha = it.coerceIn(0f, 1f)
            next.translationX = (1 - it) * 160.u * Ui.dir
            old.alpha = (1 - it).coerceIn(0f, 1f)
            old.translationX = -it * 160.u * Ui.dir
        }.to(1f) { removeView(old) }
    }

    private fun build() {
        focus = null
        panel = null
        melt.to(if (step == 0) 0f else 1f)
        when (step) {
            0 -> hello()
            1 -> language()
            2 -> person()
            3 -> network()
            4 -> access()
            5 -> homeApp()
            6 -> control()
            else -> finish()
        }
    }

    private fun title(text: Int, note: Int, icon: Int = 0) {
        if (icon != 0) content.place(View(context).apply { background = context.glyph(icon) }, 906, 130, 108, 108)
        content.place(context.label(context.getString(text), 64, 750).apply { gravity = Gravity.CENTER_HORIZONTAL }, 260, 270, 1400, 90)
        if (note != 0) content.place(context.label(context.getString(note), 30, 450, white(0.75f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(9.u, 1f)
        }, 460, 376, 1000, 170)
    }

    private fun button(text: Int, y: Int, act: () -> Unit): PillRow {
        val r = PillRow(context, context.getString(text), centered = true) { act() }
        content.place(r, 710, y, 500, 74)
        if (focus == null) focus = r
        return r
    }

    private fun hello() {
        val mark = Wordmark(context)
        content.place(mark, 560, 320, 800, 290)
        val hi = context.label(greet[0], 46, 600).apply {
            gravity = Gravity.CENTER
            alpha = 0f
        }
        content.place(hi, 460, 640, 1000, 80)
        val hint = GlassPanel(context, ground, 40).apply { tint = white(0.12f) }
        val hintText = context.label(context.getString(if (Touch.screen) R.string.tap_start else R.string.press_ok), 28, 600).apply { gravity = Gravity.CENTER }
        hint.fill(hintText)
        hint.alpha = 0f
        if (Touch.screen) content.place(hint, 580, 880, 760, 80) else content.place(hint, 760, 880, 400, 80)
        val show = Spring(0f, 0.5f, 1f) { hi.alpha = it.coerceIn(0f, 1f) }
        val cycle = object : Runnable {
            override fun run() {
                if (step != 0 || !hi.isAttachedToWindow) return
                hi.text = greet[word++ % greet.size]
                show.to(1f)
                Os.main.postDelayed({ show.to(0f) }, 1700)
                Os.main.postDelayed(this, 2300)
            }
        }
        post {
            mark.write {
                Spring(0f, 0.7f, 1f) { hint.alpha = it.coerceIn(0f, 1f) }.to(1f)
                cycle.run()
            }
        }
    }

    private fun language() {
        title(R.string.language, 0, R.drawable.ic_globe_simple)
        val list = PillList(context)
        val now = Os.store[Prefs.language]
        // Suggest the TV's own language and the big ones first, the rest alphabetically.
        val own = resources.configuration.locales[0].language
        val all = Catalog.languages(context).filter { it.isNotEmpty() }
        val top = (listOf(own, "tr", "en", "de", "ar", "ru", "es", "fr")).distinct().filter { it in all }
        for (tag in top + (all - top.toSet())) {
            val r = PillRow(context, Catalog.nativeName(tag), centered = true) {
                val same = tag == own
                Os.store[Prefs.language] = tag
                Os.apps.reload()
                if (same) go(2) else {
                    Os.store.raw("setup.step", "2", Unit)
                    stage.recreate()
                }
            }
            list.row(r)
            if (focus == null || tag == now) focus = r
        }
        content.place(list, 640, 400, 640, 680)
    }

    /** Profile name, from the phone or with the remote. The QR page also installs the phone app. */
    private fun person() {
        title(R.string.setup_phone, R.string.setup_phone_note)
        // One scan gives the phone everything: the name form, the companion APK download and a
        // tap-to-pair deep link, so nothing has to be typed on the phone.
        val version = tv.gen.os.BuildConfig.VERSION_NAME
        val apk = "https://github.com/Gencode399/Gen-Tv-os-Lahuncher-/releases/download/v$version/gen-tv-os-phone-$version.apk"
        val deep = tv.gen.os.system.CompanionService.link()?.let { l ->
            "gentv://pair?host=" + java.net.URLEncoder.encode(l.optString("host"), "UTF-8") +
                "&port=" + l.optInt("port") +
                "&key=" + java.net.URLEncoder.encode(l.optString("token"), "UTF-8") +
                "&name=" + java.net.URLEncoder.encode(l.optString("name", "Gen TV"), "UTF-8")
        }
        val s = PairServer(
            context.getString(R.string.setup_title),
            listOf(PairServer.Field("name", context.getString(R.string.profile_name), ""), PairServer.Field("tv", context.getString(R.string.device_name), "Gen TV")),
            { form ->
                form["tv"]?.trim()?.take(40)?.takeIf { it.isNotEmpty() }?.let { Os.store[Prefs.deviceName] = it }
                named(form["name"].orEmpty())
            },
            apk,
            deep,
        )
        val url = s.start()
        if (url != null) {
            server = s
            val qr = QrView(context)
            qr.show(url)
            content.place(qr, 770, 500, 380, 380)
        } else content.place(context.label(context.getString(R.string.no_local_network), 28, 500, white(0.7f)).apply { gravity = Gravity.CENTER }, 460, 640, 1000, 80)
        button(if (Touch.only) R.string.setup_manual_touch else R.string.setup_manual, 930) {
            stage.push(TextPage(stage, context.getString(R.string.profile_name), "") { named(it) })
        }
    }

    private fun named(name: String) {
        val n = name.trim().take(40)
        if (n.isEmpty()) return go(2)
        val first = Os.profiles.all.first()
        Os.profiles.put(first.copy(name = n))
        go(3)
    }

    private fun network() {
        val (icon, state) = SystemControls.network(context)
        title(R.string.network, 0, icon)
        content.place(context.label(state, 32, 550, white(0.75f)).apply { gravity = Gravity.CENTER_HORIZONTAL }, 460, 380, 1000, 60)
        button(R.string.next, 620) { go(4) }
        button(R.string.network_settings, 712) {
            if (!SystemControls.openWifi(context)) stage.toast(context.getString(R.string.not_supported))
        }
    }

    /** Everything at once through the TV's own debugging. What it granted is not asked for again. */
    private fun access() {
        if (Access.complete(context)) return finish()
        panel = AccessPanel(stage, ground, true) { onward(4) }.also { content.fill(it) }
    }

    private fun onward(from: Int) = go(when {
        from < 5 && !SystemControls.homeArrives(context) -> 5
        from < 6 && !Touch.only && !SystemControls.serviceEnabled(context) -> 6 // Without a remote there is no Home button to hold.
        else -> 7
    })

    private fun homeApp() {
        title(R.string.default_home, R.string.default_home_note, R.drawable.ic_house_simple_fill)
        if (!SystemControls.isDefaultHome(context)) button(R.string.set_default, 620) {
            stage.chooseHome()
        }
        button(R.string.next, if (focus == null) 620 else 712) { onward(5) }
    }

    private fun control() {
        title(R.string.control_center, R.string.global_note, R.drawable.ic_sliders_horizontal_bold)
        val on = SystemControls.serviceEnabled(context)
        if (!on) button(R.string.enable, 660) {
            if (!SystemControls.openAccessibility(context)) stage.toast(context.getString(R.string.not_supported))
        }
        button(if (on) R.string.next else R.string.later, if (on) 660 else 752) { go(7) }
    }

    private fun finish() {
        title(R.string.setup_done, if (Touch.only) R.string.setup_done_touch else R.string.setup_done_note, R.drawable.ic_check)
        button(R.string.start, 620) {
            Os.store[Prefs.setupDone] = true
            stage.openHome()
        }
    }

    override fun focusFirst() {
        panel?.take() ?: (focus ?: this).requestFocus()
    }

    /** Coming back from a system screen, reflect what changed there. */
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (!has || !stage.isTop(this)) return
        panel?.refresh() ?: if (step in 3..6) go(step) else return
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (step == 0 && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (e.action == KeyEvent.ACTION_UP) {
                Os.sounds.select()
                go(1)
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (step == 0 && e.actionMasked == MotionEvent.ACTION_UP) {
            Os.sounds.select()
            go(1)
        }
        return true
    }

    override fun back(): Boolean {
        if (step > 0) go(if (step == 7 && Touch.only) 5 else step - 1)
        return true
    }

    override fun gone() {
        server?.stop()
    }
}
