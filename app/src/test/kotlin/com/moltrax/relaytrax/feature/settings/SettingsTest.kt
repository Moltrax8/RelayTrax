package com.moltrax.relaytrax.feature.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.delivery.RetentionScheduler
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockState
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ThemeMode
import com.moltrax.relaytrax.domain.testing.FakeLockCredentialVerifier
import com.moltrax.relaytrax.domain.testing.FakeMonotonicClock
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.security.AndroidAppLockController
import com.moltrax.relaytrax.ui.RelayTraxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val store = InMemorySettingsStore()
    private val verifier = FakeLockCredentialVerifier()
    private var scheduled = 0
    private val scheduler = RetentionScheduler { scheduled++ }

    private fun TestScopeHolder.viewModel() = SettingsViewModel(store, lock, scheduler)

    private class TestScopeHolder(val lock: AndroidAppLockController)

    private fun kotlinx.coroutines.test.TestScope.holder() = TestScopeHolder(
        AndroidAppLockController(
            store, verifier, FixedClock(), FakeMonotonicClock(),
            CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        ),
    )

    @Test
    fun themeDeviceLabelAndRegionPersistAndAreNormalized() = runTest {
        val vm = holder().viewModel()
        assertTrue(vm.setTheme(ThemeMode.DARK) is Outcome.Success)
        assertEquals(ThemeMode.DARK, store.get().theme)

        assertTrue(vm.setDeviceLabel("  My   phone ") is Outcome.Success)
        assertEquals("My phone", store.get().deviceLabel)

        assertTrue(vm.setPhoneRegion(" gb ") is Outcome.Success)
        assertEquals("GB", store.get().phoneRegion)
        assertTrue(vm.setPhoneRegion("") is Outcome.Success)
        assertNull(store.get().phoneRegion)
        assertEquals(SettingsMessage.SAVED, vm.state.value.message)
    }

    @Test
    fun invalidLabelsAndRegionsAreRejectedAndChangeNothing() = runTest {
        val vm = holder().viewModel()
        store.update { Outcome.Success(it.copy(deviceLabel = "Keep", phoneRegion = "US")) }

        for (bad in listOf("", "   ", "x".repeat(65), "bad\u0007")) {
            assertTrue(vm.setDeviceLabel(bad) is Outcome.Failure)
            assertEquals(SettingsMessage.INVALID_LABEL, vm.state.value.message)
        }
        for (bad in listOf("USA", "U", "1A", "u-")) {
            assertTrue(vm.setPhoneRegion(bad) is Outcome.Failure)
            assertEquals(SettingsMessage.INVALID_REGION, vm.state.value.message)
        }
        assertEquals("Keep", store.get().deviceLabel)
        assertEquals("US", store.get().phoneRegion)
    }

    @Test
    fun retentionAcceptsOnlyTheAllowedValuesAndReschedulesTheJob() = runTest {
        val vm = holder().viewModel()
        for (days in listOf(7, 30, 90, 180)) {
            assertTrue(vm.setRetention(days) is Outcome.Success)
            assertEquals(days, store.get().retentionDays)
        }
        assertEquals(4, scheduled)

        assertTrue(vm.setRetention(45) is Outcome.Failure)
        assertEquals(180, store.get().retentionDays)
        assertEquals(4, scheduled)
    }

    @Test
    fun theStartupPreferenceDefaultsOffAndHasNoSideEffect() = runTest {
        val vm = holder().viewModel()
        assertFalse(store.get().autostart)
        assertTrue(vm.setAutostart(true) is Outcome.Success)
        assertTrue(store.get().autostart)
        assertEquals(MonitoringIntent.INACTIVE, store.get().monitoringIntent)
        assertEquals(0, scheduled)
    }

    @Test
    fun enablingTheLockNeedsAMethodAndAVerifiedCredential() = runTest {
        val holder = holder()
        val vm = holder.viewModel()

        assertTrue(vm.setAppLock(true, null) is Outcome.Failure)
        assertTrue(vm.setAppLock(false, LockMethod.BIOMETRIC) is Outcome.Failure)
        assertFalse(store.get().appLockEnabled)

        verifier.result = Outcome.Failure(Failure(FailureKind.USER_CANCELLED, "cancelled"))
        assertTrue(vm.setAppLock(true, LockMethod.BIOMETRIC) is Outcome.Failure)
        assertFalse(store.get().appLockEnabled)
        assertNull(vm.state.value.message)

        verifier.result = Outcome.Failure(Failure(FailureKind.UNSUPPORTED, "no lock"))
        vm.setAppLock(true, LockMethod.DEVICE_CREDENTIAL)
        assertEquals(SettingsMessage.LOCK_UNAVAILABLE, vm.state.value.message)

        verifier.result = Outcome.Success(Unit)
        assertTrue(vm.setAppLock(true, LockMethod.DEVICE_CREDENTIAL) is Outcome.Success)
        assertTrue(store.get().appLockEnabled)
        assertEquals(LockMethod.DEVICE_CREDENTIAL, store.get().appLockMethod)
        assertTrue(holder.lock.state.value is LockState.Unlocked)
    }

    @Test
    fun disablingTheLockClearsTheMethodAndTheSession() = runTest {
        val holder = holder()
        val vm = holder.viewModel()
        vm.setAppLock(true, LockMethod.BIOMETRIC)

        assertTrue(vm.setAppLock(false, null) is Outcome.Success)
        assertFalse(store.get().appLockEnabled)
        assertNull(store.get().appLockMethod)
        assertEquals(LockState.Locked, holder.lock.state.value)
    }

    @Test
    fun theLockTimeoutPersistsForAllFourChoices() = runTest {
        val vm = holder().viewModel()
        for (timeout in LockTimeout.entries) {
            assertTrue(vm.setLockTimeout(timeout) is Outcome.Success)
            assertEquals(timeout, store.get().lockTimeout)
        }
        assertEquals(LockTimeout.IMMEDIATE, Settings.default(DeviceId("d")).lockTimeout)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private val base = Settings.default(DeviceId("d"))

    private fun show(
        settings: Settings = base,
        message: SettingsMessage? = null,
        onTheme: (ThemeMode) -> Unit = {},
        onRetention: (Int) -> Unit = {},
        onAppLock: (Boolean, LockMethod?) -> Unit = { _, _ -> },
        onLockTimeout: (LockTimeout) -> Unit = {},
        onAutostart: (Boolean) -> Unit = {},
        onOpenUpdates: () -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme {
            SettingsContent(settings, message, onTheme, {}, {}, onRetention, onAutostart, onAppLock, onLockTimeout, {}, {}, onOpenUpdates)
        }
    }

    @Test
    fun everySectionIsReachableAndHeadingsExist() {
        show()
        for (title in listOf(
            R.string.settings_appearance, R.string.settings_device, R.string.settings_retention,
            R.string.settings_autostart, R.string.settings_lock, R.string.settings_more, R.string.settings_privacy_title,
        )) {
            // The default device label is also "This device", so take the first match (the heading).
            compose.onAllNodesWithText(text(title)).onFirst().performScrollTo().assertIsDisplayed()
        }
        val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue(headings.size >= 7)
    }

    @Test
    fun updatesOpenTheUpdateScreenAndTheRetentionNoteSaysDeletionIsLocal() {
        var opened = 0
        show(onOpenUpdates = { opened++ })
        compose.onNodeWithText(text(R.string.settings_updates)).performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, opened)
        compose.onNodeWithText(text(R.string.settings_retention_note)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun choicesReportThemeRetentionAndTimeout() {
        val themes = mutableListOf<ThemeMode>()
        val retention = mutableListOf<Int>()
        val timeouts = mutableListOf<LockTimeout>()
        show(onTheme = { themes += it }, onRetention = { retention += it }, onLockTimeout = { timeouts += it })

        compose.onNodeWithText(text(R.string.settings_theme_dark)).performScrollTo().performClick()
        compose.onNodeWithText("90 days").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.settings_timeout_1m)).performScrollTo().performClick()
        assertEquals(listOf(ThemeMode.DARK), themes)
        assertEquals(listOf(90), retention)
        assertEquals(listOf(LockTimeout.ONE_MINUTE), timeouts)
    }

    @Test
    fun theLockSwitchSendsTheChosenMethodWhenEnablingAndNullWhenDisabling() {
        val calls = mutableListOf<Pair<Boolean, LockMethod?>>()
        show(onAppLock = { enabled, method -> calls += enabled to method })
        compose.onNodeWithText(text(R.string.settings_lock_method_credential)).performScrollTo().performClick()
        // Switches in order: the startup preference, then the app lock.
        compose.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        assertEquals(listOf<Pair<Boolean, LockMethod?>>(true to LockMethod.DEVICE_CREDENTIAL), calls)
    }

    @Test
    fun anEnabledLockSwitchSendsNullWhenTurnedOff() {
        val calls = mutableListOf<Pair<Boolean, LockMethod?>>()
        show(
            settings = base.copy(appLockEnabled = true, appLockMethod = LockMethod.BIOMETRIC),
            onAppLock = { enabled, method -> calls += enabled to method },
        )
        compose.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        assertEquals(listOf<Pair<Boolean, LockMethod?>>(false to null), calls)
    }

    @Test
    fun theStartupSwitchIsOffByDefault() {
        val values = mutableListOf<Boolean>()
        show(onAutostart = { values += it })
        compose.onNodeWithText(text(R.string.settings_autostart_note)).performScrollTo().assertIsDisplayed()
        assertFalse(base.autostart)
        assertTrue(values.isEmpty())
    }

    @Test
    fun aStatusMessageIsShownAsText() {
        show(message = SettingsMessage.INVALID_LABEL)
        compose.onNodeWithText(text(R.string.settings_msg_invalid_label)).assertIsDisplayed()
    }
}
