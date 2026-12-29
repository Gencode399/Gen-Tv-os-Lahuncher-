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
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** A real network/availability failure; unlike policy failures, display may use a stale cache. */
internal class TransportException : IOException {
    constructor(message: String) : super(message)
    constructor(cause: IOException) : super(cause)
}

/** Origin, redirect, HTTP, size or hash policy violation; stale cache must never hide it. */
internal class UnsafeDownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Strict HTTPS transport shared by F-Droid metadata, artwork and APK downloads. */
internal object StoreNet {
    private const val HOST = "f-droid.org"
    private const val MAX_REDIRECTS = 5
    private const val MAX_DOWNLOAD_ATTEMPTS = 3

    /** OkHttp connects to these exact addresses but keeps the original host for SNI/cert checks. */
    private object PublicFdroidDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(HOST, ignoreCase = true)) throw UnsafeDownloadException("non-F-Droid host")
            val addresses = try {
                InetAddress.getAllByName(hostname).toList()
            } catch (e: Exception) {
                throw UnknownHostException("F-Droid DNS failed: ${e.message}")
            }
            if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                throw UnsafeDownloadException("non-public F-Droid DNS answer")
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
        if (!isFdroidHttps(uri)) throw UnsafeDownloadException("F-Droid download must use its canonical HTTPS origin")
        val request = Request.Builder()
            .url(uri.toString())
            .header("User-Agent", "GenTvOs")
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .get()
            .build()
        return try {
            client.newCall(request).execute()
        } catch (e: UnsafeDownloadException) {
            throw e
        } catch (e: IOException) {
            throw classifyFailure(e)
        }
    }

    /** Network availability may use a display cache; TLS and policy failures may not. */
    internal fun classifyFailure(error: IOException): IOException {
        findPolicyFailure(error)?.let { return it }
        var current: Throwable? = error
        var depth = 0
        while (depth++ < 16) {
            val failure = current ?: break
            if (failure is SSLException || failure is CertificateException) {
                return UnsafeDownloadException("F-Droid TLS/certificate verification failed", error)
            }
            current = failure.cause
        }
        return if (error is TransportException) error else TransportException(error)
    }

    /** Preserve a policy failure even if an OkHttp connection layer wrapped it. */
    internal fun findPolicyFailure(error: Throwable): UnsafeDownloadException? {
        var current: Throwable? = error
        repeat(16) {
            val failure = current
            if (failure is UnsafeDownloadException) return failure
            current = failure?.cause ?: return null
        }
        return null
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
        if (expectedSize < 0 || expectedSize > maxBytes) throw UnsafeDownloadException("invalid expected download size")
        if (expectedSha256.isNotEmpty() && !expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) {
            throw UnsafeDownloadException("invalid expected SHA-256")
        }
        var attempts = 0
        while (true) {
            attempts++
            try {
                return downloadOnce(initial, destination, maxBytes, accept, expectedSize, expectedSha256, isCancelled, onProgress)
            } catch (e: TransportException) {
                // A repository hiccup or a stream cut mid-download: every attempt starts from
                // byte zero and must pass the very same size and hash verification. Policy,
                // TLS and metadata mismatches are UnsafeDownloadException and stay fatal.
                if (attempts >= MAX_DOWNLOAD_ATTEMPTS || isCancelled()) throw e
                destination.delete()
                try {
                    Thread.sleep(1200L * attempts)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
    }

    /** One complete attempt, from the first request to the final hash check. */
    private fun downloadOnce(
        initial: String,
        destination: File,
        maxBytes: Long,
        accept: (URI) -> Boolean,
        expectedSize: Long,
        expectedSha256: String,
        isCancelled: () -> Boolean,
        onProgress: (Long) -> Unit,
    ): Long {
        var current = try {
            URI(initial).normalize()
        } catch (e: Exception) {
            throw UnsafeDownloadException("invalid download address", e)
        }
        var redirects = 0
        var complete = false
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            while (true) {
                if (isCancelled()) throw UnsafeDownloadException("download cancelled")
                if (!isFdroidHttps(current) || !accept(current)) throw UnsafeDownloadException("unsafe F-Droid download address")
                val response = get(current, "*/*")
                try {
                    val code = response.code
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        if (redirects >= MAX_REDIRECTS) throw UnsafeDownloadException("too many F-Droid redirects")
                        val location = response.header("Location") ?: throw UnsafeDownloadException("redirect is missing")
                        current = try {
                            current.resolve(location).normalize()
                        } catch (e: Exception) {
                            throw UnsafeDownloadException("invalid F-Droid redirect", e)
                        }
                        redirects++
                        continue
                    }
                    // A temporary repository failure may use a display cache; client/policy errors may not.
                    if (code in 500..599) throw TransportException("F-Droid download returned HTTP $code")
                    // Partial content and other 2xx responses are not complete repository objects.
                    if (code != 200) throw UnsafeDownloadException("F-Droid download returned HTTP $code")
                    val body = response.body ?: throw UnsafeDownloadException("F-Droid download returned an empty response")
                    val advertised = body.contentLength()
                    if (advertised > maxBytes || expectedSize > 0 && advertised > expectedSize ||
                        expectedSize > 0 && advertised >= 0 && advertised != expectedSize
                    ) {
                        throw UnsafeDownloadException("download size does not match the signed metadata")
                    }
                    body.byteStream().buffered().use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var nextReport = 1024L * 1024
                            onProgress(0)
                            while (true) {
                                if (isCancelled()) throw UnsafeDownloadException("download cancelled")
                                val count = try {
                                    input.read(buffer)
                                } catch (e: IOException) {
                                    throw classifyFailure(e)
                                }
                                if (count < 0) break
                                if (count == 0) continue
                                if (total > maxBytes - count || expectedSize > 0 && total > expectedSize - count) {
                                    throw UnsafeDownloadException("download exceeds the verified size")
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
            throw UnsafeDownloadException("download size does not match the signed metadata")
        }
        if (expectedSha256.isNotEmpty() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
            throw UnsafeDownloadException("download SHA-256 does not match the signed metadata")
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
            val c = bytes[2].toInt() and 255
            return !(a == 0 || a == 10 || a == 127 || a == 169 && b == 254 ||
                a == 172 && b in 16..31 || a == 192 && b == 168 ||
                a == 100 && b in 64..127 || a == 198 && (b == 18 || b == 19) ||
                a == 192 && b == 0 && (c == 0 || c == 2) ||
                a == 192 && b == 88 && c == 99 ||
                a == 198 && b == 51 && c == 100 || a == 203 && b == 0 && c == 113 || a >= 224)
        }
        if (bytes.size == 16) {
            // IPv4-mapped and deprecated IPv4-compatible forms inherit every IPv4 rule.
            if (bytes.copyOfRange(0, 10).all { it == 0.toByte() } &&
                bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()
            ) {
                return isPublicAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
            if (bytes.copyOfRange(0, 12).all { it == 0.toByte() }) {
                return isPublicAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
            }
            fun word(index: Int) = ((bytes[index * 2].toInt() and 255) shl 8) or (bytes[index * 2 + 1].toInt() and 255)
            val first = word(0)
            // IANA global unicast is currently 2000::/3. This also excludes unspecified,
            // loopback, unique-local, link/site-local, multicast, NAT64 and discard-only space.
            if ((first and 0xe000) != 0x2000) return false
            val second = word(1)
            if ((first == 0x2001 && (second and 0xfe00) == 0) || // 2001::/23 protocol assignments
                (first == 0x2001 && second == 0x0db8) || // 2001:db8::/32 documentation
                first == 0x2002 || // 6to4 can embed a private IPv4 address
                (first == 0x3fff && (second and 0xf000) == 0) // 3fff::/20 documentation
            ) return false
        }
        return true
    }
}
