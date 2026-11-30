package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import kotlinx.coroutines.flow.Flow

/**
 * The only way UI starts or stops monitoring. P02 ships an explicit unavailable
 * implementation; the real Android implementation arrives in P08.
 */
interface MonitoringController {
    suspend fun startLocally(): Outcome<MonitoringState>

    /** Always reachable. Invalidates intent, emits `MonitoringStopped` and closes sources. */
    suspend fun stopLocally(): Outcome<Unit>

    fun observe(): Flow<MonitoringStatus>
}
