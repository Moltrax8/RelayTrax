package com.moltrax.relaytrax.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.moltrax.relaytrax.data.repository.DataStoreSettingsStore
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ThemeMode
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DataStoreSettingsStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FixedClock()
    private val ids = SequenceIdFactory("device")
    private lateinit var file: File

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun store(): DataStoreSettingsStore {
        file = File(temporaryFolder.newFolder("datastore"), "settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        return DataStoreSettingsStore(
            dataStore = dataStore,
            idFactory = ids,
            clock = clock,
            dispatchers = object : DispatcherProvider {
                override val io: CoroutineDispatcher = Dispatchers.IO
                override val default: CoroutineDispatcher = Dispatchers.Default
                override val main: CoroutineDispatcher = Dispatchers.IO
            },
        )
    }

    @Test
    fun `defaults are safe and the device id is persisted once`() = runBlocking {
        val store = store()
        val settings = store.get()

        assertEquals("This device", settings.deviceLabel)
        assertEquals(ThemeMode.SYSTEM, settings.theme)
        assertNull(settings.phoneRegion)
        assertFalse(settings.smsIncludeSim)
        assertTrue(settings.callCategories.isEmpty())
        assertEquals(setOf(CallField.CATEGORY, CallField.DURATION), settings.callFields)
        assertFalse(settings.autostart)
        assertEquals(30, settings.retentionDays)
        assertFalse(settings.appLockEnabled)
        assertNull(settings.appLockMethod)
        assertEquals(MonitoringIntent.INACTIVE, settings.monitoringIntent)
        assertEquals(0, settings.disclosureVersion)
        assertNull(settings.onboardingCompletedAt)

        val firstId = settings.deviceId
        assertEquals(firstId, store.get().deviceId)
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("relaytrax-token"))
    }

    @Test
    fun `invalid transforms write nothing`() = runBlocking {
        val store = store()
        val before = store.get()

        val invalidRetention = store.update { current ->
            Outcome.Success(current.copy(retentionDays = 31))
        }
        assertEquals(FailureKind.VALIDATION, (invalidRetention as Outcome.Failure).failure.kind)
        assertEquals(before.retentionDays, store.get().retentionDays)

        val invalidLabel = store.update { current ->
            Outcome.Success(current.copy(deviceLabel = ""))
        }
        assertEquals(FailureKind.VALIDATION, (invalidLabel as Outcome.Failure).failure.kind)
        assertEquals(before.deviceLabel, store.get().deviceLabel)

        val invalidLock = store.update { current ->
            Outcome.Success(current.copy(appLockEnabled = true, appLockMethod = null))
        }
        assertEquals(FailureKind.VALIDATION, (invalidLock as Outcome.Failure).failure.kind)
        assertFalse(store.get().appLockEnabled)

        val immutableId = store.update { current ->
            Outcome.Success(current.copy(deviceId = DeviceId("other-device")))
        }
        assertEquals(FailureKind.VALIDATION, (immutableId as Outcome.Failure).failure.kind)
        assertEquals(before.deviceId, store.get().deviceId)
    }

    @Test
    fun `explicit failures from the transform abort the write`() = runBlocking {
        val store = store()
        val before = store.get()

        val rejected = store.update {
            Outcome.Failure(
                com.moltrax.relaytrax.domain.Failure(
                    FailureKind.VALIDATION,
                    "Rejected by caller",
                ),
            )
        }
        assertEquals(FailureKind.VALIDATION, (rejected as Outcome.Failure).failure.kind)
        assertEquals(before, store.get())
    }

    @Test
    fun `concurrent updates cannot partially merge sets`() = runBlocking {
        val store = store()
        store.get()

        val updates = CallKind.entries.map { kind ->
            async(Dispatchers.Default) {
                store.update { current ->
                    Outcome.Success(current.copy(callCategories = current.callCategories + kind))
                }
            }
        }
        val results = updates.awaitAll()
        assertTrue("failed updates: ${results.filterIsInstance<Outcome.Failure>().map { it.failure }}", results.all { it is Outcome.Success })

        val final = store.get()
        assertEquals(CallKind.entries.toSet(), final.callCategories)

        val lock = store.update { current ->
            Outcome.Success(
                current.copy(
                    appLockEnabled = true,
                    appLockMethod = LockMethod.BIOMETRIC,
                ),
            )
        }
        assertTrue(lock is Outcome.Success)
        assertNotNull(store.get().appLockMethod)
    }
}
