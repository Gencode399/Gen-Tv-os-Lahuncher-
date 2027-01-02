package tv.gen.os.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import tv.gen.os.BuildConfig
import tv.gen.os.R
import tv.gen.os.HomeActivity
import tv.gen.os.core.Boost
import tv.gen.os.core.Os
import tv.gen.os.core.Prefs
import tv.gen.os.setup.Access
import tv.gen.os.ui.Stage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.UUID

/**
 * The TV end of the phone companion. Discovery is a tiny LAN packet; a token is released only
 * after the owner accepts the prompt. The HTTP API is deliberately a small allowlist, not a shell.
 */
object CompanionService {
    const val DISCOVERY_PORT = 47637
    private const val DISCOVER = "GEN_TV_OS_DISCOVER_V1"
    private const val MAX_HEAD = 8192
    private const val MAX_BODY = 16 * 1024

    private class Pending(val id: String, val address: InetAddress, val port: Int, val at: Long)

    private val lock = Any()
    private val pending = LinkedHashMap<String, Pending>()
    private val main = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    private var app: Context? = null
    private var started = false
    private var udp: DatagramSocket? = null
    private var http: ServerSocket? = null
    private var httpPort = 0
    private var token = ""

    /** True while the discovery socket is bound and its thread is listening. */
    val running: Boolean get() = synchronized(lock) { started && udp?.isClosed == false }

