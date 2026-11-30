package com.moltrax.relaytrax.domain

import java.time.Instant

/** Screens that need an unlocked session. Emergency stop is deliberately not an area. */
enum class GuardedArea { HISTORY, SETTINGS, DESTINATIONS }

data class LockSession(val method: LockMethod, val unlockedAt: Instant)

/** Runtime lock state. It is never persisted, so a new process always starts [Locked]. */
sealed interface LockState {
    data object Locked : LockState
    data class Unlocked(val session: LockSession) : LockState
}

/** Runtime monitoring status: state plus start time, never a stored intention. */
data class MonitoringStatus(
    val state: MonitoringState,
    val startedAt: Instant?,
)
