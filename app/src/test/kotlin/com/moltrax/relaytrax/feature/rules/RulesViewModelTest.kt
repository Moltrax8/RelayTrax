package com.moltrax.relaytrax.feature.rules

import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SenderKindHint
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemorySmsRuleStore
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RulesViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = FixedClock()
    private val store = InMemorySmsRuleStore(clock)
    private val settings = InMemorySettingsStore()
    private fun viewModel() = RulesViewModel(store, settings, clock, SequenceIdFactory("r"))

    private fun form(
        sender: String = "+44 20 7183 8750",
        kind: SenderKindHint = SenderKindHint.AUTO,
        label: String = "My bank",
        scope: String = "*",
    ) = RuleForm(null, sender, kind, label, scope, true)

    @Test
    fun aValidRuleIsSavedShownByItsCanonicalSenderAndNeverStartsMonitoring() = runTest {
        val vm = viewModel()
        assertTrue(vm.save(form()) is Outcome.Success)
        val item = vm.state.value.rules.single()
        assertEquals("+442071838750", item.sender)
        assertEquals("My bank", item.label)
        assertNull(vm.state.value.error)
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
    }

    @Test
    fun aShortNumberMustBeClassifiedAndIsRejectedUnderAuto() = runTest {
        val vm = viewModel()
        assertTrue(vm.save(form(sender = "12345")) is Outcome.Failure)
        assertEquals(RuleError.AMBIGUOUS_KIND, vm.state.value.error)
        assertTrue(vm.state.value.rules.isEmpty())

        assertTrue(vm.save(form(sender = "12345", kind = SenderKindHint.SHORT_CODE)) is Outcome.Success)
        assertNull(vm.state.value.error)
        assertEquals("12345", vm.state.value.rules.single().sender)
    }

    @Test
    fun aLocalNumberNeedsAPhoneRegionFirst() = runTest {
        val vm = viewModel()
        assertTrue(vm.save(form(sender = "020 7183 8750")) is Outcome.Failure)
        assertEquals(RuleError.AMBIGUOUS_REGION, vm.state.value.error)

        settings.update { Outcome.Success(it.copy(phoneRegion = "GB")) }
        assertTrue(vm.save(form(sender = "020 7183 8750")) is Outcome.Success)
        assertEquals("+442071838750", vm.state.value.rules.single().sender)
    }

    @Test
    fun aDuplicateSenderAndSimIsRefusedButAnotherSimIsFine() = runTest {
        val vm = viewModel()
        vm.save(form())
        assertTrue(vm.save(form(sender = "+442071838750")) is Outcome.Failure)
        assertEquals(RuleError.DUPLICATE, vm.state.value.error)
        assertTrue(vm.save(form(scope = "2", label = "Second SIM")) is Outcome.Success)
        assertEquals(2, vm.state.value.rules.size)
    }

    @Test
    fun invalidLabelsAndSimScopesAreInlineErrorsAndWriteNothing() = runTest {
        val vm = viewModel()
        assertTrue(vm.save(form(label = "   ")) is Outcome.Failure)
        assertEquals(RuleError.INVALID_LABEL, vm.state.value.error)
        assertTrue(vm.save(form(label = "x".repeat(65))) is Outcome.Failure)
        assertEquals(RuleError.INVALID_LABEL, vm.state.value.error)
        assertTrue(vm.save(form(scope = "0")) is Outcome.Failure)
        assertEquals(RuleError.INVALID_SIM_SCOPE, vm.state.value.error)
        assertTrue(vm.save(form(sender = "Bank!")) is Outcome.Failure)
        assertEquals(RuleError.INVALID_SENDER, vm.state.value.error)
        assertTrue(vm.state.value.rules.isEmpty())
    }

    @Test
    fun editingKeepsTheRuleIdAndDoesNotConflictWithItself() = runTest {
        val vm = viewModel()
        vm.save(form())
        val original = vm.state.value.rules.single()

        val edit = RuleForm(original.id, original.sender, SenderKindHint.AUTO, "Renamed", "*", true)
        assertTrue(vm.save(edit) is Outcome.Success)
        val edited = vm.state.value.rules.single()
        assertEquals(original.id, edited.id)
        assertEquals("Renamed", edited.label)
    }

    @Test
    fun enablingAndDisablingAndDeletingGoThroughTheStore() = runTest {
        val vm = viewModel()
        vm.save(form())
        val id = vm.state.value.rules.single().id

        vm.setEnabled(id, false)
        assertFalse(vm.state.value.rules.single().enabled)
        assertNull(store.list().single().enabledAt)

        clock.instant = clock.instant.plusSeconds(60)
        vm.setEnabled(id, true)
        assertEquals(clock.now(), store.list().single().enabledAt)

        vm.delete(id)
        assertTrue(vm.state.value.rules.isEmpty())
    }

    @Test
    fun includeSimIsOffByDefaultAndOnlyChangesLaterPreviews() = runTest {
        val vm = viewModel()
        assertFalse(vm.state.value.includeSim)
        val before = vm.previewText("My bank", ZoneOffset.UTC)
        assertFalse(before.contains("SIM"))

        vm.setIncludeSim(true)
        assertTrue(settings.get().smsIncludeSim)
        assertTrue(vm.previewText("My bank", ZoneOffset.UTC).contains("SIM: SIM 1"))
        assertFalse("earlier text is untouched", before.contains("SIM"))

        vm.setIncludeSim(false)
        assertFalse(vm.previewText("My bank", ZoneOffset.UTC).contains("SIM"))
    }

    @Test
    fun thePreviewIsFictionalAndStatesThatContentIsWithheld() = runTest {
        val vm = viewModel()
        val text = vm.previewText("", ZoneOffset.UTC)
        assertTrue(text.contains("Rule: Example rule"))
        assertTrue(text.contains("Message content: withheld"))
        assertTrue(text.contains("Time: 2026-01-01 09:30:00 +00:00"))
        assertNotNull(text)
    }
}
