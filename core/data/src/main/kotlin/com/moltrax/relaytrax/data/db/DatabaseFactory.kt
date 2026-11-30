package com.moltrax.relaytrax.data.db

import android.content.Context
import androidx.room.Room
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Opens the Room database without a destructive fallback.
 *
 * A migration failure or unreadable file returns a typed failure; the caller shows the
 * migration-failure screen and offers an explicit local reset.
 */
class DatabaseFactory(
    private val context: Context,
    private val dispatchers: DispatcherProvider,
) {
    private var opened: RelayDatabase? = null

    suspend fun open(): Outcome<RelayDatabase> = withContext(dispatchers.io) {
        var database: RelayDatabase? = null
        try {
            database = Room.databaseBuilder(
                context.applicationContext,
                RelayDatabase::class.java,
                RelayDatabase.NAME,
            )
                .addMigrations(*MIGRATIONS)
                .build()
            // Force the open/migration now so failures surface at startup, not on first use.
            database.openHelper.writableDatabase
            opened = database
            Outcome.Success(database)
        } catch (cancellation: CancellationException) {
            database?.close()
            throw cancellation
        } catch (error: IllegalStateException) {
            database?.close()
            Outcome.Failure(
                Failure(
                    FailureKind.STORAGE,
                    if (error.message.orEmpty().contains("migration", ignoreCase = true)) {
                        "Local database migration failed"
                    } else {
                        "Local database could not be opened"
                    },
                ),
            )
        } catch (error: Exception) {
            database?.close()
            Outcome.Failure(Failure(FailureKind.STORAGE, "Local database could not be opened"))
        }
    }

    suspend fun deleteDatabase(): Boolean = withContext(dispatchers.io) {
        close()
        context.deleteDatabase(RelayDatabase.NAME)
    }

    /** Closes the opened database so an explicit local reset can delete its files. */
    fun close() {
        opened?.close()
        opened = null
    }

    /** Test-only check that the on-disk database exists. */
    fun databaseFile(): File = context.getDatabasePath(RelayDatabase.NAME)
}
