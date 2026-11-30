package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.GuardedArea
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockSession
import com.moltrax.relaytrax.domain.LockState
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.AppLockController
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.LockCredentialVerifier
import com.moltrax.relaytrax.domain.ports.MonotonicClock
import com.moltrax.relaytrax.domain.ports.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * App lock state machine over the OS credential.
 *
 * The persisted facts are only "enabled" and the method. The unlocked state is runtime-only
 * and starts [LockState.Locked] in every new process. Until the persisted settings have been
 * read, the lock is assumed enabled so nothing is exposed before the real value is known.
 */
class AndroidAppLockController(
    private val settings: SettingsStore,
    private val verifier: LockCredentialVerifier,
    private val clock: Clock,
    private val monotonic: MonotonicClock,
    scope: CoroutineScope,
) : AppLockController {

    private val _state = MutableStateFlow<LockState>(LockState.Locked)
    override val state: StateFlow<LockState> = _state.asStateFlow()

    @Volatile private var enabled = true
    @Volatile private var method: LockMethod? = null
    @Volatile private var timeout = LockTimeout.IMMEDIATE
    @Volatile private var backgroundedAtMillis: Long? = null

    init {
        scope.launch {
            settings.observe().collect { current ->
                enabled = current.appLockEnabled
                method = current.appLockMethod
                timeout = current.lockTimeout
                if (!current.appLockEnabled) {
                    _state.value = LockState.Locked
                }
            }
        }
    }

    override suspend fun enable(method: LockMethod): Outcome<Unit> {
        when (val verified = verifier.verify(method)) {
            is Outcome.Failure -> return verified
            is Outcome.Success -> Unit
        }
        val updated = settings.update { current ->
            Outcome.Success(current.copy(appLockEnabled = true, appLockMethod = method))
        }
        return when (updated) {
            is Outcome.Failure -> updated
            is Outcome.Success -> {
                enabled = true
                this.method = method
                _state.value = LockState.Unlocked(LockSession(method, clock.now()))
                Outcome.Success(Unit)
            }
        }
    }

    override suspend fun disable(): Outcome<Unit> {
        val updated = settings.update { current ->
            Outcome.Success(current.copy(appLockEnabled = false, appLockMethod = null))
        }
        return when (updated) {
            is Outcome.Failure -> updated
            is Outcome.Success -> {
                enabled = false
                method = null
                backgroundedAtMillis = null
                _state.value = LockState.Locked
                Outcome.Success(Unit)
            }
        }
    }

    override suspend fun authenticate(): Outcome<LockSession> {
        val chosen = method ?: settings.get().appLockMethod
            ?: return Outcome.Failure(Failure(FailureKind.VALIDATION, "App lock is not enabled"))
        return when (val verified = verifier.verify(chosen)) {
            is Outcome.Failure -> {
                _state.value = LockState.Locked
                verified
            }
            is Outcome.Success -> {
                val session = LockSession(chosen, clock.now())
                backgroundedAtMillis = null
                _state.value = LockState.Unlocked(session)
                Outcome.Success(session)
            }
        }
    }

    override fun onBackground() {
        if (_state.value !is LockState.Unlocked) return
        if (timeout == LockTimeout.IMMEDIATE) {
            _state.value = LockState.Locked
        } else {
            backgroundedAtMillis = monotonic.elapsedMillis()
        }
    }

    override fun onForeground() {
        expireIfTimedOut()
    }

    override fun canAccess(area: GuardedArea): Boolean {
        if (!enabled) return true
        expireIfTimedOut()
        return _state.value is LockState.Unlocked
    }

    private fun expireIfTimedOut() {
        val since = backgroundedAtMillis ?: return
        if (_state.value !is LockState.Unlocked) {
            backgroundedAtMillis = null
            return
        }
        if (monotonic.elapsedMillis() - since >= timeoutMillis(timeout)) {
            backgroundedAtMillis = null
            _state.value = LockState.Locked
        }
    }

    private fun timeoutMillis(value: LockTimeout): Long = when (value) {
        LockTimeout.IMMEDIATE -> 0L
        LockTimeout.THIRTY_SECONDS -> 30_000L
        LockTimeout.ONE_MINUTE -> 60_000L
        LockTimeout.FIVE_MINUTES -> 300_000L
    }
}
