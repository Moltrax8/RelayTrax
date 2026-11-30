package com.moltrax.relaytrax.monitoring

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.MonitoringController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * P02 production controller: monitoring cannot start yet, and says so.
 *
 * There is no mock success. The real Android implementation arrives with P08.
 */
class UnavailableMonitoringController(
    private val authorityChanges: AuthorityChangeBus,
) : MonitoringController {

    override suspend fun startLocally(): Outcome<MonitoringState> = Outcome.Failure(
        Failure(FailureKind.UNSUPPORTED, "Monitoring is not available in this build yet"),
    )

    override suspend fun stopLocally(): Outcome<Unit> {
        authorityChanges.emit(AuthorityChange.MonitoringStopped)
        return Outcome.Success(Unit)
    }

    override fun observe(): Flow<MonitoringStatus> =
        flowOf(MonitoringStatus(MonitoringState.BLOCKED, null))
}
