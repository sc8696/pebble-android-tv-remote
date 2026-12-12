package com.pebbletvremote

import android.content.Context
import android.util.Log
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Remote control session with one paired TV (port 6466). The TV pings every 5 seconds and drops us
 * if we don't answer, so a background thread keeps answering until the connection closes.
 */
class TvConnection(context: Context, val host: String) {
    private val socket = Identity.sslContext(context).socketFactory.createSocket() as SSLSocket
    private var features = FEATURES

    @Volatile
    var isOpen = false
        private set

    /** Blocks until the TV is ready for keys. An SSLException here means the TV doesn't know us: pair again. */
    fun open() {
        try {
            socket.connect(InetSocketAddress(host, 6466), 5000)
            socket.soTimeout = 16_000
            socket.startHandshake()
            while (true) {
                val msg = socket.inputStream.readMsg()
                handle(msg)
                if (msg.has(REMOTE_START)) break
            }
        } catch (e: Exception) {
            close()
            throw e
        }
        isOpen = true
        thread(isDaemon = true, name = "tv-$host") { readLoop() }
    }

    fun sendKey(keyCode: Int) = send(Pb().msg(KEY_INJECT, Pb().int(1, keyCode).int(2, DIRECTION_SHORT)))

    fun close() {
        isOpen = false
        runCatching { socket.close() }
    }

    private fun readLoop() {
        try {
            while (true) handle(socket.inputStream.readMsg())
        } catch (e: Exception) {
            if (isOpen) Log.i(TAG, "Connection to $host closed: $e")
        } finally {
            close()
        }
    }

    private fun handle(msg: PbMsg) {
        when {
            msg.has(CONFIGURE) -> {
                features = msg.msg(CONFIGURE).int(1).toInt() and FEATURES
                val device = Pb().str(1, "Pebble").str(2, "Pebble Android TV remote").int(3, 1).str(4, "1")
                    .str(5, "atvremote").str(6, "1.0.0")
                send(Pb().msg(CONFIGURE, Pb().int(1, features).msg(2, device)))
            }
            msg.has(SET_ACTIVE) -> send(Pb().msg(SET_ACTIVE, Pb().int(1, features)))
            msg.has(PING_REQUEST) -> send(Pb().msg(PING_RESPONSE, Pb().int(1, msg.msg(PING_REQUEST).int(1))))
            msg.has(ERROR) -> Log.w(TAG, "TV $host reported an error")
        }
    }

    @Synchronized
    private fun send(msg: Pb) = socket.outputStream.writeMsg(msg)

    private companion object {
        const val TAG = "TvConnection"

        // RemoteMessage fields
        const val CONFIGURE = 1
        const val SET_ACTIVE = 2
        const val ERROR = 3
        const val PING_REQUEST = 8
        const val PING_RESPONSE = 9
        const val KEY_INJECT = 10
        const val REMOTE_START = 40

        const val DIRECTION_SHORT = 3

        // Feature flags: ping, keys, power, volume, app links
        const val FEATURES = 1 or 2 or 32 or 64 or 512
    }
}
