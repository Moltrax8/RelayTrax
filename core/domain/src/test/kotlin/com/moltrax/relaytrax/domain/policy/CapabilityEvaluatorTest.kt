package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PermissionKind
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class CapabilityEvaluatorTest {

    private val capturedAt: Instant = Instant.parse("2026-11-29T00:00:00Z")

    @Test
    fun `sms requires receive sms only`() {
        assertEquals(
            setOf(PermissionKind.RECEIVE_SMS),
            CapabilityEvaluator.requiredFor(Feature.SMS_NOTICE),
        )
    }

    @Test
    fun `call summary requires call log and phone state`() {
        assertEquals(
            setOf(PermissionKind.READ_CALL_LOG, PermissionKind.READ_PHONE_STATE),
            CapabilityEvaluator.requiredFor(Feature.CALL_SUMMARY),
        )
    }

    @Test
    fun `sms is ready when receive sms is ready`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(mapOf(PermissionKind.RECEIVE_SMS to CapabilityStatus.READY)),
            Feature.SMS_NOTICE,
        )

        assertEquals(CapabilityResult.Ready, result)
    }

    @Test
    fun `sms is denied when receive sms is denied`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(mapOf(PermissionKind.RECEIVE_SMS to CapabilityStatus.DENIED)),
            Feature.SMS_NOTICE,
        )

        assertEquals(CapabilityResult.Denied, result)
    }

    @Test
    fun `sms is unsupported when receive sms is unsupported`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(mapOf(PermissionKind.RECEIVE_SMS to CapabilityStatus.UNSUPPORTED)),
            Feature.SMS_NOTICE,
        )

        assertEquals(CapabilityResult.Unsupported, result)
    }

    @Test
    fun `sms is unknown when receive sms is unknown`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(mapOf(PermissionKind.RECEIVE_SMS to CapabilityStatus.UNKNOWN)),
            Feature.SMS_NOTICE,
        )

        assertEquals(CapabilityResult.Unknown, result)
    }

    @Test
    fun `missing required permission is unknown`() {
        val result = CapabilityEvaluator.evaluate(snapshot(emptyMap()), Feature.SMS_NOTICE)

        assertEquals(CapabilityResult.Unknown, result)
    }

    @Test
    fun `call summary is ready when both required permissions are ready`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(
                mapOf(
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.READY,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.READY,
                ),
            ),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Ready, result)
    }

    @Test
    fun `call summary is denied when one required permission is denied`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(
                mapOf(
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.READY,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.DENIED,
                ),
            ),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Denied, result)
    }

    @Test
    fun `call summary is unknown when one required permission is missing`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(mapOf(PermissionKind.READ_CALL_LOG to CapabilityStatus.READY)),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Unknown, result)
    }

    @Test
    fun `unsupported outranks denied and unknown`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(
                mapOf(
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.DENIED,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.UNSUPPORTED,
                ),
            ),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Unsupported, result)
    }

    @Test
    fun `denied outranks unknown`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(
                mapOf(
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.DENIED,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.UNKNOWN,
                ),
            ),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Denied, result)
    }

    @Test
    fun `unknown outranks ready`() {
        val result = CapabilityEvaluator.evaluate(
            snapshot(
                mapOf(
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.READY,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.UNKNOWN,
                ),
            ),
            Feature.CALL_SUMMARY,
        )

        assertEquals(CapabilityResult.Unknown, result)
    }

    @Test
    fun `optional contacts capability never gates a feature`() {
        val optionalStatuses = listOf(
            CapabilityStatus.READY,
            CapabilityStatus.DENIED,
            CapabilityStatus.UNSUPPORTED,
            CapabilityStatus.UNKNOWN,
        )

        for (contactsStatus in optionalStatuses) {
            val snapshot = snapshot(
                mapOf(
                    PermissionKind.RECEIVE_SMS to CapabilityStatus.READY,
                    PermissionKind.READ_CALL_LOG to CapabilityStatus.READY,
                    PermissionKind.READ_PHONE_STATE to CapabilityStatus.READY,
                    PermissionKind.READ_CONTACTS to contactsStatus,
                ),
            )

            assertEquals(CapabilityResult.Ready, CapabilityEvaluator.evaluate(snapshot, Feature.SMS_NOTICE))
            assertEquals(CapabilityResult.Ready, CapabilityEvaluator.evaluate(snapshot, Feature.CALL_SUMMARY))
        }
    }

    @Test
    fun `notification readiness does not change feature collection readiness`() {
        val snapshot = CapabilitySnapshot(
            permissions = mapOf(PermissionKind.RECEIVE_SMS to CapabilityStatus.READY),
            notificationReady = false,
            capturedAt = capturedAt,
        )

        assertEquals(CapabilityResult.Ready, CapabilityEvaluator.evaluate(snapshot, Feature.SMS_NOTICE))
    }

    private fun snapshot(permissions: Map<PermissionKind, CapabilityStatus>) =
        CapabilitySnapshot(
            permissions = permissions,
            notificationReady = true,
            capturedAt = capturedAt,
        )
}
