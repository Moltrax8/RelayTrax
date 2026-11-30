package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PairingSession
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryRecipientStore
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemoryTokenRecordStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCoordinatorTest {

    private val clock = FixedClock()
    private val http = ScriptedHttp()
    private val bus = RecordingAuthorityChangeBus()
    private val recipients = InMemoryRecipientStore(clock, bus)
    private val tokenStore = InMemoryTokenRecordStore().also { it.seed(Json.TOKEN, generation = 1) }
    private val client = BotApiClient(http)
    private val tokens = TokenManager(tokenStore, client, bus, InMemorySettingsStore(), clock)
    private val pairing = PairingCoordinator(client, tokens, recipients, clock, SequenceIdFactory("pair"))

    private suspend fun open(latestUpdate: Long? = null): PairingSession {
        http.reply(200, Json.noWebhook)
        http.reply(200, if (latestUpdate == null) Json.noUpdates else Json.updates(Json.update(latestUpdate)))
        return (pairing.begin() as Outcome.Success).value
    }

    private suspend fun poll(session: PairingSession, vararg updates: String): PairingSession {
        http.reply(200, Json.updates(*updates))
        return (pairing.poll(session) as Outcome.Success).value
    }

    @Test
    fun beginChecksTheWebhookThenReadsTheLatestUpdateId() = runTest {
        val session = open(latestUpdate = 40)
        assertEquals(40L, session.startUpdateId)
        assertEquals(clock.now().plusSeconds(300), session.expiresAt)
        assertEquals(listOf("getWebhookInfo", "getUpdates"), http.calls.map { it.method })
        val body = http.calls[1].body
        assertTrue(body.contains(""""offset":-1""") && body.contains(""""limit":1"""))
    }

    @Test
    fun withNoUpdatesTheStartIdIsZero() = runTest {
        assertEquals(0L, open().startUpdateId)
    }

    @Test
    fun aConfiguredWebhookIsAConflictAndIsNeverTouched() = runTest {
        http.reply(200, Json.webhook)
        val result = pairing.begin()
        assertEquals(FailureKind.CONFLICT, (result as Outcome.Failure).failure.kind)
        assertEquals(listOf("getWebhookInfo"), http.calls.map { it.method })
    }

    @Test
    fun onlyAPrivateHumanStartAfterTheSessionBeganBecomesACandidate() = runTest {
        val session = open(latestUpdate = 10)
        val polled = poll(
            session,
            Json.update(11, chatId = 1, chatType = "group"),
            Json.update(12, chatId = 2, chatType = "supergroup"),
            Json.update(13, chatId = 3, chatType = "channel"),
            Json.update(14, chatId = 4, isBot = true),
            Json.update(15, chatId = 5, date = 1_767_225_599),
            Json.update(16, chatId = 6, text = "hello"),
            Json.update(17, chatId = 7, text = "/startx"),
            Json.update(18, chatId = 8),
        )
        assertEquals(listOf(PrivateChatId(8)), polled.candidates.map { it.chatId })
        assertEquals(18L, polled.lastSeenUpdateId)
    }

    @Test
    fun startWithABotSuffixOrPayloadIsStillAnExplicitStart() = runTest {
        val session = open()
        val polled = poll(
            session,
            Json.update(1, chatId = 10, text = "/start@relay_test_bot"),
            Json.update(2, chatId = 11, text = "/start hello"),
        )
        assertEquals(2, polled.candidates.size)
    }

    @Test
    fun pollingUsesTheDocumentedParametersAndAdvancesTheOffset() = runTest {
        val session = open(latestUpdate = 10)
        val first = poll(session, Json.update(12))
        poll(first)
        val body = http.calls.last().body
        assertTrue(body.contains(""""offset":13"""))
        assertTrue(body.contains(""""limit":100"""))
        assertTrue(body.contains(""""timeout":0"""))
        assertTrue(body.contains(""""allowed_updates":["message"]"""))
    }

    @Test
    fun candidatesAreDeduplicatedAndCappedAtFive() = runTest {
        val session = open()
        val polled = poll(
            session,
            Json.update(1, chatId = 1), Json.update(2, chatId = 1),
            Json.update(3, chatId = 2), Json.update(4, chatId = 3), Json.update(5, chatId = 4),
            Json.update(6, chatId = 5), Json.update(7, chatId = 6), Json.update(8, chatId = 7),
        )
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), polled.candidates.map { it.chatId.value })
    }

    @Test
    fun nothingIsApprovedUntilTheUserConfirms() = runTest {
        val session = open()
        poll(session, Json.update(1, chatId = 9))
        assertTrue(recipients.list().isEmpty())
    }

    @Test
    fun confirmingApprovesThePrivateChatAndClosesTheSession() = runTest {
        val session = poll(open(), Json.update(1, chatId = 9, name = "Ann"))
        http.reply(200, Json.noUpdates) // acknowledgement
        val approval = (pairing.confirmLocally(session, session.candidates.single()) as Outcome.Success).value

        assertEquals(PrivateChatId(9), approval.privateChatId)
        assertEquals("Ann", approval.displayName)
        assertEquals(ApprovalState.APPROVED, approval.state)
        assertEquals(1L, approval.generation)
        assertTrue(http.calls.last().body.contains(""""offset":2"""))

        val reuse = pairing.poll(session)
        assertEquals(FailureKind.EXPIRED, (reuse as Outcome.Failure).failure.kind)
        val again = pairing.confirmLocally(session, session.candidates.single())
        assertTrue("a closed session cannot confirm again", again is Outcome.Failure)
        assertEquals(1, recipients.list().size)
    }

    @Test
    fun aChatThatDidNotAskToPairCannotBeConfirmed() = runTest {
        val session = poll(open(), Json.update(1, chatId = 9))
        val stranger = session.candidates.single().copy(chatId = PrivateChatId(1234))
        val result = pairing.confirmLocally(session, stranger)
        assertEquals(FailureKind.VALIDATION, (result as Outcome.Failure).failure.kind)
        assertTrue(recipients.list().isEmpty())
    }

    @Test
    fun anExpiredSessionIsDeniedForPollAndConfirm() = runTest {
        val session = poll(open(), Json.update(1, chatId = 9))
        clock.instant = clock.instant.plusSeconds(300)

        assertEquals(FailureKind.EXPIRED, (pairing.poll(session) as Outcome.Failure).failure.kind)
        val confirm = pairing.confirmLocally(session, session.candidates.single())
        assertTrue(confirm is Outcome.Failure)
        assertTrue(recipients.list().isEmpty())
    }

    @Test
    fun aSharedBotConflictCancelsTheSessionWithoutRetrying() = runTest {
        val session = open()
        http.reply(409, Json.error(409))
        val result = pairing.poll(session)
        assertEquals(FailureKind.CONFLICT, (result as Outcome.Failure).failure.kind)
        val requests = http.calls.size

        assertTrue(pairing.poll(session) is Outcome.Failure)
        assertEquals("no retry after a conflict", requests, http.calls.size)
    }

    @Test
    fun aPollTimeoutIsSurfacedAsTransientAndTheSessionStaysUsable() = runTest {
        val session = open()
        http.fail(java.net.SocketTimeoutException("slow"))
        val timeout = pairing.poll(session)
        assertEquals(FailureKind.TRANSIENT_NETWORK, (timeout as Outcome.Failure).failure.kind)
        assertFalse(timeout.failure.safeMessage.contains(Json.TOKEN))

        val recovered = poll(session, Json.update(1, chatId = 9))
        assertEquals(1, recovered.candidates.size)
    }

    @Test
    fun cancelAcknowledgesConsumedUpdatesAndInvalidatesTheSession() = runTest {
        val session = poll(open(latestUpdate = 5), Json.update(6, chatId = 9))
        http.reply(200, Json.noUpdates)
        pairing.cancel(session)

        assertTrue(http.calls.last().body.contains(""""offset":7"""))
        assertTrue(pairing.poll(session) is Outcome.Failure)
        assertTrue(recipients.list().isEmpty())
    }

    @Test
    fun onlyOneSessionCanBeOpenAtATime() = runTest {
        open()
        http.reply(200, Json.noWebhook)
        val second = pairing.begin()
        assertEquals(FailureKind.CONFLICT, (second as Outcome.Failure).failure.kind)
    }

    @Test
    fun theRecipientCapStopsANewChatButStillAllowsReapprovalOfAKnownOne() = runTest {
        for (id in 1L..20L) {
            recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(1000 + id), "R$id", null))
        }
        val session = poll(open(), Json.update(1, chatId = 5000), Json.update(2, chatId = 1001))
        val blocked = session.candidates.first { it.chatId.value == 5000L }
        val known = session.candidates.first { it.chatId.value == 1001L }

        val over = pairing.confirmLocally(session, blocked)
        assertEquals(FailureKind.VALIDATION, (over as Outcome.Failure).failure.kind)
        assertEquals(20, recipients.list().size)

        http.reply(200, Json.noUpdates)
        val reapproved = (pairing.confirmLocally(session, known) as Outcome.Success).value
        assertEquals(2L, reapproved.generation)
        assertEquals(20, recipients.list().size)
    }

    @Test
    fun recipientsAreRevokedIndependentlyAndReapprovalBumpsTheGenerationAgain() = runTest {
        val approvals = (1L..3L).map {
            (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(it), "R$it", null)) as Outcome.Success).value
        }
        val change = (recipients.revokeLocally(approvals[1].id) as Outcome.Success).value
        assertEquals(AuthorityChange.ApprovalRevoked(approvals[1].id, 2), change)
        assertEquals(listOf<AuthorityChange>(change), bus.changes)

        val states = recipients.list().associate { it.privateChatId.value to it.state }
        assertEquals(ApprovalState.APPROVED, states[1L])
        assertEquals(ApprovalState.REVOKED, states[2L])
        assertEquals(ApprovalState.APPROVED, states[3L])
        assertEquals(1L, recipients.list().first { it.privateChatId.value == 1L }.generation)

        val back = (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(2), "R2", null)) as Outcome.Success).value
        assertEquals(3L, back.generation)
        assertFalse(back.revokedAt != null)
    }
}
