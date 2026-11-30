package com.moltrax.relaytrax.platform.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val BROADCAST_BUDGET_MILLIS = 8_000L

private fun BroadcastReceiver.runWithinBroadcastDeadline(block: suspend () -> Unit) {
    val pending = goAsync()
    PlatformEntryPoints.scope.launch {
        try {
            if (withTimeoutOrNull(BROADCAST_BUDGET_MILLIS) { block() } == null) {
                PlatformEntryPoints.diagnostic("broadcast.deadline_missed")
            }
        } finally {
            pending.finish()
        }
    }
}

/**
 * Receives `SMS_RECEIVED`. Only the sender, time and subscription are read from the broadcast; the
 * message text is never touched. If the app cannot take it before the broadcast deadline it is
 * dropped with a safe diagnostic. It holds no policy, queue or network code.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val envelope = AndroidSmsEnvelopeReader.read(intent) ?: return
        runWithinBroadcastDeadline {
            if (!PlatformEntryPoints.onSms(envelope)) PlatformEntryPoints.diagnostic("sms.no_listener")
        }
    }
}

/** Resumes monitoring after a reboot only if the app's boot policy says so; it decides nothing itself. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        runWithinBroadcastDeadline { PlatformEntryPoints.onBoot() }
    }
}

/** The Stop action on the monitoring notification. */
class MonitoringStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STOP) return
        runWithinBroadcastDeadline { PlatformEntryPoints.onStopRequested() }
    }

    companion object {
        const val ACTION_STOP: String = "com.moltrax.relaytrax.action.STOP_MONITORING"
    }
}
