package tv.gen.os.phone

import android.util.Base64
import org.json.JSONObject
import tv.gen.os.R
import tv.gen.os.core.Os
import tv.gen.os.setup.Adb
import tv.gen.os.system.Secrets
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections

/** The phone's side of the local Gen TV OS link. No account or external relay is involved. */
object PhoneLink {
    const val DISCOVERY_PORT = 47637
    private const val PREFS = "phone-link"
    private const val DISCOVER = "GEN_TV_OS_DISCOVER_V1"
    private const val ADB_PORT = 5555

    data class TV(val host: String, val port: Int, val token: String, val name: String)

    private fun preferences() = Os.app.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    private fun tr(id: Int, vararg args: Any?): String = Os.localized(Os.app).getString(id, *args)

    var tv: TV?
        get() {
            val p = preferences()
            val host = p.getString("host", "") ?: return null
            val token = p.getString("token", "") ?: return null
            if (host.isEmpty() || token.isEmpty()) return null
            return TV(host, p.getInt("port", 47638), token, p.getString("name", "Gen TV") ?: "Gen TV")
        }
        private set(value) {
            preferences().edit().apply {
                if (value == null) clear() else putString("host", value.host).putInt("port", value.port)
                    .putString("token", value.token).putString("name", value.name)
            }.apply()
        }

    fun forget() {
        tv = null
    }

    /** The ADB address can differ from the companion HTTP port; remember it for remote keys. */
    fun adbAddress(fallback: TV? = tv): Pair<String, Int> {
        val p = preferences()
        val host = p.getString("adb.host", fallback?.host.orEmpty()).orEmpty()
        return host to p.getInt("adb.port", ADB_PORT)
    }

    fun rememberAdb(host: String, port: Int) {
        require(host.isNotBlank() && port in 1..65535) { tr(R.string.phone_link_adb_address) }
        preferences().edit().putString("adb.host", host.trim()).putInt("adb.port", port).apply()
    }

    /** A private key is generated once and sealed by Android Keystore; it is never sent to the TV. */
    fun adbKey(): ByteArray {
        val p = preferences()
        val old = p.getString("adb.key", "")
        Secrets.open(old)?.let { return Base64.decode(it, Base64.NO_WRAP) }
        return Adb.newKey().also {
            p.edit().putString("adb.key", Secrets.seal(Base64.encodeToString(it, Base64.NO_WRAP))).apply()
        }
    }

    private fun broadcasts(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        out += InetAddress.getByName("255.255.255.255")
        runCatching {
            for (n in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp || n.isLoopback) continue
                for (a in n.interfaceAddresses) a.broadcast?.let(out::add)
            }
        }
        return out.toList()
    }

    /**
     * Blocking discovery. The TV answers only after its owner accepts the prompt. The socket stays
     * open while the one-time response arrives, so no pairing code or camera is needed.
     */
    fun discover(timeoutMs: Int = 15_000): TV {
        DatagramSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(0))
            socket.soTimeout = 1000
            val message = DISCOVER.toByteArray()
            for (address in broadcasts()) {
                runCatching { socket.send(DatagramPacket(message, message.size, address, DISCOVERY_PORT)) }
            }
            val until = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < until) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                }
                val o = runCatching { JSONObject(String(packet.data, packet.offset, packet.length)) }.getOrNull() ?: continue
                if (o.optString("type") != "GEN_TV_OS_READY") continue
                val host = o.optString("address").ifEmpty { packet.address.hostAddress }
                val found = TV(host, o.optInt("port", 47638), o.optString("token"), o.optString("name", "Gen TV"))
                if (found.host.isEmpty() || found.token.isEmpty()) continue
                tv = found
                return found
            }
        }
        throw IOException(tr(R.string.phone_link_discovery))
    }

    fun connect(host: String, port: Int, token: String, name: String = "Gen TV"): TV {
        val clean = host.trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
        require(clean.isNotEmpty() && port in 1..65535 && token.isNotBlank()) { tr(R.string.phone_link_connection) }
        return TV(clean, port, token.trim(), name).also { tv = it }
    }

    /** Send a remote key through the phone's own ADB connection, never through the TV's shell. */
    fun sendKey(key: String, asking: () -> Unit) {
        val target = tv ?: throw IOException(tr(R.string.phone_link_no_tv))
        val code = when (key) {
            "DPAD_UP" -> 19
            "DPAD_DOWN" -> 20
            "DPAD_LEFT" -> 21
            "DPAD_RIGHT" -> 22
            "ENTER" -> 66
            "BACK" -> 4
            "HOME" -> 3
            "MENU" -> 82
            "MEDIA_PLAY_PAUSE" -> 85
            "MEDIA_STOP" -> 86
            "MEDIA_PLAY" -> 126
            "MEDIA_PAUSE" -> 127
            "VOLUME_UP" -> 24
            "VOLUME_DOWN" -> 25
            else -> throw IOException(tr(R.string.phone_link_unknown_key))
        }
        val (savedHost, port) = adbAddress(target)
        val host = savedHost.ifEmpty { target.host }
        Adb.connect(adbKey(), "Gen TV OS Phone", port, host = host, asking = { asking() }).use { adb ->
            adb.patience(30_000)
            val out = adb.shell("input keyevent $code")
            if (out.code != 0) throw IOException(out.text.take(300).ifEmpty { "ADB command failed" })
        }
    }

    /** Blocking HTTP request to the TV's token-protected local endpoint. The event long poll waits longer. */
    fun request(target: TV, method: String, path: String, body: JSONObject? = null, readMs: Int = 12_000): JSONObject {
        val connection = URL("http://${target.host}:${target.port}$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = readMs
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer ${target.token}")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException(tr(R.string.phone_link_http, code, text))
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}
