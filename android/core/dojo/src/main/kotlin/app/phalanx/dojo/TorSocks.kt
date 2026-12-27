package app.phalanx.dojo

import okhttp3.Dns
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.security.SecureRandom
import javax.net.SocketFactory

/**
 * Sockets that can only connect to Tor. Adapted from Sentinel's TorIsolatedSocks (public domain).
 *
 * Every instance signs in to Tor with its own random name, which makes Tor give it its own circuits. So the Dojo,
 * Soroban and Dojo Bay can't be linked by circuit, and a retry with a new instance doesn't inherit a stuck one.
 *
 * Java's own SOCKS support takes such names only from a setting shared by the whole app, so the handshake is done here.
 */
internal class TorSocks(private val tor: InetSocketAddress) {
    private val name = randomHex(16)

    /** Only carries the host name to [socketFactory]. It never looks anything up. */
    val dns = object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(hostname, ByteArray(4)))
    }

    val socketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = TorSocket()
        override fun createSocket(host: String, port: Int) = refuse()
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = refuse()
        override fun createSocket(host: InetAddress, port: Int) = refuse()
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) = refuse()
        private fun refuse(): Nothing = throw SocketException("Connections go through Tor only")
    }

    private inner class TorSocket : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = endpoint as? InetSocketAddress ?: throw SocketException("Unsupported address")
            super.connect(tor, timeout)
            handshake(this, target.hostString, target.port)
        }
    }

    /** RFC 1928 and 1929: sign in by name, then ask for a connection to a host name. */
    private fun handshake(socket: Socket, host: String, port: Int) {
        val out = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())
        fun check(isRight: Boolean, what: String) {
            if (!isRight) throw SocketException("SOCKS: $what")
        }
        out.write(byteArrayOf(5, 1, 2))
        check(input.readUnsignedByte() == 5 && input.readUnsignedByte() == 2, "name refused")
        val user = name.toByteArray()
        out.write(byteArrayOf(1, user.size.toByte()) + user + byteArrayOf(1, 'x'.code.toByte()))
        input.readUnsignedByte()
        check(input.readUnsignedByte() == 0, "sign-in failed")
        val address = host.toByteArray(Charsets.US_ASCII)
        check(address.size <= 255, "host name too long")
        out.write(byteArrayOf(5, 1, 0, 3, address.size.toByte()) + address + byteArrayOf((port shr 8).toByte(), port.toByte()))
        check(input.readUnsignedByte() == 5, "bad reply")
        val reply = input.readUnsignedByte()
        check(reply == 0, "connection refused ($reply)")
        input.readUnsignedByte()
        val length = when (input.readUnsignedByte()) {
            1 -> 4
            3 -> input.readUnsignedByte()
            4 -> 16
            else -> throw SocketException("SOCKS: bad reply")
        }
        input.readFully(ByteArray(length + 2))
    }
}

private val random = SecureRandom()

internal fun randomHex(bytes: Int) = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }
