package com.moltrax.relaytrax.platform.android

import com.moltrax.relaytrax.platform.source.SmsEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * How the system-created receivers and the service reach the rest of the app. The application sets
 * these once at startup; until it does, every hook does nothing, so a component can never act
 * before the app has decided how.
 */
object PlatformEntryPoints {

    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A received SMS; returns whether a listener took it. Runs inside the broadcast deadline. */
    @Volatile var onSms: suspend (SmsEnvelope) -> Boolean = { false }

    /** The device finished booting. */
    @Volatile var onBoot: suspend () -> Unit = {}

    /** The user pressed Stop on the notification. */
    @Volatile var onStopRequested: suspend () -> Unit = {}

    /** The data-sync foreground service ran out of time. */
    @Volatile var onServiceTimeout: suspend () -> Unit = {}

    /** The service started and needs its notification. */
    @Volatile var notificationForService: () -> android.app.Notification? = { null }

    /** A message that is safe to record: a fixed code, never content. */
    @Volatile var diagnostic: (String) -> Unit = {}
}
