package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.GuardedArea
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockSession
import com.moltrax.relaytrax.domain.LockState
import com.moltrax.relaytrax.domain.Outcome
import kotlinx.coroutines.flow.StateFlow

/**
 * Optional local app lock. The operating system owns the credential; the app never stores
 * a PIN or secret. State is runtime-only and fails closed after process recreation.
 */
interface AppLockController {
    val state: StateFlow<LockState>

    suspend fun enable(method: LockMethod): Outcome<Unit>
    suspend fun disable(): Outcome<Unit>
    suspend fun authenticate(): Outcome<LockSession>

    /** Expires the session per the configured timeout; the default locks immediately. */
    fun onBackground()

    /** Re-evaluates a timed session when the app returns to the foreground. */
    fun onForeground()

    /** Guarded areas need an unlocked session when the lock is enabled. */
    fun canAccess(area: GuardedArea): Boolean
}

/**
 * Platform credential check, implemented with the OS prompt in `:app`. Cancellation maps to
 * `FailureKind.USER_CANCELLED` and leaves the app locked.
 */
interface LockCredentialVerifier {
    suspend fun verify(method: LockMethod): Outcome<Unit>
}
