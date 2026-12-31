package com.invoke.mobile.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.invoke.mobile.MainActivity
import com.invoke.mobile.R

/** All notification channels and helpers. No notification is sent unless the user granted POST_NOTIFICATIONS (API 33+). */
object Notifier {

    const val CHANNEL_GENERATION = "generation"
    const val CHANNEL_MONITOR = "monitor"
    const val CHANNEL_UPLOAD = "upload"

    private const val ID_MONITOR = 1
    private const val ID_UPLOAD = 2
    private val notifiedKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                context,
                CHANNEL_GENERATION,
                context.getString(R.string.notify_channel_name),
                context.getString(R.string.notify_channel_desc),
                NotificationManager.IMPORTANCE_HIGH,
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                context,
                CHANNEL_MONITOR,
                context.getString(R.string.notify_monitor_channel_name),
                context.getString(R.string.notify_monitor_channel_desc),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                context,
                CHANNEL_UPLOAD,
                context.getString(R.string.notify_upload_channel_name),
                context.getString(R.string.notify_upload_channel_desc),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
    }

    private fun NotificationChannel(context: Context, id: String, name: String, desc: String, importance: Int) =
        android.app.NotificationChannel(id, name, importance).apply { description = desc }

    private fun contentIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    /** De-duplicates repeated queue events for the same item/status. */
    private fun shouldNotify(key: String): Boolean =
        notifiedKeys.add(key)

    @SuppressLint("MissingPermission")
    fun notifyGeneration(context: Context, finished: Boolean, title: String, body: String, dedupKey: String) {
        if (!shouldNotify(dedupKey)) return
        if (!canNotify(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_GENERATION)
            .setSmallIcon(R.drawable.ic_stat_invoke)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(contentIntent(context))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        val id = 1000 + ((System.currentTimeMillis() / 1000L) % 100000L).toInt()
        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
        if (finished) {
            synchronized(notifiedKeys) { if (notifiedKeys.size > 200) notifiedKeys.clear() }
        }
    }

    @SuppressLint("MissingPermission")
    fun notifyMonitor(context: Context, title: String, body: String) {
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_invoke)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentIntent(context))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        runCatching {
            androidx.core.app.ServiceCompat.startForeground(
                context as android.app.Service,
                ID_MONITOR,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun updateMonitor(context: Context, body: String) {
        if (!canNotify(context)) return
        val notification = NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_invoke)
            .setContentTitle(context.getString(R.string.notify_monitor_title))
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentIntent(context))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_MONITOR, notification) }
    }

    fun stopMonitor(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_MONITOR) }
    }

    @SuppressLint("MissingPermission")
    fun notifyUploadProgress(context: Context, done: Int, total: Int) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_UPLOAD)
            .setSmallIcon(R.drawable.ic_stat_invoke)
            .setContentTitle(context.getString(R.string.notify_upload_title))
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID_UPLOAD, notification) }
    }

    fun notifyUploadDone(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_UPLOAD) }
    }
}
