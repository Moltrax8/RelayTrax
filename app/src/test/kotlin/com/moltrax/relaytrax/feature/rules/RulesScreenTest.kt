package com.moltrax.relaytrax.feature.rules

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.ui.RelayTraxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RulesScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun show(
        state: RulesState = RulesState(),
        preview: String = "RelayTrax - SMS notice\nMessage content: withheld",
        onSave: (RuleForm, () -> Unit) -> Unit = { _, _ -> },
        onToggle: (RuleId, Boolean) -> Unit = { _, _ -> },
    ) = compose.setContent {
        RelayTraxTheme { RulesContent(state, preview, onSave, onToggle, {}, {}, {}) }
    }

    @Test
    fun anEmptyListSaysNothingIsForwardedAndThePreviewStatesWithheldContent() {
        show()
        compose.onNodeWithText(text(R.string.rules_empty)).assertIsDisplayed()
        compose.onNodeWithText("Message content: withheld", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.rules_preview_note)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rulesAreListedWithTheirSenderAndSimScope() {
        show(
            RulesState(
                rules = listOf(
                    RuleItem(RuleId("1"), "My bank", "+442071838750", "*", true),
                    RuleItem(RuleId("2"), "Work", "WORKCO", "2", false),
                ),
            ),
        )
        compose.onNodeWithText("My bank").assertIsDisplayed()
        compose.onNodeWithText("+442071838750").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.rules_scope_any)).assertIsDisplayed()
        compose.onNodeWithText("SIM 2").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theEditorSendsTheTypedFieldsAndShowsInlineErrors() {
        var saved: RuleForm? = null
        show(RulesState(error = RuleError.AMBIGUOUS_KIND), onSave = { form, _ -> saved = form })

        compose.onNodeWithText(text(R.string.rules_add)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.rules_editor_sender)).performTextInput("12345")
        compose.onNodeWithText(text(R.string.rules_editor_label)).performTextInput("Parcels")
        compose.onNodeWithText(text(R.string.rules_kind_short)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.rules_error_kind)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.rules_save)).performScrollTo().performClick()

        val form = saved!!
        assertEquals("12345", form.sender)
        assertEquals("Parcels", form.label)
        assertEquals(com.moltrax.relaytrax.domain.SenderKindHint.SHORT_CODE, form.kind)
        assertEquals("*", form.simScope)
        assertTrue(form.enabled)
    }

    @Test
    fun cancellingTheEditorDiscardsItWithoutSaving() {
        var saves = 0
        show(onSave = { _, _ -> saves++ })
        compose.onNodeWithText(text(R.string.rules_add)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.rules_cancel)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.rules_add)).assertIsDisplayed()
        assertEquals(0, saves)
    }
}
