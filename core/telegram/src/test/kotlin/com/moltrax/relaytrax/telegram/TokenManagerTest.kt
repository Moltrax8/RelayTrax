package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemoryTokenRecordStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenManagerTest {

    private val http = ScriptedHttp()
    private val store = InMemoryTokenRecordStore()
    private val bus = RecordingAuthorityChangeBus()
    private val settings = InMemorySettingsStore()
    private val manager = TokenManager(store, BotApiClient(http), bus, settings, FixedClock())

    private fun secret(text: String = Json.TOKEN) = Secret.copyOf(text.toByteArray())
    private fun generation(outcome: Outcome<TokenGeneration>) = (outcome as Outcome.Success).value.value

    @Test
    fun withNoTokenTheGenerationIsZero() = runTest {
        assertEquals(0L, generation(manager.currentGeneration()))
        assertEquals(FailureKind.NOT_FOUND, ((manager.current()) as Outcome.Failure).failure.kind)
    }

    @Test
    fun theFirstTokenIsCommittedAtGenerationOneWithMetadataAndAChangeEvent() = runTest {
        http.reply(200, Json.me)
        val result = manager.replaceAfterValidation(secret(), TokenGeneration(0))
        assertEquals(1L, generation(result))

        assertEquals(Json.TOKEN, store.tokenText())
        assertEquals(1L, generation(manager.currentGeneration()))
        assertEquals(123456789L, settings.get().botId)
        assertEquals("relay_test_bot", settings.get().botUsername)
        assertEquals(
            listOf<AuthorityChange>(AuthorityChange.TokenReplaced(TokenGeneration(0), TokenGeneration(1))),
            bus.changes,
        )
    }

    @Test
    fun failedValidationKeepsTheWorkingTokenAndEmitsNothing() = runTest {
        http.reply(200, Json.me)
        manager.replaceAfterValidation(secret(), TokenGeneration(0))
        bus.changes.clear()

        http.reply(401, Json.error(401))
        val replacement = "987654321:BBOtherSyntheticTokenValue-9876543"
        val result = manager.replaceAfterValidation(secret(replacement), TokenGeneration(1))

        assertEquals(FailureKind.AUTHENTICATION, (result as Outcome.Failure).failure.kind)
        assertEquals(Json.TOKEN, store.tokenText())
        assertEquals(1L, generation(manager.currentGeneration()))
        assertEquals("relay_test_bot", settings.get().botUsername)
        assertTrue(bus.changes.isEmpty())
    }

    @Test
    fun aSuccessfulRotationBumpsTheGenerationAndInvalidatesTheOldOne() = runTest {
        http.reply(200, Json.me)
        manager.replaceAfterValidation(secret(), TokenGeneration(0))
        bus.changes.clear()

        http.reply(200, Json.me)
        val replacement = "987654321:BBOtherSyntheticTokenValue-9876543"
        assertEquals(2L, generation(manager.replaceAfterValidation(secret(replacement), TokenGeneration(1))))
        assertEquals(replacement, store.tokenText())
        assertEquals(
            listOf<AuthorityChange>(AuthorityChange.TokenReplaced(TokenGeneration(1), TokenGeneration(2))),
            bus.changes,
        )
    }

    @Test
    fun aStaleExpectedGenerationIsRefusedBeforeAnyNetworkCall() = runTest {
        store.seed(Json.TOKEN, generation = 4)
        val result = manager.replaceAfterValidation(secret(), TokenGeneration(3))
        assertEquals(FailureKind.CONFLICT, (result as Outcome.Failure).failure.kind)
        assertTrue(http.calls.isEmpty())
        assertEquals(4L, generation(manager.currentGeneration()))
    }

    @Test
    fun somethingThatIsNotATokenNeverReachesTheNetwork() = runTest {
        for (bad in listOf("", "short", "no-colon-but-long-enough-0123456789", "has space:AAAAAAAAAAAAAAAAAAAAAAAA")) {
            val result = manager.replaceAfterValidation(secret(bad), TokenGeneration(0))
            assertEquals(bad, FailureKind.VALIDATION, (result as Outcome.Failure).failure.kind)
        }
        assertTrue(http.calls.isEmpty())
        assertNull(store.tokenText())
    }

    @Test
    fun aFailedWriteLeavesTheOldTokenMetadataAndEventsUntouched() = runTest {
        http.reply(200, Json.me)
        store.failWrites = true
        val result = manager.replaceAfterValidation(secret(), TokenGeneration(0))
        assertEquals(FailureKind.STORAGE, (result as Outcome.Failure).failure.kind)
        assertNull(store.tokenText())
        assertNull(settings.get().botId)
        assertTrue(bus.changes.isEmpty())
    }
}
