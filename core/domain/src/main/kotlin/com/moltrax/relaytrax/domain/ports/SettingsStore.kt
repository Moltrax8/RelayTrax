package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import kotlinx.coroutines.flow.Flow

/**
 * Validated, non-secret settings.
 *
 * [update] is an atomic validated read-modify-write. A rejected transform writes nothing.
 * The device id is immutable after first persist.
 */
interface SettingsStore {
    fun observe(): Flow<Settings>
    suspend fun get(): Settings
    suspend fun update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>
}
