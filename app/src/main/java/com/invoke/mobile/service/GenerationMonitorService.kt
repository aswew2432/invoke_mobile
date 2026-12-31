package com.invoke.mobile.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.invoke.mobile.R
import com.invoke.mobile.data.HttpClientProvider
import com.invoke.mobile.data.QueueMonitor
import com.invoke.mobile.data.QueueEventListener
import com.invoke.mobile.data.SecureStore
import com.invoke.mobile.data.SettingsStore
import com.invoke.mobile.notifications.Notifier
import com.invoke.mobile.util.UrlUtils
import com.invoke.mobile.util.UrlValidation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Optional foreground service that keeps a native Socket.IO connection to InvokeAI alive while
 * the app is not on screen, so finished generations still produce notifications.
 *
 * Android background limits (see README): apps cannot silently run network work forever.
 * This service runs as a *foreground service* (type dataSync) with a visible notification,
 * which Android permits; Doze/battery saver may still delay events unless the user exempts
 * the app from battery optimization.
 */
class GenerationMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var monitor: QueueMonitor? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "InvokeMobile:monitor").apply {
            setReferenceCounted(false)
            acquire(MAX_WAKE_MS)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val secureStore = SecureStore(this)
        val settings = SettingsStore(this)
        val profile = secureStore.activeProfile()
        if (profile == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val server = (UrlUtils.validate(profile.baseUrl, R.string.error_invalid_url) as? UrlValidation.Valid)?.value
        if (server == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        Notifier.notifyMonitor(
            this,
            getString(R.string.notify_monitor_title),
            getString(R.string.notify_monitor_body, server.displayHost),
        )
        connect(server, secureStore, settings)
        return START_STICKY
    }

    private fun connect(server: com.invoke.mobile.util.ServerUrl, secureStore: SecureStore, settings: SettingsStore) {
        monitor?.disconnect()
        val httpClient = HttpClientProvider(secureStore, server)
        val appContext = applicationContext
        val profile = secureStore.activeProfile()
        val listener = object : QueueEventListener {
            override fun onQueueItemCompleted(batchId: String?, itemId: String?) {
                GenerationStateBus.setActive(false)
                if (settings.generationNotifications) {
                    Notifier.notifyGeneration(
                        appContext,
                        finished = true,
                        title = appContext.getString(R.string.notify_finished_title),
                        body = appContext.getString(R.string.notify_finished_body, batchId ?: itemId ?: "", server.displayHost),
                        dedupKey = "done:${batchId ?: itemId}",
                    )
                }
            }

            override fun onQueueItemFailed(batchId: String?, itemId: String?, errorMessage: String?) {
                GenerationStateBus.setActive(false)
                if (settings.generationNotifications) {
                    Notifier.notifyGeneration(
                        appContext,
                        finished = true,
                        title = appContext.getString(R.string.notify_failed_title),
                        body = appContext.getString(
                            R.string.notify_failed_body,
                            batchId ?: itemId ?: "",
                            server.displayHost,
                            errorMessage ?: "",
                        ),
                        dedupKey = "fail:${batchId ?: itemId}",
                    )
                }
            }

            override fun onQueueBusy() {
                GenerationStateBus.setActive(true)
            }

            override fun onConnectionChanged(connected: Boolean) {
                GenerationStateBus.setActive(false)
                if (!connected) {
                    Notifier.updateMonitor(appContext, appContext.getString(R.string.error_connection_failed))
                } else {
                    Notifier.updateMonitor(
                        appContext,
                        appContext.getString(R.string.notify_monitor_body, server.displayHost),
                    )
                }
            }

            override fun onCertificateProblem(detail: String?) {
                // The background monitor surfaces TLS trust failures in its notification;
                // the in-app certificate screen appears next time the UI is opened.
                GenerationStateBus.setActive(false)
                Notifier.updateMonitor(appContext, appContext.getString(R.string.cert_title))
            }
        }
        val newMonitor = QueueMonitor(
            server = server,
            tokenProvider = { profile?.let { secureStore.getToken(it.id) } },
            client = httpClient.client,
            listener = listener,
        )
        monitor = newMonitor
        newMonitor.connect()
    }

    override fun onDestroy() {
        monitor?.disconnect()
        monitor = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        scope.cancel()
        GenerationStateBus.setActive(false)
        Notifier.stopMonitor(this)
        super.onDestroy()
    }

    companion object {
        private const val MAX_WAKE_MS = 6L * 60 * 60 * 1000

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, GenerationMonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GenerationMonitorService::class.java))
        }
    }
}
