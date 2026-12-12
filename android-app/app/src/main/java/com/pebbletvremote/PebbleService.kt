package com.pebbletvremote

import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.client.DefaultPebbleSender
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * Gets gestures from the watch app (through the Pebble phone app) and sends them to the chosen TV.
 *
 * Watch -> phone: {cmd: "list"}, {cmd: "select", tv}, {cmd: one of [KEYS], tv}
 * Phone -> watch: {count, names} (names joined by newlines), {status}
 */
class PebbleService : BasePebbleListenerService() {
    private lateinit var sender: DefaultPebbleSender
    private val sendLock = Mutex()
    private var lastStatus: String? = null

    override fun onCreate() {
        super.onCreate()
        sender = DefaultPebbleSender(this)
    }

    override fun onDestroy() {
        sender.close()
        super.onDestroy()
    }

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier
    ): ReceiveResult {
        if (watchappUUID != WATCH_APP) return ReceiveResult.Ack
        val cmd = data[KEY_CMD]?.value as? String ?: return ReceiveResult.Ack
        val tvs = TvStore.load(this).take(MAX_TVS)

        if (cmd == "list") {
            val reply = mutableMapOf<UInt, PebbleDictionaryItem>(KEY_COUNT to PebbleDictionaryItem.Int32(tvs.size))
            if (tvs.isNotEmpty()) {
                reply[KEY_NAMES] = PebbleDictionaryItem.Text(tvs.joinToString("\n") { it.name.replace('\n', ' ').take(24) })
            }
            sendToWatch(reply)
            return ReceiveResult.Ack
        }

        val tv = tvs.getOrNull(data[KEY_TV].asInt() ?: -1) ?: return ReceiveResult.Ack
        if (cmd == "select") {
            Remote.connect(this, tv) { showStatus(it, force = true) }
        } else {
            val key = KEYS[cmd] ?: return ReceiveResult.Ack
            Remote.press(this, tv, key) { showStatus(it) }
        }
        return ReceiveResult.Ack
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WATCH_APP) Remote.closeAll()
    }

    // Runs on the Remote thread. Only changes go to the watch, so a run of swipes doesn't flood it.
    private fun showStatus(text: String, force: Boolean = false) {
        if (!force && text == lastStatus) return
        lastStatus = text
        sendToWatch(mapOf(KEY_STATUS to PebbleDictionaryItem.Text(text)))
    }

    private fun sendToWatch(data: PebbleDictionary) {
        coroutineScope.launch { sendLock.withLock { sender.sendDataToPebble(WATCH_APP, data) } }
    }

    private fun PebbleDictionaryItem?.asInt(): Int? = when (this) {
        is PebbleDictionaryItem.Int32 -> value
        is PebbleDictionaryItem.UInt32 -> value.toInt()
        else -> null
    }

    private companion object {
        val WATCH_APP: UUID = UUID.fromString("6e4dfb87-7da8-4c4e-b197-47c22b744dae")
        const val MAX_TVS = 16

        // Message keys: 10000 + position in messageKeys in watch-app/package.json
        const val KEY_CMD = 10000u
        const val KEY_TV = 10001u
        const val KEY_COUNT = 10002u
        const val KEY_NAMES = 10003u
        const val KEY_STATUS = 10004u

        // Android key codes
        val KEYS = mapOf(
            "up" to 19, "down" to 20, "left" to 21, "right" to 22, "ok" to 23,
            "volup" to 24, "voldown" to 25, "home" to 3, "back" to 4,
        )
    }
}
