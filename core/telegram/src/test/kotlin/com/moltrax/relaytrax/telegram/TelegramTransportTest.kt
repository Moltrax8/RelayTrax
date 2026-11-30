package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemoryTokenRecordStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTransportTest {

    private val http = ScriptedHttp()
    private val store = InMemoryTokenRecordStore().also { it.seed(Json.TOKEN, generation = 3) }
    private val tokens = TokenManager(
        store, BotApiClient(http), RecordingAuthorityChangeBus(), InMemorySettingsStore(), FixedClock(),
    )
    private val transport = TelegramTransport(BotApiClient(http), tokens)

    private val destination = ApprovedDestination(
        approvalId = RecipientId("recipient-1"),
        chatId = PrivateChatId(777),
        generation = 1,
        expectedTokenGeneration = TokenGeneration(3),
    )

    private val notice = SafeNotice(
        eventId = EventId("event-1"),
        deviceId = DeviceId("device"),
        deviceLabel = "Test phone",
        feature = Feature.SMS_NOTICE,
        occurredAt = FixedClock().now(),
        approvedFields = SmsFields("Bank", null, false),
        policyVersion = PolicyVersions.SMS_NOTICE,
    )

    @Test
    fun aCleanAcknowledgementIsSentWithTheFormattedText() = runTest {
        http.reply(200, Json.sent(42))
        val outcome = transport.send(notice, destination)
        assertEquals(SendOutcome.Sent("42"), outcome)

        val call = http.calls.single()
        assertEquals("sendMessage", call.method)
        assertEquals(Json.TOKEN, call.token)
        assertTrue(call.body.contains(""""chat_id":777"""))
        assertTrue(call.body.contains("Device: Test phone"))
        assertTrue(call.body.contains("Rule: Bank"))
    }

    @Test
    fun theSentTextEqualsThePreviewTextForTheSameNoticeAndZone() = runTest {
        val zone = java.time.ZoneId.of("Asia/Tokyo")
        val tokyoTransport = TelegramTransport(BotApiClient(http), tokens) { zone }
        http.reply(200, Json.sent())
        tokyoTransport.send(notice, destination)

        val preview = (com.moltrax.relaytrax.domain.format.NoticeFormatter.format(notice, zone)
            as com.moltrax.relaytrax.domain.Outcome.Success).value
        val expectedBody = preview.replace("\n", "\\n")
        assertTrue(http.calls.single().body.contains(expectedBody))
        assertTrue(http.calls.single().body.contains("Message content: withheld"))
    }

    @Test
    fun rateLimitIsRetryableWithTheServerDelayCapped() = runTest {
        http.reply(429, Json.error(429, retryAfter = 7))
        val first = transport.send(notice, destination) as SendOutcome.Retryable
        assertEquals(FailureKind.RATE_LIMIT, first.failure.kind)
        assertEquals(Duration.ofSeconds(7), first.retryAfter)

        http.reply(429, Json.error(429, retryAfter = 999_999))
        val capped = transport.send(notice, destination) as SendOutcome.Retryable
        assertEquals(Duration.ofSeconds(3_600), capped.retryAfter)
    }

    @Test
    fun forbiddenAndBadRequestArePermanent() = runTest {
        for (status in listOf(403, 400)) {
            http.reply(status, Json.error(status))
            val outcome = transport.send(notice, destination) as SendOutcome.Permanent
            assertEquals(FailureKind.PERMANENT_DESTINATION, outcome.failure.kind)
            assertFalse(outcome.failure.safeMessage.contains("777"))
            assertFalse(outcome.failure.safeMessage.contains(Json.TOKEN))
        }
    }

    @Test
    fun invalidTokenIsPermanentAuthenticationFailure() = runTest {
        http.reply(401, Json.error(401))
        val outcome = transport.send(notice, destination) as SendOutcome.Permanent
        assertEquals(FailureKind.AUTHENTICATION, outcome.failure.kind)
    }

    @Test
    fun serverErrorsAndAnUnreachableHostAreRetryable() = runTest {
        http.reply(503, "")
        assertTrue(transport.send(notice, destination) is SendOutcome.Retryable)
        http.fail(UnknownHostException("no dns"))
        assertTrue("never left the device", transport.send(notice, destination) is SendOutcome.Retryable)
    }

    @Test
    fun malformedOrUnacknowledgedRepliesAreAmbiguous() = runTest {
        http.reply(200, "garbage")
        val malformed = transport.send(notice, destination) as SendOutcome.Ambiguous
        assertEquals(AmbiguityReason.UNKNOWN_ACK, malformed.reason)

        http.reply(200, """{"ok":true,"result":{"date":1}}""")
        val noId = transport.send(notice, destination) as SendOutcome.Ambiguous
        assertEquals(AmbiguityReason.UNKNOWN_ACK, noId.reason)
    }

    @Test
    fun aTimeoutOrABrokenConnectionIsAmbiguousNotRetryable() = runTest {
        http.fail(SocketTimeoutException("read"))
        val timeout = transport.send(notice, destination) as SendOutcome.Ambiguous
        assertEquals(AmbiguityReason.NETWORK_TIMEOUT, timeout.reason)

        http.fail(IOException("reset"))
        val reset = transport.send(notice, destination) as SendOutcome.Ambiguous
        assertEquals(AmbiguityReason.UNKNOWN_ACK, reset.reason)

        http.fail(ResponseTooLargeException())
        assertTrue(transport.send(notice, destination) is SendOutcome.Ambiguous)
    }

    @Test
    fun aStaleTokenGenerationIsRefusedBeforeAnyRequest() = runTest {
        val stale = destination.copy(expectedTokenGeneration = TokenGeneration(2))
        val outcome = transport.send(notice, stale) as SendOutcome.Permanent
        assertEquals(FailureKind.CONFLICT, outcome.failure.kind)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun withoutATokenNothingIsSent() = runTest {
        store.clear()
        val outcome = transport.send(notice, destination) as SendOutcome.Permanent
        assertEquals(FailureKind.NOT_FOUND, outcome.failure.kind)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun callNoticesCarryOnlyApprovedFieldsAndNeverAnUnapprovedNumber() = runTest {
        val call = notice.copy(
            feature = Feature.CALL_SUMMARY,
            approvedFields = CallFields(
                kind = CallKind.MISSED,
                durationSeconds = 65,
                contactLabel = "Ann",
                simLabel = "SIM 1",
                number = "+15551234567",
                includedFields = setOf(CallField.CATEGORY, CallField.DURATION),
            ),
        )
        http.reply(200, Json.sent())
        transport.send(call, destination)
        val body = http.calls.single().body
        assertTrue(body.contains("Missed call"))
        assertTrue(body.contains("Duration: 1m 5s"))
        assertFalse(body.contains("Ann"))
        assertFalse(body.contains("+1555"))
        assertFalse(body.contains("SIM 1"))
    }
}
