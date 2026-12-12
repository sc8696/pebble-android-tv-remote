package com.pebbletvremote

import android.content.Context
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

class WrongCodeException : Exception("That code doesn't match the one on the TV")

/**
 * Pairs this phone with an Android TV (port 6467). [start] makes the TV show a 6 character code,
 * [finish] sends back what the user typed. Both block, so call them off the main thread.
 */
class Pairing(private val context: Context, private val host: String) : Closeable {
    private val socket = Identity.sslContext(context).socketFactory.createSocket() as SSLSocket

    fun start() {
        socket.connect(InetSocketAddress(host, 6467), 5000)
        socket.soTimeout = 10_000
        socket.startHandshake()
        send(10, Pb().str(1, "atvremote").str(2, "Pebble Android TV remote"))
        expect(11)
        send(20, Pb().msg(1, hexEncoding()).int(3, ROLE_INPUT))
        expect(20)
        send(30, Pb().msg(1, hexEncoding()).int(2, ROLE_INPUT))
        expect(31)
    }

    fun finish(code: String) {
        val c = code.trim().uppercase()
        if (c.length != 6 || c.any { it !in "0123456789ABCDEF" }) throw WrongCodeException()

        // The secret is a hash of both public keys plus the last 4 characters of the code.
        // The first 2 characters of the code are the first byte of that hash, so a typo can be caught here.
        val client = Identity.cert(context).publicKey as RSAPublicKey
        val server = (socket.session.peerCertificates[0] as X509Certificate).publicKey as RSAPublicKey
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update(client.modulus.unsignedBytes())
        sha.update(client.publicExponent.unsignedBytes())
        sha.update(server.modulus.unsignedBytes())
        sha.update(server.publicExponent.unsignedBytes())
        sha.update(c.substring(2).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val secret = sha.digest()
        if (secret[0] != c.substring(0, 2).toInt(16).toByte()) throw WrongCodeException()

        send(40, Pb().bytes(1, secret))
        expect(41)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private fun send(field: Int, body: Pb) {
        socket.outputStream.writeMsg(Pb().int(1, PROTOCOL_VERSION).int(2, STATUS_OK).msg(field, body))
    }

    private fun expect(field: Int) {
        val msg = socket.inputStream.readMsg()
        val status = msg.int(2).toInt()
        if (status != STATUS_OK) throw IOException("The TV refused pairing (status $status)")
        if (!msg.has(field)) throw IOException("Unexpected reply from the TV")
    }

    private fun hexEncoding() = Pb().int(1, ENCODING_HEX).int(2, 6)

    private fun BigInteger.unsignedBytes(): ByteArray {
        val bytes = toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private companion object {
        const val PROTOCOL_VERSION = 2
        const val STATUS_OK = 200
        const val ENCODING_HEX = 3
        const val ROLE_INPUT = 1
    }
}
