package tv.gen.os.store

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Small, strict HTTPS transport shared by F-Droid metadata and APK downloads. */
internal object StoreNet {
    private const val MAX_REDIRECTS = 5

    /** Only the canonical origin is accepted; mirrors and user-info/port tricks are not origins. */
    fun isFdroidHttps(uri: URI): Boolean {
        val authority = uri.rawAuthority
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("f-droid.org", ignoreCase = true) &&
            uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            (authority.equals("f-droid.org", ignoreCase = true) ||
                authority.equals("f-droid.org:443", ignoreCase = true))
    }

    /** Resolve every address, rather than trusting only the first DNS answer. */
    fun hasPublicFdroidAddress(uri: URI): Boolean {
        if (!isFdroidHttps(uri)) return false
        return try {
            val addresses = InetAddress.getAllByName(uri.host)
            addresses.isNotEmpty() && addresses.all { isPublic(it) }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Download to a temporary file. [accept] is called for the initial URI and every redirect;
     * the canonical-origin and public-DNS checks are always applied as well.
     */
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
        var connection: HttpsURLConnection? = null
        var complete = false
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            while (true) {
                if (isCancelled()) throw IOException("download cancelled")
                if (!accept(current) || !hasPublicFdroidAddress(current)) {
                    throw IOException("unsafe F-Droid download address")
                }
                val next = URL(current.toString()).openConnection() as? HttpsURLConnection
                    ?: throw IOException("F-Droid download must use HTTPS")
                connection?.disconnect()
                connection = next
                next.instanceFollowRedirects = false
                next.connectTimeout = 15_000
                next.readTimeout = 30_000
                next.setRequestProperty("User-Agent", "GenTvOs")
                next.setRequestProperty("Accept-Encoding", "identity")
                val code = next.responseCode
                if (code in 300..399) {
                    if (redirects >= MAX_REDIRECTS) throw IOException("too many F-Droid redirects")
                    val location = next.getHeaderField("Location") ?: throw IOException("redirect is missing")
                    current = current.resolve(location).normalize()
                    redirects++
                    continue
                }
                if (code !in 200..299) throw IOException("F-Droid download returned HTTP $code")
                val advertised = next.contentLengthLong
                if (advertised > maxBytes || expectedSize > 0 && advertised > expectedSize ||
                    expectedSize > 0 && advertised >= 0 && advertised != expectedSize
                ) {
                    throw IOException("download size does not match the signed metadata")
                }
                next.inputStream.buffered().use { input ->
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
                if (expectedSize > 0 && total != expectedSize) throw IOException("download size does not match the signed metadata")
                if (expectedSha256.isNotEmpty() && hex(digest.digest()) != expectedSha256.lowercase()) {
                    throw IOException("download SHA-256 does not match the signed metadata")
                }
                complete = true
                return total
            }
        } finally {
            connection?.disconnect()
            if (!complete) destination.delete()
        }
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 255
            val b = bytes[1].toInt() and 255
            return !(a == 0 || a == 10 || a == 127 || a == 169 && b == 254 ||
                a == 172 && b in 16..31 || a == 192 && b == 168 ||
                a == 100 && b in 64..127 || a == 198 && (b == 18 || b == 19) ||
                a >= 224)
        }
        if (bytes.size == 16) {
            // IPv4-mapped addresses must undergo the same IPv4 checks.
            if (bytes.copyOfRange(0, 10).all { it == 0.toByte() } &&
                bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
            ) {
                return isPublic(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
            val first = bytes[0].toInt() and 255
            val second = bytes[1].toInt() and 255
            if (first == 0xff || first == 0xfc || first == 0xfd ||
                first == 0xfe && (second and 0xc0) == 0x80
            ) return false
        }
        return true
    }
}
