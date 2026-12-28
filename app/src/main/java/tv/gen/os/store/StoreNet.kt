package tv.gen.os.store

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Strict HTTPS transport shared by F-Droid metadata, artwork and APK downloads. */
internal object StoreNet {
    private const val HOST = "f-droid.org"
    private const val MAX_REDIRECTS = 5

    /** OkHttp connects to these exact addresses but keeps the original host for SNI/cert checks. */
    private object PublicFdroidDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(HOST, ignoreCase = true)) throw UnknownHostException("non-F-Droid host")
            val addresses = try {
                InetAddress.getAllByName(hostname).toList()
            } catch (e: Exception) {
                throw UnknownHostException("F-Droid DNS failed: ${e.message}")
            }
            if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                throw UnknownHostException("non-public F-Droid DNS answer")
            }
            return addresses
        }
    }

    private val client = OkHttpClient.Builder()
        .dns(PublicFdroidDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Only the canonical origin is accepted; mirrors and user-info/port tricks are not origins. */
    fun isFdroidHttps(uri: URI): Boolean {
        val authority = uri.rawAuthority
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(HOST, ignoreCase = true) &&
            uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            (authority.equals(HOST, ignoreCase = true) || authority.equals("$HOST:443", ignoreCase = true))
    }

    /** Resolve every address, rather than trusting only the first DNS answer. */
    fun hasPublicFdroidAddress(uri: URI): Boolean {
        if (!isFdroidHttps(uri)) return false
        return try {
            PublicFdroidDns.lookup(uri.host).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    /** A single manual-request primitive; redirects are always revalidated by the caller. */
    fun get(uri: URI, accept: String): Response {
        if (!isFdroidHttps(uri)) throw IOException("F-Droid download must use its canonical HTTPS origin")
        val request = Request.Builder()
            .url(uri.toString())
            .header("User-Agent", "GenTvOs")
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .get()
            .build()
        return client.newCall(request).execute()
    }

    /** Download to a temporary file, verifying every redirect, byte count and optional SHA-256. */
    fun download(
        initial: String,
        destination: File,
        maxBytes: Long,
        accept: (URI) -> Boolean,
        expectedSize: Long = 0L,
        expectedSha256: String = "",
        isCancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): Long {
        require(maxBytes > 0)
        if (expectedSize < 0 || expectedSize > maxBytes) throw IOException("invalid expected download size")
        if (expectedSha256.isNotEmpty() && !expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) {
            throw IOException("invalid expected SHA-256")
        }
        var current = try {
            URI(initial).normalize()
        } catch (e: Exception) {
            throw IOException("invalid download address", e)
        }
        var redirects = 0
        var complete = false
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            while (true) {
                if (isCancelled()) throw IOException("download cancelled")
                if (!isFdroidHttps(current) || !accept(current)) throw IOException("unsafe F-Droid download address")
                val response = get(current, "*/*")
                try {
                    val code = response.code
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        if (redirects >= MAX_REDIRECTS) throw IOException("too many F-Droid redirects")
                        val location = response.header("Location") ?: throw IOException("redirect is missing")
                        current = current.resolve(location).normalize()
                        redirects++
                        continue
                    }
                    // Partial content and other 2xx responses are not complete repository objects.
                    if (code != 200) throw IOException("F-Droid download returned HTTP $code")
                    val body = response.body ?: throw IOException("F-Droid download returned an empty response")
                    val advertised = body.contentLength()
                    if (advertised > maxBytes || expectedSize > 0 && advertised > expectedSize ||
                        expectedSize > 0 && advertised >= 0 && advertised != expectedSize
                    ) {
                        throw IOException("download size does not match the signed metadata")
                    }
                    body.byteStream().buffered().use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var nextReport = 1024L * 1024
                            onProgress(0)
                            while (true) {
                                if (isCancelled()) throw IOException("download cancelled")
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                if (total > maxBytes - count || expectedSize > 0 && total > expectedSize - count) {
                                    throw IOException("download exceeds the verified size")
                                }
                                output.write(buffer, 0, count)
                                digest.update(buffer, 0, count)
                                total += count
                                if (total >= nextReport) {
                                    onProgress(total)
                                    nextReport = total + 1024L * 1024
                                }
                            }
                            output.flush()
                            onProgress(total)
                        }
                    }
                    val actualSha256 = if (expectedSha256.isEmpty()) "" else hex(digest.digest())
                    verifyDownload(total, actualSha256, expectedSize, expectedSha256)
                    complete = true
                    return total
                } finally {
                    response.close()
                }
            }
        } finally {
            if (!complete) destination.delete()
        }
    }

    internal fun verifyDownload(actualSize: Long, actualSha256: String, expectedSize: Long, expectedSha256: String) {
        if (expectedSize > 0 && actualSize != expectedSize) {
            throw IOException("download size does not match the signed metadata")
        }
        if (expectedSha256.isNotEmpty() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
            throw IOException("download SHA-256 does not match the signed metadata")
        }
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 255
            val b = bytes[1].toInt() and 255
            return !(a == 0 || a == 10 || a == 127 || a == 169 && b == 254 ||
                a == 172 && b in 16..31 || a == 192 && b == 168 ||
                a == 100 && b in 64..127 || a == 198 && (b == 18 || b == 19) || a >= 224)
        }
        if (bytes.size == 16) {
            // IPv4-mapped addresses must undergo the same IPv4 checks.
            if (bytes.copyOfRange(0, 10).all { it == 0.toByte() } &&
                bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
            ) {
                return isPublicAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
            val first = bytes[0].toInt() and 255
            val second = bytes[1].toInt() and 255
            if (first == 0xff || first == 0xfc || first == 0xfd ||
                first == 0xfe && (second and 0xc0) == 0x80
            ) return false
            // Unspecified and loopback have dedicated checks even on Android implementations
            // whose InetAddress convenience methods do not recognise every IPv6 form.
            if (bytes.all { it == 0.toByte() } ||
                bytes.copyOfRange(0, 15).all { it == 0.toByte() } && bytes[15] == 1.toByte()
            ) return false
        }
        return true
    }
}
