package com.moltrax.relaytrax.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moltrax.relaytrax.domain.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun statusChipShowsItsLabelAsText() {
        compose.setContent {
            RelayTraxTheme { StatusChip("Inactive", StatusTone.NEUTRAL) }
        }
        compose.onNodeWithText("Inactive").assertIsDisplayed()
    }

    @Test
    fun errorPanelRetryInvokesTheCallback() {
        var retried = 0
        compose.setContent {
            RelayTraxTheme {
                ErrorPanel("Problem", "Something failed", retryLabel = "Try again", onRetry = { retried++ })
            }
        }
        compose.onNodeWithText("Problem").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun errorPanelWithoutRetryShowsNoButton() {
        compose.setContent {
            RelayTraxTheme { ErrorPanel("Problem", "Something failed") }
        }
        compose.onNodeWithText("Try again").assertDoesNotExistCompat()
    }

    @Test
    fun confirmationDialogRoutesConfirmAndDismiss() {
        var confirmed = 0
        var dismissed = 0
        compose.setContent {
            RelayTraxTheme {
                ConfirmationDialog("Sure?", "Really?", "Yes", "No", { confirmed++ }, { dismissed++ })
            }
        }
        compose.onNodeWithText("Yes").performClick()
        compose.onNodeWithText("No").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun explicitThemeModesOverrideTheSystem() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var luminance = -1f
        compose.setContent {
            RelayTraxTheme(mode) {
                luminance = MaterialTheme.colorScheme.background.luminance()
                Text("x")
            }
        }
        compose.waitForIdle()
        assertTrue("light background", luminance > 0.5f)
        val lightLuminance = luminance

        mode = ThemeMode.DARK
        compose.waitForIdle()
        assertTrue("dark background", luminance < 0.5f)
        assertFalse("modes differ", luminance == lightLuminance)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExistCompat() {
        assertTrue(fetchSemanticsNodesOrEmpty().isEmpty())
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.fetchSemanticsNodesOrEmpty() =
        try {
            listOf(fetchSemanticsNode())
        } catch (error: AssertionError) {
            emptyList()
        }
}
