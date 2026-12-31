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

    /** Live generation progress (socket event `invocation_progress`); percentage is 0..1 or null. */
    fun onGenerationProgress(batchId: String?, itemId: String?, message: String?, percentage: Double?, previewDataUrl: String?) {}

    /** A decoded output image (socket event `invocation_complete` → result.image.image_name). */
    fun onGenerationImage(batchId: String?, itemId: String?, imageName: String) {}

    /** Fired when the TLS handshake to the server fails (e.g. an untrusted Caddy root CA). */
    fun onCertificateProblem(detail: String?)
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
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            kotlinx.coroutines.CoroutineExceptionHandler { _, _ ->
                // Socket event callbacks must never crash the process.
            }
    )
    private var busyCheckJob: Job? = null

    val isConnected: Boolean get() = connected.value

    fun connect() {
        if (!started.compareAndSet(false, true)) return
        try {
            startSocket()
        } catch (e: Exception) {
            // Socket creation/option validation must never crash the app.
            started.set(false)
            scope.launch {
                if (com.invoke.mobile.util.CertIssues.isCertificateFailure(e)) {
                    listener.onCertificateProblem(e.message ?: e.javaClass.simpleName)
                }
                listener.onConnectionChanged(false)
            }
        }
    }

    private fun startSocket() {
        val token = tokenProvider()
        val options = io.socket.client.IO.Options().apply {
            path = server.socketPath()
            reconnection = true
            reconnectionDelay = 2000L
            reconnectionDelayMax = 30000L
            timeout = 20000L
            auth = mapOf("token" to token)
        }
        val newSocket = io.socket.client.IO.socket(server.origin, options)
        socket = newSocket
        newSocket.on(io.socket.client.Socket.EVENT_CONNECT) {
            scope.launch { connected.value = true; listener.onConnectionChanged(true) }
            newSocket.emit("subscribe_queue", JSONObject().put("queue_id", DEFAULT_QUEUE_ID))
            checkBusy()
        }
        newSocket.on(io.socket.client.Socket.EVENT_DISCONNECT) {
            scope.launch { connected.value = false; listener.onConnectionChanged(false) }
        }
        newSocket.on(io.socket.client.Socket.EVENT_CONNECT_ERROR) { args ->
            scope.launch {
                connected.value = false
                val error = args.firstOrNull() as? Throwable
                if (com.invoke.mobile.util.CertIssues.isCertificateFailure(error)) {
                    listener.onCertificateProblem(error?.message ?: "TLS handshake failed")
                }
                listener.onConnectionChanged(false)
            }
        }
        newSocket.on("queue_item_status_changed") { args -> handleStatusChanged(args) }
        newSocket.on("invocation_started") { scope.launch { listener.onQueueBusy() } }
        newSocket.on("batch_enqueued") { scope.launch { listener.onQueueBusy() } }
        newSocket.on("invocation_progress") { args -> handleInvocationProgress(args) }
        newSocket.on("invocation_complete") { args -> handleInvocationComplete(args) }
        newSocket.connect()
    }

    /** invocation_progress (events_common.py:160): message, percentage 0..1 and a live preview dataURL. */
    private fun handleInvocationProgress(args: Array<Any>) {
        try {
            val payload = args.firstOrNull() as? JSONObject ?: return
            val batchId = if (payload.has("batch_id") && !payload.isNull("batch_id")) payload.optString("batch_id") else null
            val itemId = if (payload.has("item_id") && !payload.isNull("item_id")) payload.optString("item_id") else null
            val message = payload.optString("message")
            val percentage = if (payload.has("percentage") && !payload.isNull("percentage")) payload.optDouble("percentage") else null
            val image = payload.optJSONObject("image")
            val dataUrl = image?.optString("dataURL").takeUnless { it.isNullOrBlank() }
            scope.launch { listener.onGenerationProgress(batchId, itemId, message, percentage, dataUrl) }
        } catch (_: Exception) {
            // Malformed payloads must never crash the app.
        }
    }

    /** invocation_complete (events_common.py:234): result.image.image_name for image outputs. */
    private fun handleInvocationComplete(args: Array<Any>) {
        try {
            val payload = args.firstOrNull() as? JSONObject ?: return
            val batchId = if (payload.has("batch_id") && !payload.isNull("batch_id")) payload.optString("batch_id") else null
            val itemId = if (payload.has("item_id") && !payload.isNull("item_id")) payload.optString("item_id") else null
            val result = payload.optJSONObject("result")
            val imageName = result?.optJSONObject("image")?.optString("image_name")
            if (!imageName.isNullOrBlank()) {
                scope.launch { listener.onGenerationImage(batchId, itemId, imageName) }
            }
        } catch (_: Exception) {
            // Malformed payloads must never crash the app.
        }
    }

    private fun handleStatusChanged(args: Array<Any>) {
        try {
            handleStatusChangedInternal(args)
        } catch (_: Exception) {
            // Malformed payloads must never crash the app.
        }
    }

    private fun handleStatusChangedInternal(args: Array<Any>) {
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
