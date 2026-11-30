package com.moltrax.relaytrax.platform.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import java.io.File
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationControllerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val texts = NotificationTexts(
        channelName = "Monitoring",
        title = "RelayTrax",
        starting = "Starting",
        active = "Monitoring is on",
        degraded = "Monitoring is partly working",
        blocked = "Monitoring is blocked",
        stopping = "Stopping",
        stopLabel = "Stop",
    )
    private val controller = AndroidNotificationController(context, texts)
    private fun status(state: MonitoringState) = MonitoringStatus(state, Instant.EPOCH)

    private fun posted(): Notification? =
        shadowOf(manager).getNotification(AndroidNotificationController.NOTIFICATION_ID)

    @Test
    fun theIndicatorIsOngoingLowImportanceAndHasAStopAction() {
        assertTrue(controller.showActive(status(MonitoringState.ACTIVE)) is Outcome.Success)
        val notification = posted()!!

        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("RelayTrax", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Monitoring is on", notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(1, notification.actions.size)
        assertEquals("Stop", notification.actions.single().title.toString())
        assertNotNull(notification.actions.single().actionIntent)

        val channel = manager.getNotificationChannel(AndroidNotificationController.CHANNEL_ID)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    @Test
    fun theTextAlwaysMatchesTheRealState() {
        val expected = mapOf(
            MonitoringState.STARTING to "Starting",
            MonitoringState.ACTIVE to "Monitoring is on",
            MonitoringState.DEGRADED to "Monitoring is partly working",
            MonitoringState.BLOCKED to "Monitoring is blocked",
        )
        for ((state, text) in expected) {
            controller.showActive(status(state))
            assertEquals(state.name, text, posted()!!.extras.getString(Notification.EXTRA_TEXT))
        }
    }

    @Test
    fun clearRemovesItAndIsIdempotent() {
        controller.showActive(status(MonitoringState.ACTIVE))
        assertTrue(controller.clear() is Outcome.Success)
        assertNull(posted())
        assertTrue(controller.clear() is Outcome.Success)
    }

    @Test
    fun withNotificationsOffShowingFailsAndNothingIsPosted() {
        shadowOf(manager).setNotificationsEnabled(false)
        val result = controller.showActive(status(MonitoringState.ACTIVE))
        assertEquals(FailureKind.PERMISSION_DENIED, (result as Outcome.Failure).failure.kind)
        assertNull(posted())
    }

    @Test
    fun theServiceNotificationIsTheSameOneTheControllerBuilds() {
        val built = controller.build(status(MonitoringState.STARTING))
        assertEquals("Starting", built.extras.getString(Notification.EXTRA_TEXT))
        assertFalse(built.actions.isNullOrEmpty())
    }
}

/** Source- and manifest-level guarantees that cannot be seen from behaviour alone. */
class PlatformGuaranteesTest {

    private fun source(path: String) =
        File("src/main/kotlin/com/moltrax/relaytrax/platform/$path").readText().replace("\r\n", "\n")
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val appManifest = File("../../app/src/main/AndroidManifest.xml").readText()

    @Test
    fun noSmsAdapterEverCallsABodyAccessorOrKeepsAPdu() {
        val code = source("android/AndroidSourceAdapters.kt") + source("android/Receivers.kt") +
            source("source/AndroidPlatformNoticeSource.kt") + source("source/SourceContracts.kt")
        for (forbidden in listOf(
            "getMessageBody", "messageBody", "getDisplayMessageBody", "displayMessageBody",
            "userData", "getUserData", "getPdu", ".pdu", "\"pdus\"", "READ_SMS",
        )) {
            assertFalse("found $forbidden", code.contains(forbidden))
        }
    }

    @Test
    fun theSmsEnvelopeHasNoFieldThatCouldHoldMessageText() {
        val fields = com.moltrax.relaytrax.platform.source.SmsEnvelope::class.java.declaredFields.map { it.name }
        assertEquals(setOf("rawSender", "receivedAtMillis", "subscriptionId"), fields.toSet())
    }

    @Test
    fun theSmsReceiverIsGuardedByTheSystemOnlyBroadcastPermission() {
        val receiver = manifest.substringAfter("android.platform.android.SmsReceiver".let { "platform.android.SmsReceiver" })
            .substringBefore("</receiver>")
        assertTrue(receiver.contains("android.permission.BROADCAST_SMS"))
        assertTrue(receiver.contains("android.provider.Telephony.SMS_RECEIVED"))
        assertTrue(receiver.contains("android:exported=\"true\""))
    }

    @Test
    fun theServiceIsDataSyncPrivateAndNeverSticky() {
        val service = manifest.substringAfter("platform.android.MonitoringService").substringBefore("/>")
        assertTrue(service.contains("android:foregroundServiceType=\"dataSync\""))
        assertTrue(service.contains("android:exported=\"false\""))

        val code = source("android/MonitoringService.kt")
        assertTrue(code.contains("START_NOT_STICKY"))
        assertFalse(code.contains("START_STICKY"))
        val timeoutHandler = code.substringAfter("private fun handleTimeout()").substringBefore("\n    }\n")
        assertTrue(timeoutHandler.contains("stopSelf()"))
        assertFalse("the timeout handler must not restart the service", timeoutHandler.contains("startForegroundService"))
    }

    @Test
    fun theBootReceiverListensToBootCompletedOnlyAndTheStopReceiverIsPrivate() {
        val boot = manifest.substringAfter("platform.android.BootReceiver").substringBefore("</receiver>")
        assertEquals(1, Regex("<action ").findAll(boot).count())
        assertTrue(boot.contains("android.intent.action.BOOT_COMPLETED"))
        val stop = manifest.substringAfter("platform.android.MonitoringStopReceiver").substringBefore("/>")
        assertTrue(stop.contains("android:exported=\"false\""))
    }

    @Test
    fun noReadOrSendSmsAndNoOtherDangerousSmsOrStealthPermissionIsDeclaredAnywhere() {
        for (permission in listOf(
            "READ_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "WRITE_SMS", "REQUEST_INSTALL_PACKAGES_STEALTH",
            "BIND_ACCESSIBILITY_SERVICE", "BIND_NOTIFICATION_LISTENER_SERVICE", "RECORD_AUDIO", "CAPTURE_AUDIO_OUTPUT",
        )) {
            assertFalse(permission, manifest.contains(permission))
            assertFalse(permission, appManifest.contains(permission))
        }
    }

    @Test
    fun theAppDeclaresTheForegroundServiceAndBootPermissionsExplicitly() {
        for (permission in listOf(
            "android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.POST_NOTIFICATIONS",
        )) {
            assertTrue(permission, appManifest.contains("\"$permission\""))
        }
    }
}
