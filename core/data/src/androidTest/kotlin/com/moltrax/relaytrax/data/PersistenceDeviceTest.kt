package com.moltrax.relaytrax.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moltrax.relaytrax.data.db.DatabaseFactory
import com.moltrax.relaytrax.data.repository.DataStoreSettingsStore
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device persistence coverage: a real file-backed Room database and a real DataStore file.
 * Robolectric covers the same contracts on the JVM, but this test proves them on the target
 * device filesystem and SQLite build.
 */
@RunWith(AndroidJUnit4::class)
class PersistenceDeviceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dispatchers = object : DispatcherProvider {
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
        override val main: CoroutineDispatcher = Dispatchers.IO
    }
    private val scopes = mutableListOf<CoroutineScope>()
    private lateinit var databaseFactory: DatabaseFactory

    @Before
    fun cleanBefore(): Unit = runBlocking {
        DatabaseFactory(context, dispatchers).deleteDatabase()
        settingsFile().delete()
    }

    @After
    fun cleanAfter(): Unit = runBlocking {
        if (::databaseFactory.isInitialized) {
            databaseFactory.close()
        }
        scopes.forEach(CoroutineScope::cancel)
        DatabaseFactory(context, dispatchers).deleteDatabase()
        settingsFile().delete()
    }

    @Test
    fun fileBackedDatabaseOpensWithForeignKeysEnabled() = runBlocking {
        databaseFactory = DatabaseFactory(context, dispatchers)
        val opened = databaseFactory.open() as Outcome.Success
        val database = opened.value

        database.openHelper.readableDatabase.query("PRAGMA foreign_keys").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        database.openHelper.readableDatabase
            .query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
            .use { cursor ->
                val tables = buildSet {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
                assertTrue(
                    tables.containsAll(setOf("sms_rules", "recipient_approvals", "deliveries")),
                )
            }
    }

    @Test
    fun settingsSurviveADatastoreReopenAndKeepTheDeviceId() = runBlocking {
        val first = store(newScope())
        val initial: Settings = first.get()
        val updated = first.update { current ->
            Outcome.Success(current.copy(deviceLabel = "Kitchen phone"))
        }
        assertTrue(updated is Outcome.Success)
        scopes.removeAt(scopes.lastIndex).cancel()

        val second = store(newScope())
        val reopened = second.get()
        assertEquals("Kitchen phone", reopened.deviceLabel)
        assertEquals(initial.deviceId, reopened.deviceId)

        val rejected = second.update { current ->
            Outcome.Success(current.copy(retentionDays = 0))
        }
        assertEquals(FailureKind.VALIDATION, (rejected as Outcome.Failure).failure.kind)
    }

    private fun newScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add)

    private fun store(scope: CoroutineScope) = DataStoreSettingsStore(
        dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { settingsFile() },
        ),
        idFactory = SequenceIdFactory("device"),
        clock = FixedClock(),
        dispatchers = dispatchers,
    )

    private fun settingsFile(): File =
        File(context.filesDir, "device-test/settings.preferences_pb").also { file ->
            file.parentFile?.mkdirs()
        }
}
