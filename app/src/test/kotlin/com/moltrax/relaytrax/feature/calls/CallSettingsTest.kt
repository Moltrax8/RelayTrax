package com.moltrax.relaytrax.feature.calls

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.ui.RelayTraxTheme
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private class FakeProbe(var log: CapabilityStatus, var phone: CapabilityStatus, var contacts: CapabilityStatus) : PermissionProbe {
    override fun snapshot() = CapabilitySnapshot(
        mapOf(
            PermissionKind.READ_CALL_LOG to log,
            PermissionKind.READ_PHONE_STATE to phone,
            PermissionKind.READ_CONTACTS to contacts,
        ),
        true,
        Instant.EPOCH,
    )
}

class CallSettingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val settings = InMemorySettingsStore()
    private val probe = FakeProbe(CapabilityStatus.READY, CapabilityStatus.READY, CapabilityStatus.DENIED)
    private fun viewModel() = CallSettingsViewModel(settings, probe)

    @Test
    fun defaultsAreMinimalNoCategoriesAndCategoryPlusDuration() = runTest {
        val vm = viewModel()
        assertTrue(vm.state.value.categories.isEmpty())
        assertEquals(setOf(CallField.CATEGORY, CallField.DURATION), vm.state.value.fields)
        assertEquals(CapabilityResult.Ready, vm.state.value.capability)
    }

    @Test
    fun aCategoryCanBeEnabledAndDisabledWhenPermissionsAreGranted() = runTest {
        val vm = viewModel()
        assertTrue(vm.setCategory(CallKind.MISSED, true) is Outcome.Success)
        assertEquals(setOf(CallKind.MISSED), settings.get().callCategories)
        assertTrue(vm.setCategory(CallKind.MISSED, false) is Outcome.Success)
        assertTrue(settings.get().callCategories.isEmpty())
    }

    @Test
    fun nothingCanBeEnabledWithoutTheCallLogOrPhoneStatePermission() = runTest {
        for ((log, phone) in listOf(
            CapabilityStatus.DENIED to CapabilityStatus.READY,
            CapabilityStatus.READY to CapabilityStatus.DENIED,
            CapabilityStatus.UNKNOWN to CapabilityStatus.UNKNOWN,
        )) {
            probe.log = log
            probe.phone = phone
            val vm = viewModel()
            val result = vm.setCategory(CallKind.INCOMING, true)
            assertEquals(FailureKind.PERMISSION_DENIED, (result as Outcome.Failure).failure.kind)
            assertEquals(CallSettingsMessage.UNAVAILABLE, vm.state.value.message)
            assertTrue(settings.get().callCategories.isEmpty())
        }
    }

    @Test
    fun permissionLossDoesNotTrapTheUserAndTheyCanStillTurnACategoryOff() = runTest {
        val vm = viewModel()
        vm.setCategory(CallKind.MISSED, true)
        probe.log = CapabilityStatus.DENIED
        assertTrue(vm.setCategory(CallKind.MISSED, false) is Outcome.Success)
        assertTrue(settings.get().callCategories.isEmpty())
    }

    @Test
    fun theCallTypeFieldIsReadOnlyAndTheOthersAreIndependentOptIns() = runTest {
        val vm = viewModel()
        assertTrue(vm.setField(CallField.CATEGORY, false) is Outcome.Failure)
        assertTrue(CallField.CATEGORY in settings.get().callFields)

        vm.setField(CallField.NUMBER, true)
        vm.setField(CallField.DURATION, false)
        assertEquals(setOf(CallField.CATEGORY, CallField.NUMBER), settings.get().callFields)
        assertFalse(CallField.CONTACT in settings.get().callFields)
    }

    @Test
    fun theContactsPermissionIsReportedSeparately() = runTest {
        assertFalse(viewModel().state.value.contactsReady)
        probe.contacts = CapabilityStatus.READY
        assertTrue(viewModel().state.value.contactsReady)
    }

    @Test
    fun thePreviewUsesTheSelectedFieldsWithFictionalDataOnly() = runTest {
        val vm = viewModel()
        val minimal = vm.previewText(ZoneOffset.UTC)
        assertTrue(minimal.contains("Missed call"))
        assertTrue(minimal.contains("Duration: 1m 5s"))
        assertFalse(minimal.contains("Number"))
        assertFalse(minimal.contains("Example contact"))

        vm.setField(CallField.NUMBER, true)
        vm.setField(CallField.CONTACT, true)
        val full = vm.previewText(ZoneOffset.UTC)
        assertTrue(full.contains("Number: +00 0000 0000"))
        assertTrue(full.contains("Contact: Example contact"))
        assertFalse(full.contains("+44"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CallSettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun show(
        state: CallSettingsState,
        onCategory: (CallKind, Boolean) -> Unit = { _, _ -> },
        onPermissions: () -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme {
            CallSettingsContent(state, "RelayTrax - Missed call", onCategory, { _, _ -> }, onPermissions)
        }
    }

    @Test
    fun withoutPermissionsTheBannerShowsAndCategoriesCannotBeTurnedOn() {
        var opened = 0
        show(CallSettingsState(capability = CapabilityResult.Denied), onPermissions = { opened++ })
        compose.onNodeWithText(text(R.string.calls_unavailable)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.calls_open_permissions)).performClick()
        assertEquals(1, opened)
        // INCOMING, OUTGOING, MISSED, REJECTED, BLOCKED come first, then the field switches.
        for (index in 0..4) {
            compose.onAllNodes(isToggleable())[index].assertIsNotEnabled()
        }
    }

    @Test
    fun withPermissionsACategoryToggleReportsTheChoice() {
        val changes = mutableListOf<Pair<CallKind, Boolean>>()
        show(
            CallSettingsState(capability = CapabilityResult.Ready),
            onCategory = { kind, enabled -> changes += kind to enabled },
        )
        compose.onNodeWithText(text(R.string.calls_categories_note)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.calls_kind_missed)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.calls_field_category)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.calls_unsupported_note)).performScrollTo().assertIsDisplayed()
        assertTrue(changes.isEmpty())

        compose.onAllNodes(isToggleable())[2].assertIsEnabled().performScrollTo().performClick()
        assertEquals(listOf(CallKind.MISSED to true), changes)
    }
}
