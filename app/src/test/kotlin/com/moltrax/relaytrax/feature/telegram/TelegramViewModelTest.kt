package com.moltrax.relaytrax.feature.telegram

import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryRecipientStore
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemoryTokenRecordStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import com.moltrax.relaytrax.telegram.BotApiClient
import com.moltrax.relaytrax.telegram.HttpResponse
import com.moltrax.relaytrax.telegram.PairingCoordinator
import com.moltrax.relaytrax.telegram.SyntheticTestUseCase
import com.moltrax.relaytrax.telegram.TelegramHttp
import com.moltrax.relaytrax.telegram.TelegramTransport
import com.moltrax.relaytrax.telegram.TokenManager
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private class FakeHttp : TelegramHttp {
    private val script = ArrayDeque<() -> HttpResponse>()
    val methods = mutableListOf<String>()

    fun reply(status: Int, body: String) { script += { HttpResponse(status, body.toByteArray()) } }
    fun fail(error: IOException) { script += { throw error } }

    override suspend fun post(method: String, token: ByteArray, jsonBody: String): HttpResponse {
        methods += method
        return (script.removeFirstOrNull() ?: error("unexpected request to $method"))()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TelegramViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val token = "123456789:AAExampleSyntheticTokenValue-0123456"
    private val me = """{"ok":true,"result":{"id":123456789,"is_bot":true,"first_name":"Relay Bot","username":"relay_test_bot"}}"""
    private val none = """{"ok":true,"result":[]}"""
    private val noWebhook = """{"ok":true,"result":{"url":""}}"""
    private fun start(id: Long, chat: Long) =
        """{"ok":true,"result":[{"update_id":$id,"message":{"message_id":1,"from":{"id":$chat,"is_bot":false,"first_name":"Ann"},""" +
            """"chat":{"id":$chat,"type":"private","first_name":"Ann"},"date":1767225700,"text":"/start"}}]}"""

    private val clock = FixedClock()
    private val http = FakeHttp()
    private val bus = RecordingAuthorityChangeBus()
    private val settings = InMemorySettingsStore()
    private val recipients = InMemoryRecipientStore(clock, bus)
    private val tokenStore = InMemoryTokenRecordStore()
    private val client = BotApiClient(http)
    private val tokens = TokenManager(tokenStore, client, bus, settings, clock)

    private fun viewModel() = TelegramViewModel(
        settings = settings,
        tokens = tokens,
        pairing = PairingCoordinator(client, tokens, recipients, clock, SequenceIdFactory("p")),
        recipients = recipients,
        syntheticTest = SyntheticTestUseCase(TelegramTransport(client, tokens), recipients, tokens, settings, clock),
        pollIntervalMillis = 2_000,
    )

    @Test
    fun savingAValidTokenShowsTheBotAndNeverExposesTheToken() = runTest {
        val vm = viewModel()
        http.reply(200, me)
        vm.saveToken("  $token  ")

        val state = vm.state.value
        assertEquals("relay_test_bot", state.botUsername)
        assertEquals(1L, state.tokenGeneration)
        assertEquals(TelegramMessage.TOKEN_SAVED, state.message)
        assertFalse(state.toString().contains(token))
        assertFalse(state.busy)
    }

    @Test
    fun aRejectedReplacementKeepsTheWorkingToken() = runTest {
        val vm = viewModel()
        http.reply(200, me)
        vm.saveToken(token)

        http.reply(401, """{"ok":false}""")
        vm.saveToken("987654321:BBOtherSyntheticTokenValue-9876543")

        assertEquals(TelegramMessage.TOKEN_REJECTED, vm.state.value.message)
        assertEquals(1L, vm.state.value.tokenGeneration)
        assertEquals(token, tokenStore.tokenText())
    }

    @Test
    fun garbageIsReportedAsNotAToken() = runTest {
        val vm = viewModel()
        vm.saveToken("hello")
        assertEquals(TelegramMessage.TOKEN_INVALID, vm.state.value.message)
        assertTrue(http.methods.isEmpty())
    }

    @Test
    fun pairingFindsACandidateAndOnlyALocalTapApprovesIt() = runTest {
        tokenStore.seed(token, 1)
        val vm = viewModel()
        http.reply(200, noWebhook)
        http.reply(200, none)
        http.reply(200, start(5, chat = 900))

        vm.startPairing()
        advanceTimeBy(2_001)
        runCurrent()

        val session = vm.state.value.pairing!!
        assertEquals(listOf(PrivateChatId(900)), session.candidates.map { it.chatId })
        assertTrue("not approved yet", recipients.list().isEmpty())

        http.reply(200, none) // acknowledgement
        val approval = (vm.confirm(session.candidates.single()) as Outcome.Success).value
        assertEquals(ApprovalState.APPROVED, approval.state)
        assertNull(vm.state.value.pairing)
        assertEquals(TelegramMessage.APPROVED, vm.state.value.message)
        assertEquals(listOf("Ann"), vm.state.value.recipients.map { it.displayName })
    }

    @Test
    fun aConfiguredWebhookIsReportedAndNoSessionOpens() = runTest {
        tokenStore.seed(token, 1)
        val vm = viewModel()
        http.reply(200, """{"ok":true,"result":{"url":"https://example.invalid/h"}}""")

        vm.startPairing()
        runCurrent()

        assertEquals(TelegramMessage.WEBHOOK, vm.state.value.message)
        assertNull(vm.state.value.pairing)
    }

    @Test
    fun aSharedBotConflictStopsPairingAndSaysSo() = runTest {
        tokenStore.seed(token, 1)
        val vm = viewModel()
        http.reply(200, noWebhook)
        http.reply(200, none)
        http.reply(409, """{"ok":false}""")

        vm.startPairing()
        advanceTimeBy(2_001)
        runCurrent()

        assertEquals(TelegramMessage.SHARED_BOT, vm.state.value.message)
        assertNull(vm.state.value.pairing)
    }

    @Test
    fun cancellingPairingClosesTheSessionAndStopsPolling() = runTest {
        tokenStore.seed(token, 1)
        val vm = viewModel()
        http.reply(200, noWebhook)
        http.reply(200, none)
        vm.startPairing()
        runCurrent()
        assertTrue(vm.state.value.pairing != null)

        vm.cancelPairing()
        val requests = http.methods.size
        advanceTimeBy(10_000)
        runCurrent()

        assertNull(vm.state.value.pairing)
        assertEquals("no polling after cancel", requests, http.methods.size)
    }

    @Test
    fun revokingOneRecipientLeavesTheOthersUsable() = runTest {
        tokenStore.seed(token, 1)
        val first = (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(1), "One", null)) as Outcome.Success).value
        recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(2), "Two", null))
        val vm = viewModel()

        vm.revoke(first.id)

        assertEquals(listOf(true, false), vm.state.value.recipients.map { it.revoked })
        assertEquals(TelegramMessage.REVOKED, vm.state.value.message)
    }

    @Test
    fun theSyntheticTestReportsEachOutcomeAccurately() = runTest {
        tokenStore.seed(token, 1)
        val approval = (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(1), "One", null)) as Outcome.Success).value
        val vm = viewModel()

        http.reply(200, """{"ok":true,"result":{"message_id":3}}""")
        assertTrue(vm.sendTest(approval.id) is SendOutcome.Sent)
        assertEquals(TelegramMessage.TEST_SENT, vm.state.value.message)

        http.reply(429, """{"ok":false,"parameters":{"retry_after":5}}""")
        vm.sendTest(approval.id)
        assertEquals(TelegramMessage.TEST_RETRY, vm.state.value.message)

        http.fail(SocketTimeoutException("slow"))
        vm.sendTest(approval.id)
        assertEquals(TelegramMessage.TEST_UNSURE, vm.state.value.message)

        recipients.revokeLocally(approval.id)
        vm.sendTest(approval.id)
        assertEquals(TelegramMessage.TEST_REFUSED, vm.state.value.message)
    }
}
