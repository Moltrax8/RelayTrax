package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BotApiClientTest {

    private val http = ScriptedHttp()
    private val client = BotApiClient(http)
    private fun secret() = Secret.copyOf(Json.TOKEN.toByteArray())

    private fun failureOf(outcome: Outcome<*>) = (outcome as Outcome.Failure).failure

    @Test
    fun validTokenYieldsOnlyTheBotIdentity() = runTest {
        http.reply(200, Json.me)
        val identity = (client.validateIdentity(secret()) as Outcome.Success).value
        assertEquals(123456789L, identity.botId)
        assertEquals("relay_test_bot", identity.username)
        assertEquals("Relay Bot", identity.displayName)
        assertEquals("getMe", http.calls.single().method)
        assertEquals(Json.TOKEN, http.calls.single().token)
    }

    @Test
    fun anInvalidTokenIsRejectedWithoutEchoingAnything() = runTest {
        for (status in listOf(401, 404)) {
            http.reply(status, Json.error(status))
            val failure = failureOf(client.validateIdentity(secret()))
            assertEquals(FailureKind.AUTHENTICATION, failure.kind)
            assertFalse(failure.safeMessage.contains(Json.TOKEN))
            assertFalse(failure.safeMessage.contains("777"))
            assertFalse(failure.safeMessage.contains("synthetic"))
        }
    }

    @Test
    fun aTokenThatIsNotABotIsRejected() = runTest {
        http.reply(200, """{"ok":true,"result":{"id":1,"is_bot":false,"first_name":"Ann","username":"ann"}}""")
        assertEquals(FailureKind.AUTHENTICATION, failureOf(client.validateIdentity(secret())).kind)
    }

    @Test
    fun malformedAndUnexpectedRepliesAreUnverified() = runTest {
        http.reply(200, "<html>not json</html>")
        assertEquals(FailureKind.VERIFICATION, failureOf(client.validateIdentity(secret())).kind)
        http.reply(200, """{"ok":false}""")
        assertEquals(FailureKind.VERIFICATION, failureOf(client.validateIdentity(secret())).kind)
        http.reply(302, "")
        assertEquals(FailureKind.VERIFICATION, failureOf(client.validateIdentity(secret())).kind)
    }

    @Test
    fun anOversizedReplyIsUnverifiedAndATimeoutIsTransient() = runTest {
        http.fail(ResponseTooLargeException())
        assertEquals(FailureKind.VERIFICATION, failureOf(client.validateIdentity(secret())).kind)
        http.fail(SocketTimeoutException("slow"))
        assertEquals(FailureKind.TRANSIENT_NETWORK, failureOf(client.validateIdentity(secret())).kind)
    }

    @Test
    fun webhookInfoReportsOnlyWhetherOneIsConfigured() = runTest {
        http.reply(200, Json.noWebhook)
        assertFalse((client.getWebhookInfo(secret()) as Outcome.Success).value.configured)
        http.reply(200, Json.webhook)
        val info = (client.getWebhookInfo(secret()) as Outcome.Success).value
        assertTrue(info.configured)
        assertFalse(info.toString().contains("example"))
    }

    @Test
    fun getUpdatesSendsTheBoundedParametersAndParsesUpdates() = runTest {
        http.reply(200, Json.updates(Json.update(10), Json.update(11, chatType = "group")))
        val updates = (client.getUpdates(secret(), 5, 100, 0, listOf("message")) as Outcome.Success).value
        assertEquals(listOf(10L, 11L), updates.map { it.updateId })
        val body = http.calls.single().body
        assertTrue(body.contains(""""offset":5"""))
        assertTrue(body.contains(""""limit":100"""))
        assertTrue(body.contains(""""timeout":0"""))
        assertTrue(body.contains(""""allowed_updates":["message"]"""))
    }

    @Test
    fun aSharedBotConflictIsATypedFailure() = runTest {
        http.reply(409, Json.error(409))
        val failure = failureOf(client.getUpdates(secret(), 1, 100, 0, listOf("message")))
        assertEquals(FailureKind.CONFLICT, failure.kind)
        assertFalse(failure.safeMessage.contains(Json.TOKEN))
    }
}
