package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryRecipientStore
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemoryTokenRecordStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticTestUseCaseTest {

    private val clock = FixedClock()
    private val http = ScriptedHttp()
    private val bus = RecordingAuthorityChangeBus()
    private val recipients = InMemoryRecipientStore(clock, bus)
    private val tokenStore = InMemoryTokenRecordStore().also { it.seed(Json.TOKEN, generation = 2) }
    private val client = BotApiClient(http)
    private val settings = InMemorySettingsStore()
    private val tokens = TokenManager(tokenStore, client, bus, settings, clock)
    private val useCase = SyntheticTestUseCase(TelegramTransport(client, tokens), recipients, tokens, settings, clock)

    private suspend fun approve(chat: Long = 777): RecipientApproval =
        (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(chat), "Ann", null)) as Outcome.Success).value

    private fun destination(approval: RecipientApproval, token: Long = 2) = ApprovedDestination(
        approvalId = approval.id,
        chatId = approval.privateChatId,
        generation = approval.generation,
        expectedTokenGeneration = TokenGeneration(token),
    )

    @Test
    fun anApprovedRecipientGetsOnlyTheFixedFictionalNotice() = runTest {
        val approval = approve()
        http.reply(200, Json.sent(7))
        assertEquals(SendOutcome.Sent("7"), useCase.run(destination(approval)))

        val body = http.calls.single().body
        assertTrue(body.contains("Synthetic test - not a real message"))
        assertTrue(body.contains(""""chat_id":777"""))
        assertFalse(body.contains("+1"))
    }

    @Test
    fun anUnknownOrRevokedRecipientIsRefusedWithoutAnyRequest() = runTest {
        val approval = approve()
        val unknown = destination(approval).copy(approvalId = com.moltrax.relaytrax.domain.RecipientId("nobody"))
        assertEquals(FailureKind.NO_RECIPIENT, (useCase.run(unknown) as SendOutcome.Permanent).failure.kind)

        recipients.revokeLocally(approval.id)
        assertEquals(
            FailureKind.PERMANENT_DESTINATION,
            (useCase.run(destination(approval)) as SendOutcome.Permanent).failure.kind,
        )
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun aStaleApprovalGenerationIsRefused() = runTest {
        val approval = approve()
        recipients.revokeLocally(approval.id)
        val reapproved = approve()
        assertEquals(3L, reapproved.generation)

        val stale = destination(reapproved).copy(generation = 1)
        assertEquals(FailureKind.CONFLICT, (useCase.run(stale) as SendOutcome.Permanent).failure.kind)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun aRotatedTokenRefusesTheOldDestination() = runTest {
        val approval = approve()
        val old = destination(approval, token = 1)
        assertEquals(FailureKind.CONFLICT, (useCase.run(old) as SendOutcome.Permanent).failure.kind)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun noTokenMeansNoSend() = runTest {
        val approval = approve()
        tokenStore.clear()
        assertTrue(useCase.run(destination(approval)) is SendOutcome.Permanent)
        assertTrue(http.calls.isEmpty())
    }
}
