package com.moltrax.relaytrax.platform.android

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.platform.monitoring.ServiceLauncher
import kotlinx.coroutines.launch

/**
 * The visible foreground service. It exists to keep the indicator on screen and the call observer
 * allowed to run; it is never sticky, so the system cannot restart it in a loop. On a data-sync
 * timeout it stops itself and tells the app, which then reports the degraded state.
 */
class MonitoringService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = PlatformEntryPoints.notificationForService()
        if (notification == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            AndroidNotificationController.NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        return START_NOT_STICKY
    }

    /** Android 14: the data-sync allowance ended. */
    override fun onTimeout(startId: Int) {
        handleTimeout()
    }

    /** Android 15 and later pass the service type as well. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout()
    }

    private fun handleTimeout() {
        // Keep the notification (the app updates it to the degraded state) but stop the service.
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
        PlatformEntryPoints.scope.launch { PlatformEntryPoints.onServiceTimeout() }
    }
}

/** Starts and stops [MonitoringService]; a refusal by the system is reported, never worked around. */
class AndroidServiceLauncher(context: Context) : ServiceLauncher {

    private val appContext = context.applicationContext

    override fun start(): Outcome<Unit> = try {
        ContextCompat.startForegroundService(appContext, Intent(appContext, MonitoringService::class.java))
        Outcome.Success(Unit)
    } catch (error: SecurityException) {
        Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "The system refused to start the monitoring service"))
    } catch (error: IllegalStateException) {
        // Includes the "not allowed to start a foreground service from the background" refusal.
        Outcome.Failure(Failure(FailureKind.UNSUPPORTED, "The system does not allow the service to start now"))
    }

    override fun stop() {
        appContext.stopService(Intent(appContext, MonitoringService::class.java))
    }
}
