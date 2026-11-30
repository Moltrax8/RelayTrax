package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.GuardedArea
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockState
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.testing.FakeLockCredentialVerifier
import com.moltrax.relaytrax.domain.testing.FakeMonotonicClock
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidAppLockControllerTest {

    private val base = Settings.default(DeviceId("device"))
    private val verifier = FakeLockCredentialVerifier()
    private val monotonic = FakeMonotonicClock()

    private fun TestScope.controller(
        settings: SettingsStore,
        scope: CoroutineScope = backgroundScope,
    ) = AndroidAppLockController(settings, verifier, FixedClock(), monotonic, scope)

    private fun TestScope.eagerScope() = CoroutineScope(UnconfinedTestDispatcher(testScheduler))

    private val cancelled = Outcome.Failure(Failure(FailureKind.USER_CANCELLED, "Cancelled"))

    @Test
    fun freshInstallHasNoLockAndEveryAreaIsOpen() = runTest {
        val lock = controller(InMemorySettingsStore(base), eagerScope())
        assertEquals(LockState.Locked, lock.state.value)
        GuardedArea.entries.forEach { assertTrue(lock.canAccess(it)) }
    }

    @Test
    fun anEnabledLockStartsLockedAfterProcessRecreation() = runTest {
        val enabled = base.copy(appLockEnabled = true, appLockMethod = LockMethod.DEVICE_CREDENTIAL)
        val lock = controller(InMemorySettingsStore(enabled), eagerScope())
        assertEquals(LockState.Locked, lock.state.value)
        GuardedArea.entries.forEach { assertFalse(lock.canAccess(it)) }
    }

    @Test
    fun beforeSettingsAreReadTheLockFailsClosed() = runTest {
        val silent = object : SettingsStore {
            override fun observe(): Flow<Settings> = emptyFlow()
            override suspend fun get(): Settings = base
            override suspend fun update(transform: (Settings) -> Outcome<Settings>) = transform(base)
        }
        val lock = controller(silent, eagerScope())
        GuardedArea.entries.forEach { assertFalse(lock.canAccess(it)) }
    }

    @Test
    fun enablingNeedsAVerifiedCredentialAndPersistsMethodOnly() = runTest {
        val store = InMemorySettingsStore(base)
        val lock = controller(store, eagerScope())

        verifier.result = cancelled
        assertTrue(lock.enable(LockMethod.BIOMETRIC) is Outcome.Failure)
        assertFalse(store.get().appLockEnabled)
        assertEquals(LockState.Locked, lock.state.value)

        verifier.result = Outcome.Success(Unit)
        assertTrue(lock.enable(LockMethod.BIOMETRIC) is Outcome.Success)
        assertTrue(store.get().appLockEnabled)
        assertEquals(LockMethod.BIOMETRIC, store.get().appLockMethod)
        assertTrue(lock.state.value is LockState.Unlocked)
    }

    @Test
    fun cancellingAuthenticationLeavesTheAppLocked() = runTest {
        val enabled = base.copy(appLockEnabled = true, appLockMethod = LockMethod.DEVICE_CREDENTIAL)
        val lock = controller(InMemorySettingsStore(enabled), eagerScope())

        verifier.result = cancelled
        assertTrue(lock.authenticate() is Outcome.Failure)
        assertEquals(LockState.Locked, lock.state.value)
        assertFalse(lock.canAccess(GuardedArea.HISTORY))

        verifier.result = Outcome.Success(Unit)
        assertTrue(lock.authenticate() is Outcome.Success)
        assertTrue(lock.canAccess(GuardedArea.HISTORY))
        assertEquals(listOf(LockMethod.DEVICE_CREDENTIAL, LockMethod.DEVICE_CREDENTIAL), verifier.requestedMethods)
    }

    @Test
    fun authenticatingWithoutAnEnabledLockIsRejected() = runTest {
        val lock = controller(InMemorySettingsStore(base), eagerScope())
        val result = lock.authenticate()
        assertEquals(FailureKind.VALIDATION, (result as Outcome.Failure).failure.kind)
    }

    @Test
    fun defaultTimeoutLocksImmediatelyOnBackground() = runTest {
        val enabled = base.copy(appLockEnabled = true, appLockMethod = LockMethod.BIOMETRIC)
        val lock = controller(InMemorySettingsStore(enabled), eagerScope())
        lock.authenticate()
        assertTrue(lock.state.value is LockState.Unlocked)
        lock.onBackground()
        assertEquals(LockState.Locked, lock.state.value)
    }

    @Test
    fun timedLockSurvivesShortBackgroundingAndExpiresAtTheTimeout() = runTest {
        val enabled = base.copy(
            appLockEnabled = true,
            appLockMethod = LockMethod.BIOMETRIC,
            lockTimeout = LockTimeout.THIRTY_SECONDS,
        )
        val lock = controller(InMemorySettingsStore(enabled), eagerScope())
        lock.authenticate()

        lock.onBackground()
        monotonic.millis += 29_999
        lock.onForeground()
        assertTrue(lock.state.value is LockState.Unlocked)

        lock.onBackground()
        monotonic.millis += 30_000
        assertFalse(lock.canAccess(GuardedArea.SETTINGS))
        assertEquals(LockState.Locked, lock.state.value)
    }

    @Test
    fun disablingClearsTheSessionAndThePersistedMethod() = runTest {
        val store = InMemorySettingsStore(base)
        val lock = controller(store, eagerScope())
        lock.enable(LockMethod.DEVICE_CREDENTIAL)

        assertTrue(lock.disable() is Outcome.Success)
        assertFalse(store.get().appLockEnabled)
        assertNull(store.get().appLockMethod)
        assertEquals(LockState.Locked, lock.state.value)
        GuardedArea.entries.forEach { assertTrue(lock.canAccess(it)) }
    }
}
