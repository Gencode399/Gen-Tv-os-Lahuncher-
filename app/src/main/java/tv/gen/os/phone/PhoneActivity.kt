package tv.gen.os.phone

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.cinema.Cinema
import tv.gen.os.cinema.Film
import tv.gen.os.cinema.Source
import tv.gen.os.cinema.Title
import tv.gen.os.cinema.Watch
import tv.gen.os.core.Os
import tv.gen.os.core.Ui
import tv.gen.os.glass.Glass
import tv.gen.os.glass.GlassScene
import tv.gen.os.setup.Adb
import tv.gen.os.ui.Wordmark
import java.io.IOException

/** Gen TV's companion: a touch-first cinema, TV remote, and a phone-originated ADB setup. */
class PhoneActivity : Activity() {
    private lateinit var scene: GlassScene
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var status: TextView? = null
    private var player: PhonePlayer? = null
    private var adbHost: EditText? = null
    private var adbPort: EditText? = null
    private var adbCommand: EditText? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Ui.measure(this)
        scene = GlassScene(this)
        scene.addView(MobileBackdrop(this), FrameLayout.LayoutParams(-1, -1))
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp(this@PhoneActivity), 28.dp(this@PhoneActivity), 24.dp(this@PhoneActivity), 40.dp(this@PhoneActivity))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        scene.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(scene)
        ready(0)
    }

    /** The shared core starts its services in the background; the phone waits for its store. */
    private fun ready(tries: Int) {
        if (Os.booted) {
            showHome()
            return
        }
        if (tries >= 40) {
            body.removeAllViews()
            body.addView(this.mobileText("Gen OS çekirdeği başlatılamadı. Uygulamayı yeniden açın.", 18f))
            return
        }
        Os.main.postDelayed({ ready(tries + 1) }, 250)
    }

    private fun clear() {
        player?.view?.let { scene.removeView(it) }
        player?.release()
        player = null
        scroll.visibility = View.VISIBLE
        body.removeAllViews()
        status = null
        adbHost = null
        adbPort = null
        adbCommand = null
        // A new screen must not refract the previous screen's cached snapshot.
        body.post {
            scene.touch()
            scene.invalidate()
            Glass.sync()
        }
    }

    private fun heading(title: String, subtitle: String = "") {
        val mark = Wordmark(this)
        body.addView(mark, LinearLayout.LayoutParams(220.dp(this), 92.dp(this)))
        mark.write()
        body.addView(this.mobileText(title, 30f, true).apply { setPadding(0, 4.dp(this@PhoneActivity), 0, 0) })
        if (subtitle.isNotEmpty()) body.addView(this.mobileText(subtitle, 16f, dim = true).apply { setPadding(0, 6.dp(this@PhoneActivity), 0, 0) })
    }

    private fun back() {
        body.addView(mobileButton(this, scene, "Geri") { showHome() })
    }

    private fun card(title: String, text: String = ""): tv.gen.os.glass.GlassPanel {
        val card = mobileCard(this, scene, title, text)
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp(this@PhoneActivity) }
        body.addView(card)
        return card
    }

    private fun button(text: String, action: () -> Unit) {
        body.addView(mobileButton(this, scene, text, action))
    }

    private fun say(text: String) {
        status?.text = text
        if (status == null) Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun showHome() {
        clear()
        heading("Gen TV OS", "Telefon · Gen Cinema · yerel TV bağlantısı")
        val target = PhoneLink.tv
        val card = card("Televizyon", target?.let { "${it.name}\n${it.host}:${it.port}" } ?: "Bağlı televizyon yok")
        // The card's second child is the status line when a body was supplied.
        status = if (target == null) null else (card.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        button(if (target == null) "Televizyonu bul" else "Bağlantıyı yenile") { findTV() }
        button("Adresle bağlan") { showConnect() }
        button("Kurulumu TV'de tamamla") { openOnTv("access") }
        button("Gen Sinema") { showCinema() }
        button("TV kumandası") { showRemote() }
        button("ADB ile kurulum") { showAdb() }
        card("Gizlilik", "Keşif ve komutlar aynı yerel ağda kalır. TV, telefonun ADB anahtarını kendi ekranında onaylar.")
    }

    private fun findTV() {
        say("Televizyon aranıyor… TV ekranındaki isteği onaylayın.")
        Os.async({ PhoneLink.discover() }) { result ->
            result.onSuccess {
                showHome()
                say("Bağlı: ${it.name} · ${it.host}:${it.port}")
            }
            result.onFailure { say(it.message ?: "Televizyon bulunamadı") }
        }
    }

    private fun showConnect() {
        clear()
        heading("Televizyona bağlan", "Keşif çalışmazsa TV'nin adresini ve tek kullanımlık anahtarını girin.")
        back()
        val host = mobileInput(this, "TV IP adresi", PhoneLink.tv?.host.orEmpty())
        val port = mobileInput(this, "HTTP portu", PhoneLink.tv?.port?.toString() ?: "47638")
        val token = mobileInput(this, "Bağlantı anahtarı", PhoneLink.tv?.token.orEmpty(), secret = true)
        listOf(host, port, token).forEach { body.addView(it) }
        button("Bağlan") {
            val target = runCatching {
                PhoneLink.connect(host.text.toString(), port.text.toString().toInt(), token.text.toString())
            }.getOrNull()
            if (target == null) {
                say("Geçerli bir adres, port ve anahtar girin.")
                return@button
            }
            Os.async({ PhoneLink.request(target, "GET", "/gen/status") }) { result ->
                result.onSuccess { showHome(); say("Bağlantı kuruldu") }
                result.onFailure { say(it.message ?: "Bağlantı kurulamadı") }
            }
        }
        card("Not", "Anahtar TV'de onay penceresi kabul edildikten sonra verilir. ADB için ayrı port ve TV onayı gerekir.")
    }

    private fun openOnTv(destination: String) {
        val target = PhoneLink.tv
        if (target == null) {
            findTV()
            return
        }
        say("TV'ye gönderiliyor…")
        Os.async({ PhoneLink.request(target, "POST", "/gen/open", JSONObject().put("destination", destination)) }) { result ->
            result.onSuccess { say("TV'de açıldı") }
            result.onFailure { say(it.message ?: "TV'ye ulaşılamadı") }
        }
    }

    private fun showCinema() {
        clear()
        heading("Gen Sinema", "Aynı hesaplar, aynı kaynaklar ve aynı Media3 oynatıcı")
        back()
        val url = mobileInput(this, "Film veya HLS/DASH adresi")
        val title = mobileInput(this, "Film adı", "Gen Cinema")
        listOf(url, title).forEach { body.addView(it) }
        button("Oynat") {
            val address = url.text.toString().trim()
            if (!address.startsWith("http://") && !address.startsWith("https://")) {
                say("HTTP veya HTTPS adres girin.")
                return@button
            }
            val source = Source(JSONObject().put("url", address).put("name", title.text.toString()).put("own", true), "Gen Cinema")
            openPlayer(Film("direct:" + address, title.text.toString(), "", source))
        }
        button("Kitaplığı yükle") { loadCatalog() }
        status = this.mobileText("Adres yazabilir veya kendi eklentilerinizin kitaplığını açabilirsiniz.", 15f, dim = true)
        status?.let { body.addView(it) }
    }

    private fun loadCatalog() {
        say("Kitaplık yükleniyor…")
        Cinema.prepare { prepared ->
            prepared.onFailure { say(it.message ?: "Kitaplık yüklenemedi") }
            prepared.onSuccess {
                Os.async({
                    val addon = Cinema.addons().firstOrNull { a -> a.catalogs.any { it.browsable } }
                        ?: throw IOException("No browsable add-on")
                    val catalog = addon.catalogs.first { it.browsable }
                    Cinema.catalog(catalog)
                }) { result ->
                    result.onSuccess { showTitles(it) }
                    result.onFailure { say(it.message ?: "Kitaplık yüklenemedi") }
                }
            }
        }
    }

    private fun showTitles(titles: List<Title>) {
        clear()
        heading("Gen Sinema", "Kendi eklentilerinizden seçilen başlıklar")
        back()
        if (titles.isEmpty()) card("Boş", "Bu katalogda başlık bulunamadı.")
        titles.take(40).forEach { title -> button(title.name.ifEmpty { title.id }) { openTitle(title) } }
    }

    private fun openTitle(title: Title) {
        say("Kaynak aranıyor…")
        Os.async({
            val detailed = Cinema.details(title)
            val source = Cinema.sourceAddons(detailed.type, detailed.id)
                .flatMap { Cinema.sources(it, detailed.type, detailed.id) }
                .firstOrNull { it.playable } ?: throw IOException("This title has no playable source")
            Film(detailed.id, detailed.name, detailed.facts, source, Watch(detailed, null))
        }) { result ->
            result.onSuccess { openPlayer(it) }
            result.onFailure { say(it.message ?: "Film açılamadı") }
        }
    }

    private fun openPlayer(film: Film) {
        clear()
        scroll.visibility = View.GONE
        val p = PhonePlayer(this)
        player = p
        scene.addView(p.view, FrameLayout.LayoutParams(-1, -1))
        val back = Button(this).apply {
            text = "Geri"
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000.toInt())
            setOnClickListener { closePlayer() }
            contentDescription = "Geri"
        }
        scene.addView(back, FrameLayout.LayoutParams(100.dp(this), 48.dp(this)).apply {
            leftMargin = 16.dp(this@PhoneActivity)
            topMargin = 16.dp(this@PhoneActivity)
        })
        p.start(film)
    }

    private fun closePlayer() {
        player?.release()
        player = null
        showCinema()
    }

    private fun showRemote() {
        val target = PhoneLink.tv
        if (target == null) {
            say("Önce televizyonu bulun veya adresle bağlanın.")
            return
        }
        clear()
        heading(target.name, "TV kumandası · ${target.host}")
        back()
        val keys = listOf(
            "Yukarı" to "DPAD_UP", "Aşağı" to "DPAD_DOWN", "Sola" to "DPAD_LEFT", "Sağa" to "DPAD_RIGHT",
            "Tamam" to "ENTER", "Geri" to "BACK", "Ana ekran" to "HOME",
        )
        keys.forEach { (label, key) -> button(label) { sendKey(key) } }
        button("Gen Cinema'yı TV'de aç") { openOnTv("cinema") }
        button("TV kurulumunu aç") { openOnTv("access") }
        status = this.mobileText("Tuşlar telefonun ADB bağlantısıyla gider; TV'de anahtar onayı gerekir.", 15f, dim = true)
        status?.let { body.addView(it) }
    }

    private fun sendKey(key: String) {
        if (PhoneLink.tv == null) return
        say("TV komutu gönderiliyor…")
        Os.async({
            PhoneLink.sendKey(key) { runOnUiThread { say("TV'de ADB anahtarını onaylayın") } }
        }) { result ->
            result.onSuccess { say("TV komutu gönderildi") }
            result.onFailure { say(it.message ?: "Komut gönderilemedi") }
        }
    }

    private fun showAdb() {
        clear()
        heading("ADB ile kurulum", "Telefonun kendi ADB istemcisi · TV onayı gerekir")
        back()
        val address = PhoneLink.adbAddress(PhoneLink.tv)
        adbHost = mobileInput(this, "TV IP adresi", address.first)
        adbPort = mobileInput(this, "ADB portu", address.second.toString())
        adbCommand = mobileInput(this, "ADB komutu (isteğe bağlı)")
        listOf(adbHost!!, adbPort!!, adbCommand!!).forEach { body.addView(it) }
        button("Kurulumu telefonla uygula") { runAdb(setup = true) }
        button("Yalnızca Ana ekran") { runAdb(setup = false, command = "cmd package set-home-activity tv.gen.os/.HomeActivity") }
        button("Yalnızca Gen klavyesi") { runAdb(setup = false, command = "ime set tv.gen.os/.keyboard.GenKeyboard") }
        button("Yazılan komutu çalıştır") { runAdb(setup = false) }
        status = this.mobileText("İlk bağlantı için TV'de ağ ADB'sini etkinleştirin. TV anahtar onayını kabul eder. TLS kablosuz eşleştirme bu betada desteklenmez; port 5555 kullanılır.", 14f, dim = true)
        status?.let { body.addView(it) }
    }

    private fun runAdb(setup: Boolean, command: String? = null) {
        val host = adbHost?.text?.toString()?.trim().orEmpty()
        val port = adbPort?.text?.toString()?.toIntOrNull() ?: 5555
        if (host.isEmpty()) {
            say("TV IP adresi gerekli.")
            return
        }
        PhoneLink.rememberAdb(host, port)
        say("ADB bağlantısı kuruluyor; TV'de anahtar onayını bekleyin.")
        Os.async({
            Adb.connect(PhoneLink.adbKey(), "Gen TV OS Phone", port, host = host, asking = {
                runOnUiThread { say("TV'de ADB anahtarını onaylayın") }
            }).use { adb ->
                adb.patience(300_000)
                val commands = if (setup) setupCommands(adb) else listOf(command ?: adbCommand?.text?.toString().orEmpty())
                if (commands.any { it.isBlank() }) throw IOException("ADB komutu boş")
                val output = commands.map { adb.shell(it) }
                val bad = output.firstOrNull { it.code != 0 }
                if (bad != null) throw IOException("ADB: ${bad.text.take(300)}")
                output.joinToString("\n") { it.text }
            }
        }) { result ->
            result.onSuccess { say("ADB tamamlandı\n${it.take(500)}") }
            result.onFailure { say(it.message ?: "ADB bağlantısı başarısız") }
        }
    }

    private fun setupCommands(adb: Adb): List<String> {
        val current = adb.shell("settings get secure enabled_accessibility_services").text
        val services = (current.split(':').filter { it.isNotEmpty() && it != "null" } +
            "tv.gen.os/tv.gen.os.system.GenAccessibilityService").distinct().joinToString(":")
        val api = adb.shell("getprop ro.build.version.sdk").text.toIntOrNull() ?: 28
        return buildList {
            add("pm grant tv.gen.os android.permission.WRITE_SECURE_SETTINGS")
            if (api >= 29) add("cmd role add-role-holder android.app.role.HOME tv.gen.os")
            add("cmd package set-home-activity tv.gen.os/.HomeActivity")
            add("settings put secure enabled_accessibility_services '$services'")
            add("settings put secure accessibility_enabled 1")
            add("ime enable tv.gen.os/.keyboard.GenKeyboard")
            add("ime set tv.gen.os/.keyboard.GenKeyboard")
            add("cmd notification allow_dnd tv.gen.os")
            add("settings put secure screensaver_components tv.gen.os/tv.gen.os.system.GenDream")
            add("settings put secure screensaver_enabled 1")
            add("appops set tv.gen.os REQUEST_INSTALL_PACKAGES allow")
        }
    }

    override fun onBackPressed() {
        if (player != null) closePlayer() else super.onBackPressed()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
