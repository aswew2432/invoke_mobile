package com.invoke.mobile.data

import com.invoke.mobile.util.ServerUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Real-time events from InvokeAI's queue, delivered to a listener on the main thread. */
interface QueueEventListener {
    fun onQueueItemCompleted(batchId: String?, itemId: String?)
    fun onQueueItemFailed(batchId: String?, itemId: String?, errorMessage: String?)
    fun onQueueBusy()
    fun onConnectionChanged(connected: Boolean)
}

/**
 * Native Socket.IO client connected to InvokeAI's real event stream:
 * path `<base>/ws/socket.io`, handshake `auth: {token}`, subscribes to the default queue,
 * listens for `queue_item_status_changed` and related queue events.
 */
class QueueMonitor(
    private val server: ServerUrl,
    private val tokenProvider: () -> String?,
    private val client: OkHttpClient,
    private val listener: QueueEventListener,
) {
    private val connected = MutableStateFlow(false)
    private val started = AtomicBoolean(false)
    private var socket: io.socket.client.Socket? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var busyCheckJob: Job? = null

    val isConnected: Boolean get() = connected.value

    fun connect() {
        if (!started.compareAndSet(false, true)) return
        val token = tokenProvider()
        val options = io.socket.client.IO.Options().apply {
            path = server.socketPath()
            reconnection = true
            reconnectionDelay = 2000.0
            reconnectionDelayMax = 30000.0
            timeout = 20000.0
            auth = mapOf("token" to token)
        }
        val newSocket = io.socket.client.IO.socket(server.origin, options)
        socket = newSocket
        newSocket.on(io.socket.client.Manager.EVENT_CONNECT) {
            scope.launch { connected.value = true; listener.onConnectionChanged(true) }
            newSocket.emit("subscribe_queue", JSONObject().put("queue_id", DEFAULT_QUEUE_ID))
            checkBusy()
        }
        newSocket.on(io.socket.client.Manager.EVENT_DISCONNECT) {
            scope.launch { connected.value = false; listener.onConnectionChanged(false) }
        }
        newSocket.on(io.socket.client.Manager.EVENT_CONNECT_ERROR) {
            scope.launch { connected.value = false; listener.onConnectionChanged(false) }
        }
        newSocket.on("queue_item_status_changed") { args -> handleStatusChanged(args) }
        newSocket.on("invocation_started") { scope.launch { listener.onQueueBusy() } }
        newSocket.on("batch_enqueued") { scope.launch { listener.onQueueBusy() } }
        newSocket.connect()
    }

    private fun handleStatusChanged(args: Array<Any>) {
        val payload = args.firstOrNull() as? JSONObject ?: return
        val status = payload.optString("status")
        val itemId = if (payload.has("item_id") && !payload.isNull("item_id")) payload.optString("item_id") else null
        val batchId = if (payload.has("batch_id") && !payload.isNull("batch_id")) payload.optString("batch_id") else null
        val errorMessage = if (payload.has("error_message") && !payload.isNull("error_message")) {
            payload.optString("error_message")
        } else null
        scope.launch {
            when (status) {
                STATUS_COMPLETED -> listener.onQueueItemCompleted(batchId, itemId)
                STATUS_FAILED -> listener.onQueueItemFailed(batchId, itemId, errorMessage)
                STATUS_IN_PROGRESS, STATUS_WAITING, STATUS_PENDING -> listener.onQueueBusy()
            }
            checkBusy()
        }
    }

    /** Uses the real REST API to know whether the queue is still busy after a terminal event. */
    private fun checkBusy() {
        busyCheckJob?.cancel()
        busyCheckJob = scope.launch(Dispatchers.IO) {
            val request = Request.Builder()
                .url(server.apiUrl("api/v1/queue/$DEFAULT_QUEUE_ID/active_ids"))
                .get()
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    val busy = response.isSuccessful && body.trim() != "[]"
                    listener.let { if (busy) it.onQueueBusy() }
                }
            } catch (_: Exception) {
                // Network hiccup: keep current state; Socket.IO will reconnect.
            }
        }
    }

    fun disconnect() {
        if (!started.compareAndSet(true, false)) return
        socket?.let { s ->
            runCatching {
                s.off("*")
                s.disconnect()
                s.close()
            }
        }
        socket = null
        scope.launch { connected.value = false }
    }

    companion object {
        const val DEFAULT_QUEUE_ID = "default"
        const val STATUS_PENDING = "pending"
        const val STATUS_IN_PROGRESS = "in_progress"
        const val STATUS_WAITING = "waiting"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELED = "canceled"
    }
}
