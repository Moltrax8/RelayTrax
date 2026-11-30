package com.moltrax.relaytrax.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.delivery.RetentionScheduler
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ThemeMode
import com.moltrax.relaytrax.domain.Validation
import com.moltrax.relaytrax.domain.ports.AppLockController
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.feature.onboarding.OnboardingViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SettingsMessage { SAVED, INVALID_LABEL, INVALID_REGION, LOCK_UNAVAILABLE, FAILED }

data class SettingsUiState(
    val settings: Settings? = null,
    val message: SettingsMessage? = null,
)

/**
 * Every setting is validated here and written through [SettingsStore]; nothing starts or stops
 * monitoring as a side effect. The app lock is changed only through [AppLockController], which
 * checks the OS credential before enabling and clears the session when disabling.
 */
class SettingsViewModel(
    private val settings: SettingsStore,
    private val lock: AppLockController,
    private val retentionScheduler: RetentionScheduler,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settings.observe().collect { current -> _state.update { it.copy(settings = current) } }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    suspend fun setTheme(mode: ThemeMode): Outcome<Unit> = save { it.copy(theme = mode) }

    suspend fun setDeviceLabel(label: String): Outcome<Unit> {
        val normalized = OnboardingViewModel.normalizeLabel(label)
        if (!OnboardingViewModel.isValidLabel(normalized)) return reject(SettingsMessage.INVALID_LABEL)
        return save { it.copy(deviceLabel = normalized) }
    }

    /** An empty value clears the region. Existing rules keep the canonical numbers they were saved with. */
    suspend fun setPhoneRegion(region: String?): Outcome<Unit> {
        val normalized = region?.trim()?.uppercase()?.ifEmpty { null }
        if (normalized != null && !Validation.isIsoRegion(normalized)) return reject(SettingsMessage.INVALID_REGION)
        return save { it.copy(phoneRegion = normalized) }
    }

    suspend fun setRetention(days: Int): Outcome<Unit> {
        if (days !in Limits.RETENTION_DAYS_ALLOWED) return reject(SettingsMessage.FAILED)
        val result = save { it.copy(retentionDays = days) }
        if (result is Outcome.Success) retentionScheduler.schedule()
        return result
    }

    /** A preference only; it starts nothing now. */
    suspend fun setAutostart(enabled: Boolean): Outcome<Unit> = save { it.copy(autostart = enabled) }

    /** [method] is required when enabling and must be null when disabling. */
    suspend fun setAppLock(enabled: Boolean, method: LockMethod?): Outcome<Unit> {
        if (enabled == (method == null)) {
            return reject(SettingsMessage.FAILED)
        }
        val result = if (enabled) lock.enable(method!!) else lock.disable()
        return when (result) {
            is Outcome.Success -> {
                _state.update { it.copy(message = SettingsMessage.SAVED) }
                result
            }
            is Outcome.Failure -> {
                _state.update {
                    it.copy(
                        message = when (result.failure.kind) {
                            FailureKind.UNSUPPORTED -> SettingsMessage.LOCK_UNAVAILABLE
                            FailureKind.USER_CANCELLED -> null
                            else -> SettingsMessage.FAILED
                        },
                    )
                }
                result
            }
        }
    }

    suspend fun setLockTimeout(timeout: LockTimeout): Outcome<Unit> = save { it.copy(lockTimeout = timeout) }

    private suspend fun save(transform: (Settings) -> Settings): Outcome<Unit> =
        when (settings.update { Outcome.Success(transform(it)) }) {
            is Outcome.Success -> {
                _state.update { it.copy(message = SettingsMessage.SAVED) }
                Outcome.Success(Unit)
            }
            is Outcome.Failure -> reject(SettingsMessage.FAILED)
        }

    private fun reject(message: SettingsMessage): Outcome.Failure {
        _state.update { it.copy(message = message) }
        return Outcome.Failure(Failure(FailureKind.VALIDATION, "Setting was not accepted"))
    }
}
