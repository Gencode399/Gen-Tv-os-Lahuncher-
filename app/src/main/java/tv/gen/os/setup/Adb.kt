package tv.gen.os.setup

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * Speaks to the TV's own debugging service, the way a computer would. Nothing gets past Android here:
 * the user turns debugging on, and the TV itself asks whether to allow this key. Has no Android
 * dependency (see tools/check_adb.py).
 */
class Adb private constructor(private val socket: Socket) : Closeable {
    /** Debugging is on, but not at an address on this TV: some only offer it to a cable or by pairing. */
    class Closed : IOException("no debugging port")

    /** The TV asked and got a no, or no answer. */
    class Refused : IOException("not allowed")

    class Out(val text: String, val code: Int)

    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()
    private var streams = 0

    private class Packet(val command: Int, val a: Int, val b: Int, val data: ByteArray)

    private fun send(command: Int, a: Int, b: Int, data: ByteArray = ByteArray(0)) {
        val sum = data.sumOf { it.toInt() and 0xff }
        val head = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        head.putInt(command).putInt(a).putInt(b).putInt(data.size).putInt(sum).putInt(command.inv()).put(data)
        output.write(head.array())
        output.flush()
    }

    private fun receive(): Packet {
        val head = ByteArray(24)
        input.readFully(head)
        val h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val command = h.getInt()
        val a = h.getInt()
        val b = h.getInt()
        val size = h.getInt()
        h.getInt()
        if (h.getInt() != command.inv() || size !in 0..MOST * 64) throw IOException("not a debugging service")
        return Packet(command, a, b, ByteArray(size).also { input.readFully(it) })
    }

    private fun enter(key: RSAPrivateCrtKey, name: String, asking: (Closeable) -> Unit) {
        send(CNXN, 0x01000000, MOST, "host::\u0000".toByteArray())
        var tries = 0
        while (true) {
            val p = try {
                receive()
            } catch (e: SocketTimeoutException) {
                throw if (tries > 1) Refused() else e
            }
            when (p.command) {
                CNXN -> return
                // Only the paired, encrypted kind of debugging is on.
                STLS -> throw Closed()
                AUTH -> when (tries++) {
                    0 -> send(AUTH, 2, 0, sign(key, p.data))
                    1 -> {
                        asking(this)
                        socket.soTimeout = 120_000
                        send(AUTH, 3, 0, (Base64.getEncoder().encodeToString(public(key)) + " $name\u0000").toByteArray())
                    }
                    else -> throw Refused()
                }
            }
        }
    }

    /** Blocking. Runs one command as the shell user. */
    fun shell(command: String): Out {
        val id = ++streams
        send(OPEN, id, 0, "shell:$command 2>&1; echo \"#\$?\"\u0000".toByteArray())
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val p = receive()
            if (p.b != id) continue
            if (p.command == WRTE) {
                out.write(p.data)
                send(OKAY, id, p.a)
            } else if (p.command == CLSE) {
                send(CLSE, id, p.a)
                break
            }
        }
        val all = out.toString("UTF-8").trim()
        return Out(all.substringBeforeLast('#').trim(), all.substringAfterLast('#', "").trim().toIntOrNull() ?: -1)
    }

    /** How long a command may stay silent. */
    fun patience(ms: Int) {
        socket.soTimeout = ms
    }

    override fun close() = socket.close()

    companion object {
        private const val MOST = 4096
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val CLSE = 0x45534c43
        private const val WRTE = 0x45545257
        private const val STLS = 0x534c5453

        /**
         * Blocking. [asking] is called when the device shows its question; closing what it gets ends
         * the wait. The TV uses the default loopback address; the phone passes its TV's LAN address.
         * Network ADB is plain TCP, so it is only offered on a trusted home network.
         */
        fun connect(
            key: ByteArray, name: String, port: Int = 5555, asking: (Closeable) -> Unit = {},
            host: String = "127.0.0.1",
        ): Adb {
            val s = Socket()
            try {
                s.connect(InetSocketAddress(host, port), 3000)
            } catch (e: IOException) {
                s.close()
                throw Closed()
            }
            s.soTimeout = 10_000
            s.tcpNoDelay = true
            val adb = Adb(s)
            try {
                adb.enter(KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(key)) as RSAPrivateCrtKey, name, asking)
            } catch (e: Throwable) {
                s.close()
                throw e
            }
            return adb
        }

        fun newKey(): ByteArray = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private.encoded

        /** The token stands in for a SHA-1 hash, so it is signed without hashing it again. */
        private fun sign(key: RSAPrivateCrtKey, token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
            initSign(key)
            update(byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14))
            update(token)
            sign()
        }

        /** Android's own form of an RSA key: words of 32 bits with the numbers Montgomery arithmetic needs. */
        fun public(key: RSAPrivateCrtKey): ByteArray {
            val n = key.modulus
            val word = BigInteger.ONE.shiftLeft(32)
            val b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(64).putInt(word.subtract(n.modInverse(word)).toInt())
            for (v in listOf(n, BigInteger.ONE.shiftLeft(4096).mod(n))) {
                val big = v.toByteArray()
                for (i in 0 until 256) b.put(if (i < big.size) big[big.size - 1 - i] else 0)
            }
            return b.putInt(key.publicExponent.toInt()).array()
        }
    }
}
