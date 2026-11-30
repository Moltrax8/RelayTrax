package com.moltrax.relaytrax.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.GuardedArea
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.domain.ports.AppLockController
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DashboardMessage {
    NOT_READY,
    LOCKED,
    UNAVAILABLE,
    START_FAILED,
    STARTED,
    STOPPED,
    STOP_FAILED,
}

data class DashboardState(
    val status: MonitoringStatus = MonitoringStatus(MonitoringState.INACTIVE, null),
    val onboardingComplete: Boolean = false,
    val readiness: Readiness? = null,
    val message: DashboardMessage? = null,
)

/**
 * Dashboard state holder. Start is checked against readiness and the lock; stop is always
 * available and never depends on either.
 */
class DashboardViewModel(
    private val settings: SettingsStore,
    private val readinessInputs: ReadinessInputProvider,
    private val monitoring: MonitoringController,
    private val lock: AppLockController,
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            monitoring.observe().collect { status -> _state.update { it.copy(status = status) } }
        }
        viewModelScope.launch {
            settings.observe().collect { current ->
                _state.update { it.copy(onboardingComplete = current.onboardingCompletedAt != null) }
            }
        }
        viewModelScope.launch { refreshReadiness() }
    }

    suspend fun refreshReadiness() {
        val readiness = ReadinessPolicy.evaluateAny(readinessInputs.current())
        _state.update { it.copy(readiness = readiness) }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    suspend fun requestStart(): Outcome<MonitoringState> {
        if (!lock.canAccess(GuardedArea.SETTINGS)) {
            // Start needs an unlocked app; cancellation leaves it locked and not started.
            if (lock.authenticate() is Outcome.Failure) return fail(DashboardMessage.LOCKED, FailureKind.AUTHENTICATION)
        }
        val readiness = ReadinessPolicy.evaluateAny(readinessInputs.current())
        _state.update { it.copy(readiness = readiness) }
        if (readiness is Readiness.Blocked) return fail(DashboardMessage.NOT_READY, FailureKind.VALIDATION)

        return when (val started = monitoring.startLocally()) {
            is Outcome.Success -> {
                _state.update { it.copy(message = DashboardMessage.STARTED) }
                started
            }
            is Outcome.Failure -> {
                val message = if (started.failure.kind == FailureKind.UNSUPPORTED) {
                    DashboardMessage.UNAVAILABLE
                } else {
                    DashboardMessage.START_FAILED
                }
                _state.update { it.copy(message = message) }
                started
            }
        }
    }

    suspend fun stop(): Outcome<Unit> {
        val result = monitoring.stopLocally()
        _state.update {
            it.copy(message = if (result is Outcome.Success) DashboardMessage.STOPPED else DashboardMessage.STOP_FAILED)
        }
        return result
    }

    private fun fail(message: DashboardMessage, kind: FailureKind): Outcome.Failure {
        _state.update { it.copy(message = message) }
        return Outcome.Failure(Failure(kind, "Start was not allowed"))
    }
}