    /**
     * Binds discovery and starts listening. A failed bind is thrown, not buried: this service is
     * owned by Gen OS Core, which starts it again later — a port busy for one second must never
     * leave the TV undiscoverable until the next reboot.
     */
    @JvmStatic
    fun start(context: Context) {
        synchronized(lock) {
            if (started) return
            app = context.applicationContext
            val socket = DatagramSocket(null)
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(DISCOVERY_PORT))
            udp = socket
            started = true
        }
        Thread(::listen, "gen-companion").apply { isDaemon = true }.start()
        Log.i("GenCompanion", "discovery listening on $DISCOVERY_PORT")
    }

    private fun listen() {
        val socket = udp ?: return
        try {
        while (!socket.isClosed) {
            try {
                val packet = DatagramPacket(ByteArray(2048), 2048)
                socket.receive(packet)
                if (String(packet.data, packet.offset, packet.length) != DISCOVER) continue
                val p = Pending(UUID.randomUUID().toString(), packet.address, packet.port, System.currentTimeMillis())
                synchronized(pending) {
                    val old = System.currentTimeMillis() - 120_000
                    pending.entries.removeIf { it.value.at < old }
                    pending[p.id] = p
                }
                // The accessibility overlay works above other apps. Without it, open Gen's own dialog.
                if (!GenAccessibilityService.askCompanion(p.id)) {
                    HomeActivity.Companion.open(app ?: return, "companion:${p.id}")
                }
            } catch (e: IOException) {
                if (!socket.isClosed) Log.w("GenCompanion", "discovery", e)
            } catch (e: RuntimeException) {
                Log.w("GenCompanion", "discovery request", e)
            }
        }
        } finally {
            // The socket went away: forget it and bind again, so discovery heals instead of
            // staying silently dead while Core still believes this service is running.
            synchronized(lock) {
                if (udp === socket) {
                    udp = null
                    started = false
                }
            }
            val ctx = app
            if (ctx != null) runCatching { start(ctx) }
                .onFailure { Log.w("GenCompanion", "discovery restart failed", it) }
        }
    }

    @JvmStatic
    fun accept(id: String) = decide(id, true)

    @JvmStatic
    fun deny(id: String) = decide(id, false)

    private fun decide(id: String, yes: Boolean) {
        val p = synchronized(pending) { pending.remove(id) } ?: return
        if (!yes) {
            send(p, JSONObject().put("type", "GEN_TV_OS_DENIED").put("request", id))
            return
        }
        val port = startHttp()
        if (port < 0) {
            send(p, JSONObject().put("type", "GEN_TV_OS_ERROR").put("request", id).put("error", "local network unavailable"))
            return
        }
        send(p, JSONObject()
            .put("type", "GEN_TV_OS_READY").put("request", id)
            .put("address", localAddress()?.hostAddress.orEmpty()).put("port", port)
            .put("token", token).put("name", name()))
    }

    /** Called by HomeActivity when the accessibility overlay is not available. */
    @JvmStatic
    fun ask(stage: Stage, id: String) {
        val c = stage.context
        stage.dialog(c.getString(R.string.companion_title), c.getString(R.string.companion_note),
            c.getString(R.string.companion_accept) to { accept(id) }, c.getString(R.string.companion_deny) to { deny(id) })
    }

    private fun name(): String = runCatching { Os.store[Prefs.deviceName] }.getOrDefault("Gen TV")

    private fun send(p: Pending, o: JSONObject) {
        val socket = udp ?: return
        val data = o.toString().toByteArray()
        runCatching { socket.send(DatagramPacket(data, data.size, p.address, p.port)) }
    }

    private fun startHttp(): Int {
        synchronized(lock) {
            http?.let { return it.localPort }
            val address = localAddress() ?: return -1
            return try {
                if (token.isEmpty()) {
                    val bytes = ByteArray(24)
                    random.nextBytes(bytes)
                    token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
                }
                val server = ServerSocket(0, 8, address)
                http = server
                httpPort = server.localPort
                Thread(::acceptHttp, "gen-companion-http").apply { isDaemon = true }.start()
                httpPort
            } catch (e: IOException) {
                Log.w("GenCompanion", "HTTP unavailable", e)
                -1
            }
        }
    }

    private fun acceptHttp() {
        val server = http ?: return
        while (!server.isClosed) {
            try {
                val client = server.accept()
                Thread({ serve(client) }, "gen-companion-request").apply { isDaemon = true }.start()
            } catch (e: IOException) {
                if (!server.isClosed) Log.w("GenCompanion", "HTTP accept", e)
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                it.soTimeout = 40_000 // The event long poll holds the line; the rest answer far sooner.
                val input = it.getInputStream()
                val output = it.getOutputStream()
                val head = readHead(input)
                val lines = head.split("\r\n")
                val request = lines.firstOrNull().orEmpty().split(" ")
                if (request.size < 3) {
                    reply(output, 400, JSONObject().put("ok", false).put("error", "bad request"))
                    return
                }
                val headers = lines.drop(1).mapNotNull {
                    val at = it.indexOf(':')
                    if (at < 0) null else it.substring(0, at).lowercase() to it.substring(at + 1).trim()
                }.toMap()
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length !in 0..MAX_BODY) {
                    reply(output, 413, JSONObject().put("ok", false).put("error", "body too large"))
                    return
                }
                val body = ByteArray(length)
                var got = 0
                while (got < length) {
                    val n = input.read(body, got, length - got)
                    if (n < 0) break
                    got += n
                }
                val expected = "Bearer $token"
                val supplied = headers["authorization"].orEmpty()
                if (!MessageDigest.isEqual(expected.toByteArray(), supplied.toByteArray())) {
                    reply(output, 401, JSONObject().put("ok", false).put("error", "unauthorized"))
                    return
                }
                val path = request[1].substringBefore('?')
                val json = if (length == 0) JSONObject() else JSONObject(String(body, 0, got.coerceAtMost(body.size), Charsets.UTF_8))
                when {
                    request[0] == "GET" && path == "/gen/status" -> reply(output, 200, status())
                    request[0] == "GET" && path == "/gen/events" -> reply(output, 200, events(request[1]))
                    request[0] == "GET" && path == "/gen/calibrate" -> reply(output, 200, tv.gen.os.core.Ecosystem.calibrationState())
                    request[0] == "POST" && path == "/gen/calibrate/start" -> reply(output, 200, calibrateStart())
                    request[0] == "POST" && path == "/gen/calibrate/sample" -> reply(output, 200, calibrateSample(json))
                    request[0] == "POST" && path == "/gen/open" -> reply(output, 200, open(json))
                    request[0] == "POST" && path == "/gen/play" -> reply(output, 200, play(json))
                    request[0] == "POST" && path == "/gen/cast/stop" -> reply(output, 200, castStop())
                    request[0] == "GET" && path == "/gen/widgets" -> reply(output, 200, widgetsList())
                    request[0] == "POST" && path == "/gen/widgets/add" -> reply(output, 200, widgetAdd(json))
                    request[0] == "POST" && path == "/gen/widgets/remove" -> reply(output, 200, widgetRemove(json))
                    request[0] == "POST" && path == "/gen/widgets/image" -> reply(output, 200, widgetImage(json))
                    else -> reply(output, 404, JSONObject().put("ok", false).put("error", "not found"))
                }
            }
        } catch (e: Exception) {
            runCatching {
                val output = client.getOutputStream()
                reply(output, 400, JSONObject().put("ok", false).put("error", e.message?.take(300) ?: "request failed"))
            }
        }
    }

    /** The TV's widgets as JSON, for the phone's AI Studio to show and edit. */
    private fun widgetsList(): JSONObject {
        val out = org.json.JSONArray()
        tv.gen.os.widgets.WidgetStore.all().forEach { out.put(it.toJson()) }
        return org.json.JSONObject().put("widgets", out).put("ok", true)
    }

    /** A widget arriving from the phone (made with a picture, or by hand): added to the TV shelf. */
    private fun widgetAdd(body: JSONObject): JSONObject {
        val spec = tv.gen.os.widgets.WidgetSpec.fromJson(body.optJSONObject("widget") ?: return org.json.JSONObject().put("error", "bad widget"))
            ?: return org.json.JSONObject().put("error", "bad widget")
        tv.gen.os.widgets.WidgetStore.add(spec)
        return org.json.JSONObject().put("ok", true).put("count", tv.gen.os.widgets.WidgetStore.all().size)
    }

    private fun widgetRemove(body: JSONObject): JSONObject {
        tv.gen.os.widgets.WidgetStore.remove(body.optString("id"))
        return org.json.JSONObject().put("ok", true).put("count", tv.gen.os.widgets.WidgetStore.all().size)
    }

    /** The bytes of a widget's picture, so a phone-made widget keeps its image on the TV. */
    private fun widgetImage(body: JSONObject): JSONObject {
        val hostId = body.optString("id")
        val b64 = body.optString("image")
        if (hostId.isEmpty() || b64.isEmpty()) return org.json.JSONObject().put("error", "bad image")
        val raw = runCatching { android.util.Base64.decode(b64, android.util.Base64.NO_WRAP) }.getOrNull()
            ?: return org.json.JSONObject().put("error", "bad image")
        // The bytes are an image the user chose on the phone; the store caps the file by kind.
        val probeSpec = tv.gen.os.widgets.WidgetStore.all().firstOrNull { it.id == hostId }
        if (probeSpec != null && probeSpec.kind != "ai" && probeSpec.imageFile.isEmpty()) {
            return org.json.JSONObject().put("error", "unknown widget")
        }
        val f = tv.gen.os.widgets.WidgetStore.imageFile(app ?: return org.json.JSONObject().put("error", "no context"), hostId)
        if (raw.size > 4 * 1024 * 1024) return org.json.JSONObject().put("error", "too big")
        f.writeBytes(raw)
        return org.json.JSONObject().put("ok", true)
    }

    private fun status(): JSONObject {
        val context = app
        val debugging = if (context == null) "UNKNOWN" else runCatching { Access.stand(context).name }.getOrDefault("UNKNOWN")
        return JSONObject().put("ok", true).put("name", name())
            .put("nowPlaying", tv.gen.os.core.Ecosystem.nowPlayingState())
            .put("version", BuildConfig.VERSION_NAME)
            .put("setupDone", runCatching { Os.store[Prefs.setupDone] }.getOrDefault(false))
            .put("adb", debugging)
            .put("memory", runCatching { Boost.memory().first }.getOrDefault(0L))
    }

    /**
     * Everything a phone needs to pair from a QR code on this TV, or null while the local
     * network is unavailable. Starts the token-protected HTTP listener on demand; this is the
     * owner scanning their own TV's screen, the same trust as the discovery prompt.
     */
    @JvmStatic
    fun link(): JSONObject? {
        val port = startHttp()
        val host = localAddress()?.hostAddress ?: return null
        if (port < 0 || token.isEmpty()) return null
        return JSONObject().put("host", host).put("port", port).put("token", token).put("name", name())
    }

    private fun open(body: JSONObject): JSONObject {
        val destination = body.optString("destination")
        require(destination in setOf("home", "cinema", "store", "settings", "control", "search", "profiles", "access")) { "destination" }
        main.post { HomeActivity.Companion.open(app ?: return@post, destination) }
        return JSONObject().put("ok", true)
    }

    private fun play(body: JSONObject): JSONObject {
        val url = body.optString("url")
        val title = body.optString("title", "Gen Cinema").take(200)
        require(url.length <= 8192 && validUrl(url)) { "url" }
        main.post { HomeActivity.Companion.openFilm(app ?: return@post, url, title) }
        // The other side of the link hears it at once: the phone knows what the TV is playing.
        tv.gen.os.core.Ecosystem.nowPlaying(title, url)
        tv.gen.os.core.Ecosystem.post("play", JSONObject().put("url", url).put("title", title))
        return JSONObject().put("ok", true)
    }

    /** The phone stopped casting: the TV goes home and its Now Playing clears everywhere. */
    private fun castStop(): JSONObject {
        tv.gen.os.core.Ecosystem.castStop()
        main.post { runCatching { HomeActivity.current?.stage?.home() } }
        return tv.gen.os.core.Ecosystem.nowPlayingState()
    }

    /** The event long poll: the phone holds the line and the TV answers the moment something happens. */
    private fun events(request: String): JSONObject {
        val since = request.substringAfter('?', "").split('&').firstOrNull { it.startsWith("since=") }
            ?.substringAfter('=')?.toLongOrNull() ?: 0L
        return tv.gen.os.core.Ecosystem.wait(since, 28_000)
    }

    /** The TV's own color balance page starts here too when the phone asks for it. */
    private fun calibrateStart(): JSONObject {
        main.post { HomeActivity.Companion.open(app ?: return@post, "calibrate") }
        tv.gen.os.core.Ecosystem.calibrationStart()
        return tv.gen.os.core.Ecosystem.calibrationState()
    }

    /** The phone measured a patch; the session advances and the next one is announced. */
    private fun calibrateSample(body: JSONObject): JSONObject {
        val index = body.optInt("index", -1)
        val rgb = intArrayOf(body.optInt("r"), body.optInt("g"), body.optInt("b"))
        val ok = tv.gen.os.core.Ecosystem.calibrationSample(index, rgb)
        return JSONObject().put("ok", ok)
    }

    private fun validUrl(value: String): Boolean = runCatching {
        val u = URL(value)
        (u.protocol == "http" || u.protocol == "https") && !u.host.isNullOrEmpty()
    }.getOrDefault(false)

    private fun readHead(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        var state = 0
        while (state < 4) {
            val b = input.read()
            if (b < 0 || out.size() > MAX_HEAD) throw IOException("bad request")
            out.write(b)
            state = if (b == (if (state % 2 == 0) 13 else 10)) state + 1 else if (b == 13) 1 else 0
        }
        return out.toString("UTF-8")
    }

    private fun reply(output: java.io.OutputStream, code: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray()
        val reason = if (code == 200) "OK" else if (code == 401) "Unauthorized" else if (code == 404) "Not Found" else "Bad Request"
        output.write(("HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n").toByteArray())
        output.write(bytes)
        output.flush()
    }

    private fun localAddress(): InetAddress? {
        try {
            for (n in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp || n.isLoopback || n.isPointToPoint) continue
                for (a in Collections.list(n.inetAddresses)) {
                    if (a is Inet4Address && a.isSiteLocalAddress) return a
                }
            }
        } catch (_: IOException) {
            // No usable local interface.
        }
        return null
    }
}
