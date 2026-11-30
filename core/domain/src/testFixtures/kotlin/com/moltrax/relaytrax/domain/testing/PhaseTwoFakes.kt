package com.moltrax.relaytrax.domain.testing

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.LockCredentialVerifier
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock

/** In-memory [SettingsStore] with the same atomic, validated update contract. */
class InMemorySettingsStore(
    initial: Settings = Settings.default(DeviceId("test-device")),
) : SettingsStore {
    private val state = MutableStateFlow(initial)

    override fun observe(): Flow<Settings> = state.asStateFlow()

    override suspend fun get(): Settings = state.value

    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Serialized like the real store, whose `edit` is atomic. */
    override suspend fun update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings> =
        lock.withLock { updateLocked(transform) }

    private fun updateLocked(transform: (Settings) -> Outcome<Settings>): Outcome<Settings> {
        val current = state.value
        val result = try {
            transform(current)
        } catch (error: IllegalArgumentException) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, "Invalid settings"))
        }
        return when (result) {
            is Outcome.Failure -> result
            is Outcome.Success -> {
                if (result.value.deviceId != current.deviceId) {
                    Outcome.Failure(Failure(FailureKind.VALIDATION, "Device id is immutable"))
                } else {
                    state.value = result.value
                    result
                }
            }
        }
    }
}

/** In-memory [ConsentStore]: unchanged decisions keep their generation. */
class InMemoryConsentStore(
    private val clock: Clock,
    private val bus: AuthorityChangeBus,
) : ConsentStore {
    private val snapshots = mutableMapOf<Feature, ConsentSnapshot>()

    override suspend fun get(feature: Feature): ConsentSnapshot =
        snapshots[feature] ?: ConsentSnapshot(feature, false, 0, null, 0)

    override suspend fun setLocalConsent(
        feature: Feature,
        enabled: Boolean,
        policyVersion: Int,
    ): Outcome<ConsentSnapshot> {
        if (enabled && policyVersion < 1) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, "Invalid policy version"))
        }
        val current = get(feature)
        if (current.enabled == enabled && (!enabled || current.policyVersion == policyVersion)) {
            return Outcome.Success(current)
        }
        val next = ConsentSnapshot(
            feature = feature,
            enabled = enabled,
            generation = current.generation + 1,
            grantedAt = if (enabled) clock.now() else null,
            policyVersion = if (enabled) policyVersion else 0,
        )
        snapshots[feature] = next
        bus.emit(AuthorityChange.ConsentChanged(feature, next.generation))
        return Outcome.Success(next)
    }
}

/** Scripted OS credential check. */
class FakeLockCredentialVerifier(
    var result: Outcome<Unit> = Outcome.Success(Unit),
) : LockCredentialVerifier {
    val requestedMethods = mutableListOf<LockMethod>()

    override suspend fun verify(method: LockMethod): Outcome<Unit> {
        requestedMethods += method
        return result
    }
}

/** Scripted monitoring controller. */
class FakeMonitoringController(
    var startResult: Outcome<MonitoringState> = Outcome.Success(MonitoringState.ACTIVE),
) : MonitoringController {
    private val status = MutableStateFlow(MonitoringStatus(MonitoringState.INACTIVE, null))
    var startCalls = 0
        private set
    var stopCalls = 0
        private set

    override suspend fun startLocally(): Outcome<MonitoringState> {
        startCalls++
        return startResult
    }

    override suspend fun stopLocally(): Outcome<Unit> {
        stopCalls++
        status.value = MonitoringStatus(MonitoringState.INACTIVE, null)
        return Outcome.Success(Unit)
    }

    override fun observe(): Flow<MonitoringStatus> = status

    fun emit(next: MonitoringStatus) {
        status.value = next
    }
}
