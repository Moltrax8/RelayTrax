package com.moltrax.relaytrax.domain

import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DomainValidationTest {

    private val deviceId = DeviceId("install-1")
    private val now = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `default settings are valid and use safe defaults`() {
        val settings = Settings.default(deviceId)

        assertEquals("This device", settings.deviceLabel)
        assertEquals(ThemeMode.SYSTEM, settings.theme)
        assertEquals(null, settings.phoneRegion)
        assertEquals(setOf(CallField.CATEGORY, CallField.DURATION), settings.callFields)
        assertEquals(30, settings.retentionDays)
        assertEquals(MonitoringIntent.INACTIVE, settings.monitoringIntent)
    }

    @Test
    fun `settings reject invalid values`() {
        val defaults = Settings.default(deviceId)

        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(deviceLabel = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(deviceLabel = "bad\nlabel")
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(retentionDays = 31)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(phoneRegion = "us")
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(callFields = setOf(CallField.DURATION))
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(appLockEnabled = true, appLockMethod = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(appLockEnabled = false, appLockMethod = LockMethod.BIOMETRIC)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(lastCallLogId = 12, lastCallLogDate = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            defaults.copy(lastCallLogId = null, lastCallLogDate = now)
        }
    }

    @Test
    fun `consent defaults and enabled invariants`() {
        val disabled = ConsentSnapshot(
            feature = Feature.SMS_NOTICE,
            enabled = false,
            generation = 0,
            grantedAt = null,
            policyVersion = 0,
        )
        assertEquals(0, disabled.generation)

        assertThrows(IllegalArgumentException::class.java) {
            disabled.copy(enabled = true, grantedAt = null, policyVersion = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            disabled.copy(enabled = false, grantedAt = now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            disabled.copy(enabled = true, grantedAt = now, policyVersion = 0)
        }
    }

    @Test
    fun `approval state and revocation are consistent`() {
        val approval = RecipientApproval(
            id = RecipientId("recipient-1"),
            privateChatId = PrivateChatId(42L),
            displayName = "Owner",
            username = null,
            state = ApprovalState.APPROVED,
            generation = 1,
            approvedAt = now,
            revokedAt = null,
        )
        assertEquals(1, approval.generation)

        assertThrows(IllegalArgumentException::class.java) {
            approval.copy(state = ApprovalState.REVOKED, revokedAt = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            approval.copy(state = ApprovalState.APPROVED, revokedAt = now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            approval.copy(generation = 0)
        }
    }

    @Test
    fun `call fields require a category and non-negative duration`() {
        assertThrows(IllegalArgumentException::class.java) {
            CallFields(
                kind = CallKind.INCOMING,
                durationSeconds = 0,
                contactLabel = null,
                simLabel = null,
                number = null,
                includedFields = setOf(CallField.DURATION),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CallFields(
                kind = CallKind.INCOMING,
                durationSeconds = -1,
                contactLabel = null,
                simLabel = null,
                number = null,
                includedFields = setOf(CallField.CATEGORY),
            )
        }
    }

    @Test
    fun `safe notice rejects mismatched feature fields`() {
        assertThrows(IllegalArgumentException::class.java) {
            SafeNotice(
                eventId = EventId("event-1"),
                deviceId = deviceId,
                deviceLabel = "This device",
                feature = Feature.CALL_SUMMARY,
                occurredAt = now,
                approvedFields = SmsFields("Family", null, false),
                policyVersion = 1,
            )
        }
    }

    @Test
    fun `delivery record enforces ambiguity lease and retry bounds`() {
        val record = deliveryRecord()
        assertEquals(DeliveryState.PENDING, record.state)

        assertThrows(IllegalArgumentException::class.java) {
            record.copy(state = DeliveryState.SENT, ambiguity = AmbiguityReason.UNKNOWN_ACK)
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(state = DeliveryState.AMBIGUOUS, ambiguity = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(leaseId = "lease-1", leaseUntil = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(manualRetryCount = 4)
        }
        assertThrows(IllegalArgumentException::class.java) {
            record.copy(tokenGeneration = TokenGeneration(0))
        }
    }

    @Test
    fun `sender keys enforce each kind`() {
        assertThrows(IllegalArgumentException::class.java) {
            SenderKey(SenderKeyKind.E164, "5551234567", null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SenderKey(SenderKeyKind.SHORT_CODE, "12", null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SenderKey(SenderKeyKind.ALPHANUMERIC, "BANK", "US")
        }
        SenderKey(SenderKeyKind.E164, "+15551234567", "US")
        SenderKey(SenderKeyKind.SHORT_CODE, "12345", null)
        SenderKey(SenderKeyKind.ALPHANUMERIC, "MyBank", null)
    }

    @Test
    fun `local stats total must equal the sum`() {
        assertEquals(0L, LocalStats.EMPTY.total)
        assertThrows(IllegalArgumentException::class.java) {
            LocalStats(1, 0, 0, 0, 0, 0, 0, 0, 0)
        }
    }

    @Test
    fun `event identity is deterministic per source tuple`() {
        val identity = EventIdentity(TestKeyedHasher())
        val first = identity.sms("+15551234567", now, 1)
        val again = identity.sms("+15551234567", now, 1)
        val otherSubscription = identity.sms("+15551234567", now, 2)
        val otherTime = identity.sms("+15551234567", now.plusSeconds(1), 1)
        val call = identity.call(deviceId, 99L)
        val sameCall = identity.call(deviceId, 99L)
        val otherCall = identity.call(deviceId, 100L)

        assertEquals(first, again)
        assertEquals(call, sameCall)
        assertNotEquals(first, otherSubscription)
        assertNotEquals(first, otherTime)
        assertNotEquals(call, otherCall)
        assertEquals(64, first.value.length)
        assertTrue(first.value.all { it in "0123456789abcdef" })
    }

    @Test
    fun `secret and token record redact and close`() {
        val secret = Secret.copyOf(byteArrayOf(1, 2, 3))
        assertEquals("Secret(redacted)", secret.toString())
        assertEquals(3, secret.use { it.size })
        secret.close()
        assertThrows(IllegalStateException::class.java) { secret.use { it.size } }

        val handle = SecretHandle(Secret.copyOf(byteArrayOf(4, 5)))
        assertEquals("SecretHandle(redacted)", handle.toString())
        assertEquals(2, handle.use { secretValue -> secretValue.use { it.size } })
        handle.close()
        assertThrows(IllegalStateException::class.java) { handle.use { 0 } }

        assertThrows(IllegalArgumentException::class.java) {
            TokenRecord(TokenGeneration(0), now, Secret.copyOf(byteArrayOf(1)))
        }
        TokenRecord(TokenGeneration(1), now, Secret.copyOf(byteArrayOf(1))).close()
    }

    private fun deliveryRecord(): DeliveryRecord = DeliveryRecord(
        id = DeliveryId("delivery-1"),
        eventId = EventId("event-1"),
        feature = Feature.SMS_NOTICE,
        approvalId = RecipientId("recipient-1"),
        approvalGeneration = 1,
        consentGeneration = 1,
        tokenGeneration = TokenGeneration(1),
        policyVersion = 1,
        state = DeliveryState.PENDING,
        attempt = 0,
        manualRetryCount = 0,
        nextDueAt = now,
        expiresAt = now.plusSeconds(60),
        leaseId = null,
        leaseUntil = null,
        ambiguity = null,
        safeError = null,
        remoteMessageId = null,
        createdAt = now,
        updatedAt = now,
    )
}
