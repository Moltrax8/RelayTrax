package com.moltrax.relaytrax.data

import com.moltrax.relaytrax.data.repository.DataStoreCallLogWatermarkStore
import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallLogWatermarkStoreTest {

    private val settings = InMemorySettingsStore()
    private val store = DataStoreCallLogWatermarkStore(settings)
    private val t1 = Instant.parse("2026-01-01T00:00:00Z")
    private val t2 = Instant.parse("2026-01-02T00:00:00Z")

    private fun stored(outcome: Outcome<CallLogWatermark>) = (outcome as Outcome.Success).value

    @Test
    fun anUninitializedStoreReadsAsNull() = runBlocking {
        assertNull(store.read())
    }

    @Test
    fun anEmptyLogCanBeRecordedAndIsDistinctFromNotInitialized() = runBlocking {
        assertEquals(CallLogWatermark(0, Instant.EPOCH), stored(store.advance(CallLogWatermark(0, Instant.EPOCH))))
        assertEquals(CallLogWatermark(0, Instant.EPOCH), store.read())
    }

    @Test
    fun advanceOnlyMovesForwardAndReturnsTheStoredValue() = runBlocking {
        store.advance(CallLogWatermark(10, t2))
        val older = stored(store.advance(CallLogWatermark(5, t1)))
        assertEquals(CallLogWatermark(10, t2), older)
        assertEquals(CallLogWatermark(10, t2), store.read())

        assertEquals(CallLogWatermark(20, t2), stored(store.advance(CallLogWatermark(20, t1))))
        assertEquals(CallLogWatermark(20, t2), store.read())
    }

    @Test
    fun concurrentObserversCannotMoveItBackwards() = runBlocking {
        val results = (1L..50L).map { id ->
            async(kotlinx.coroutines.Dispatchers.Default) {
                store.advance(CallLogWatermark(id, t1.plusSeconds(id)))
            }
        }.awaitAll()
        assertTrue(results.all { it is Outcome.Success })
        assertEquals(CallLogWatermark(50, t1.plusSeconds(50)), store.read())
    }

    @Test
    fun theWatermarkLivesOnlyInSettingsWithNoSecondCopy() = runBlocking {
        store.advance(CallLogWatermark(7, t2))
        val current = settings.get()
        assertEquals(7L, current.lastCallLogId)
        assertEquals(t2, current.lastCallLogDate)
    }
}
