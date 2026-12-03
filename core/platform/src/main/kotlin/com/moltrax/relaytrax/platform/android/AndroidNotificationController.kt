package com.moltrax.relaytrax.platform.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.NotificationController

/** User-visible text, supplied by the app so it can be translated. */
class NotificationTexts(
    val channelName: String,
    val title: String,
    val starting: String,
    val active: String,
    val degraded: String,
    val blocked: String,
    val stopping: String,
    val stopLabel: String,
)

/**
 * The persistent, ongoing monitoring notification with a Stop action. Its text always matches the
 * real state; if notifications are off or the channel is blocked, showing it fails and monitoring
 * does not start.
 */
class AndroidNotificationController(
    context: Context,
    private val texts: NotificationTexts,
) : NotificationController {

    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)

    fun build(status: MonitoringStatus): Notification {
        ensureChannel()
        val open = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
            ?.let { PendingIntent.getActivity(appContext, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val stop = PendingIntent.getBroadcast(
            appContext,
            1,
            Intent(MonitoringStopReceiver.ACTION_STOP).setClass(appContext, MonitoringStopReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(texts.title)
            .setContentText(textFor(status.state))
            .setOngoing(status.state != MonitoringState.BLOCKED)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, texts.stopLabel, stop)
            .build()
    }

    // POST_NOTIFICATIONS is declared by the app; areNotificationsEnabled() is checked first and a
    // SecurityException is handled, so a missing grant is a typed failure and never a crash.
    @SuppressLint("MissingPermission")
    override fun showActive(status: MonitoringStatus): Outcome<Unit> {
        ensureChannel()
        if (!manager.areNotificationsEnabled() || channelBlocked()) {
            return Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "Notifications are turned off"))
        }
        return try {
            manager.notify(NOTIFICATION_ID, build(status))
            Outcome.Success(Unit)
        } catch (error: SecurityException) {
            Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "The notification could not be shown"))
        }
    }

    override fun clear(): Outcome<Unit> {
        manager.cancel(NOTIFICATION_ID)
        return Outcome.Success(Unit)
    }

    private fun textFor(state: MonitoringState): String = when (state) {
        MonitoringState.STARTING -> texts.starting
        MonitoringState.ACTIVE -> texts.active
        MonitoringState.DEGRADED -> texts.degraded
        MonitoringState.BLOCKED -> texts.blocked
        MonitoringState.STOPPING, MonitoringState.INACTIVE -> texts.stopping
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_ID, texts.channelName, NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        appContext.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun channelBlocked(): Boolean {
        val channel = appContext.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID)
        return channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE
    }

    companion object {
        const val CHANNEL_ID: String = "relaytrax-monitoring"
        const val NOTIFICATION_ID: Int = 4101
    }
}
