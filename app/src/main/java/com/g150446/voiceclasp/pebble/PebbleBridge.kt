package com.g150446.voiceclasp.pebble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred

/**
 * Talks to the Voice Clasp watchapp through the Core Pebble app's PebbleKit
 * Classic intents. No PebbleKit library: PebbleKit 4.0.1 registers its
 * receivers without RECEIVER_EXPORTED, which Android 14+ refuses at targetSdk 34+.
 *
 * The Core app relays AppMessages only while the watchapp runs, and asks the
 * user once to allow this app as the watchapp's companion.
 *
 * Independent of [com.g150446.voiceclasp.BleManager]: a voice-clasp-node and a
 * Pebble can be used side by side.
 */
internal class PebbleBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onMessage: (PebbleInbound) -> Unit,
) {
    private val _status = MutableStateFlow(PebbleStatus(PebbleLinkState.WATCH_DISCONNECTED))
    val status: StateFlow<PebbleStatus> = _status.asStateFlow()

    private val outbox = Channel<Map<Int, PebbleValue>>(Channel.UNLIMITED)
    private val pendingAcks = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val nextTransactionId = AtomicInteger(0)
    private var jobs = mutableListOf<Job>()
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_RECEIVE -> onAppMessage(intent)
                ACTION_RECEIVE_ACK -> completeAck(intent, acked = true)
                ACTION_RECEIVE_NACK -> completeAck(intent, acked = false)
            }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_RECEIVE)
            addAction(ACTION_RECEIVE_ACK)
            addAction(ACTION_RECEIVE_NACK)
        }
        // Exported: the broadcasts come from the Core Pebble app.
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        registered = true
        jobs += scope.launch(Dispatchers.IO) { sendLoop() }
        jobs += scope.launch(Dispatchers.IO) { pollWatchConnection() }
        Log.i(TAG, "Pebble bridge started")
    }

    fun stop() {
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
        jobs.forEach { it.cancel() }
        jobs.clear()
        pendingAcks.values.forEach { it.complete(false) }
        pendingAcks.clear()
        while (outbox.tryReceive().isSuccess) Unit
        _status.value = PebbleStatus(PebbleLinkState.DISABLED)
        Log.i(TAG, "Pebble bridge stopped")
    }

    /** Queues a message for the watch; dropped silently while the watchapp is not running. */
    fun send(message: Map<Int, PebbleValue>) {
        if (!registered) return
        outbox.trySend(message)
    }

    fun sendAll(messages: List<Map<Int, PebbleValue>>) = messages.forEach(::send)

    /** Asks the Core app to open the watchapp on the watch. */
    fun launchWatchApp() {
        context.sendBroadcast(Intent(ACTION_START).putExtra(EXTRA_UUID, PEBBLE_APP_UUID))
    }

    val isReady: Boolean get() = _status.value.state == PebbleLinkState.READY

    // --- Inbound ---

    private fun onAppMessage(intent: Intent) {
        val uuid = intent.uuidExtra()
        if (uuid != PEBBLE_APP_UUID) return
        val transactionId = intent.getIntExtra(EXTRA_TRANSACTION_ID, -1)
        // The watch times out unless every message is acked or nacked.
        val parsed = runCatching {
            parsePebbleMessage(decodePebbleDictionary(intent.getStringExtra(EXTRA_MSG_DATA)))
        }
        context.sendBroadcast(
            Intent(if (parsed.isSuccess) ACTION_ACK else ACTION_NACK)
                .putExtra(EXTRA_TRANSACTION_ID, transactionId)
        )
        val message = parsed.getOrElse {
            Log.w(TAG, "Unreadable Pebble message: ${it.message}")
            return
        }
        Log.i(TAG, "Pebble -> phone: $message")
        if (message is PebbleInbound.Hello) {
            if (!message.info.protocolCompatible) {
                Log.w(
                    TAG,
                    "Watchapp protocol ${message.info.protocolVersion} != $PEBBLE_PROTOCOL_VERSION; " +
                        "update voice-clasp-pebble or the app"
                )
            }
            _status.value = PebbleStatus(PebbleLinkState.READY, message.info)
        } else if (_status.value.state != PebbleLinkState.READY) {
            // A message proves the watchapp runs, even if its HELLO was lost.
            _status.value = _status.value.copy(state = PebbleLinkState.READY)
        }
        onMessage(message)
    }

    private fun completeAck(intent: Intent, acked: Boolean) {
        val transactionId = intent.getIntExtra(EXTRA_TRANSACTION_ID, -1)
        pendingAcks.remove(transactionId)?.complete(acked)
    }

    // --- Outbound ---

    private suspend fun sendLoop() {
        for (message in outbox) {
            if (_status.value.state != PebbleLinkState.READY) continue
            var attempt = 0
            while (scope.isActive) {
                val acked = sendOnce(message)
                if (acked == true) break
                attempt++
                if (acked == null || attempt > SEND_RETRIES) {
                    // No answer at all means the Core app is not relaying: the watchapp
                    // closed or the watch dropped. Wait for the next HELLO.
                    Log.w(TAG, "Pebble send failed (acked=$acked, attempts=$attempt); marking app not running")
                    markAppNotRunning()
                    break
                }
                delay(RETRY_DELAY_MS)
            }
        }
    }

    /** true = ACK, false = NACK, null = no answer within the timeout. */
    private suspend fun sendOnce(message: Map<Int, PebbleValue>): Boolean? {
        val transactionId = nextTransactionId.getAndIncrement() and 0xFF
        val deferred = CompletableDeferred<Boolean>()
        pendingAcks[transactionId] = deferred
        val intent = Intent(ACTION_SEND)
            .putExtra(EXTRA_UUID, PEBBLE_APP_UUID)
            .putExtra(EXTRA_TRANSACTION_ID, transactionId)
            .putExtra(EXTRA_MSG_DATA, encodePebbleDictionary(message))
        context.sendBroadcast(intent)
        val result = withTimeoutOrNull(ACK_TIMEOUT_MS) { deferred.await() }
        pendingAcks.remove(transactionId)
        return result
    }

    private fun markAppNotRunning() {
        val current = _status.value
        if (current.state == PebbleLinkState.READY) {
            _status.value = current.copy(state = PebbleLinkState.APP_NOT_RUNNING)
        }
    }

    // --- Watch connection ---

    private suspend fun pollWatchConnection() {
        while (scope.isActive) {
            val connected = withContext(Dispatchers.IO) { queryWatchConnected() }
            val current = _status.value
            val next = when {
                !connected -> PebbleStatus(PebbleLinkState.WATCH_DISCONNECTED, current.watch)
                current.state == PebbleLinkState.WATCH_DISCONNECTED ->
                    current.copy(state = PebbleLinkState.APP_NOT_RUNNING)
                else -> current
            }
            if (next != current) {
                Log.i(TAG, "Pebble link: ${current.state} -> ${next.state}")
                _status.value = next
            }
            if (next.state == PebbleLinkState.APP_NOT_RUNNING) {
                // Probe: a running watchapp answers with HELLO. Sent around the
                // queue because the queue only runs while READY.
                sendOnce(buildHelloRequestMessage())
            }
            delay(if (next.state == PebbleLinkState.READY) POLL_READY_MS else POLL_IDLE_MS)
        }
    }

    /**
     * Reads the PebbleKit state provider that the Core app (libpebble3) serves.
     * False when the Core app is missing, not yet initialised, or has no watch.
     */
    private fun queryWatchConnected(): Boolean = runCatching {
        context.contentResolver.query(STATE_URI, null, null, null, null)?.use { cursor ->
            cursor.moveToNext() && cursor.getInt(0) == 1
        } ?: false
    }.getOrElse {
        Log.d(TAG, "Pebble state provider unavailable: ${it.message}")
        false
    }

    private fun Intent.uuidExtra(): UUID? =
        @Suppress("DEPRECATION")
        (getSerializableExtra(EXTRA_UUID) as? UUID)
            ?: getStringExtra(EXTRA_UUID)?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private companion object {
        const val TAG = "PebbleBridge"

        const val ACTION_SEND = "com.getpebble.action.app.SEND"
        const val ACTION_RECEIVE = "com.getpebble.action.app.RECEIVE"
        const val ACTION_ACK = "com.getpebble.action.app.ACK"
        const val ACTION_NACK = "com.getpebble.action.app.NACK"
        const val ACTION_RECEIVE_ACK = "com.getpebble.action.app.RECEIVE_ACK"
        const val ACTION_RECEIVE_NACK = "com.getpebble.action.app.RECEIVE_NACK"
        const val ACTION_START = "com.getpebble.action.app.START"

        const val EXTRA_UUID = "uuid"
        const val EXTRA_TRANSACTION_ID = "transaction_id"
        const val EXTRA_MSG_DATA = "msg_data"

        val STATE_URI: Uri = Uri.parse("content://com.getpebble.android.provider.basalt/state")

        const val ACK_TIMEOUT_MS = 3_000L
        const val RETRY_DELAY_MS = 300L
        const val SEND_RETRIES = 2
        const val POLL_READY_MS = 15_000L
        const val POLL_IDLE_MS = 5_000L
    }
}
