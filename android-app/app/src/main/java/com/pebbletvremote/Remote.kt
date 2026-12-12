package com.pebbletvremote

import android.content.Context
import android.util.Log
import java.io.IOException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException

/** Keeps one connection per TV. All network work runs on one background thread, in order. */
object Remote {
    const val CONNECTED = "Connected"

    private val executor = Executors.newSingleThreadExecutor()
    private val connections = HashMap<String, TvConnection>()

    /** Connects if needed and reports the result (on a background thread). */
    fun connect(context: Context, tv: Tv, onStatus: (String) -> Unit) {
        val app = context.applicationContext
        executor.execute { onStatus(statusOf { connection(app, tv) }) }
    }

    fun press(context: Context, tv: Tv, keyCode: Int, onStatus: (String) -> Unit) {
        val app = context.applicationContext
        executor.execute { onStatus(statusOf { sendKey(app, tv, keyCode) }) }
    }

    fun closeAll() = executor.execute {
        connections.values.forEach { it.close() }
        connections.clear()
    }

    private fun sendKey(context: Context, tv: Tv, keyCode: Int) {
        val existing = connections[tv.id]
        if (existing != null && existing.isOpen && existing.host == tv.host) {
            try {
                existing.sendKey(keyCode)
                return
            } catch (e: IOException) {
                existing.close()  // died quietly, try again with a new connection
            }
        }
        connection(context, tv).sendKey(keyCode)
    }

    private fun connection(context: Context, tv: Tv): TvConnection {
        connections[tv.id]?.let { if (it.isOpen && it.host == tv.host) return it else it.close() }
        return TvConnection(context, tv.host).also {
            it.open()
            connections[tv.id] = it
        }
    }

    private fun statusOf(block: () -> Unit): String = try {
        block()
        CONNECTED
    } catch (e: SSLException) {
        Log.w("Remote", "TV refused us", e)
        "Not paired. Pair it in the phone app."
    } catch (e: Exception) {
        Log.w("Remote", "TV error", e)
        "Can't reach the TV"
    }
}
