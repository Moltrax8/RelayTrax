package com.moltrax.relaytrax

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessReason
import com.moltrax.relaytrax.feature.dashboard.DashboardContent
import com.moltrax.relaytrax.feature.dashboard.DashboardState
import com.moltrax.relaytrax.feature.dashboard.LockCardState
import com.moltrax.relaytrax.feature.onboarding.OnboardingContent
import com.moltrax.relaytrax.feature.onboarding.OnboardingMessage
import com.moltrax.relaytrax.feature.onboarding.OnboardingState
import com.moltrax.relaytrax.security.LockScreen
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
class ScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private val hasHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun onboarding(
        state: OnboardingState,
        onAccept: () -> Unit = {},
        onFinish: () -> Unit = {},
        onConsent: (Feature, Boolean) -> Unit = { _, _ -> },
        onPermissions: () -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme {
            OnboardingContent(state, onAccept, {}, {}, onConsent, onPermissions, onFinish)
        }
    }

    private fun dashboard(
        state: DashboardState = DashboardState(),
        lockCard: LockCardState = LockCardState(visible = false, enabled = false),
        onStart: () -> Unit = {},
        onStop: () -> Unit = {},
        onToggleLock: (Boolean) -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme {
            DashboardContent(state, lockCard, onStart, onStop, onToggleLock, {}, {})
        }
    }

    @Test
    fun beforeTheDisclosureNothingCanBeCompletedOrConsented() {
        var accepted = 0
        onboarding(OnboardingState(deviceLabel = "Phone"), onAccept = { accepted++ })

        compose.onNodeWithText(text(R.string.action_finish_setup)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.consent_needs_disclosure)).performScrollTo()
        compose.onNodeWithText(text(R.string.consent_sms)).performScrollTo()

        compose.onNodeWithText(text(R.string.disclosure_accept)).performScrollTo().performClick()
        assertEquals(1, accepted)
    }

    @Test
    fun theDisclosureStatesTheTelegramEncryptionLimit() {
        onboarding(OnboardingState())
        compose.onNodeWithText("not end-to-end encrypted", substring = true).assertExists()
        assertTrue(compose.onAllNodesWithText("Telegram", substring = true).fetchSemanticsNodes().size >= 2)
    }

    @Test
    fun afterTheDisclosureSetupCanFinishWithoutAnyConsentOrPermission() {
        var finished = 0
        onboarding(
            OnboardingState(deviceLabel = "Phone", disclosureAccepted = true),
            onFinish = { finished++ },
        )
        compose.onNodeWithText(text(R.string.disclosure_accepted)).performScrollTo()
        compose.onNodeWithText(text(R.string.action_finish_setup)).performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, finished)
    }

    @Test
    fun consentIsSeparateFromPermissionsAndFromCompletion() {
        val changes = mutableListOf<Pair<Feature, Boolean>>()
        var permissionsOpened = 0
        onboarding(
            OnboardingState(deviceLabel = "Phone", disclosureAccepted = true),
            onConsent = { feature, enabled -> changes += feature to enabled },
            onPermissions = { permissionsOpened++ },
        )
        compose.onNodeWithText(text(R.string.consent_not_permission)).performScrollTo()
        compose.onNodeWithText(text(R.string.consent_sms)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.action_review_permissions)).performScrollTo().performClick()

        assertEquals(1, permissionsOpened)
        assertTrue("opening permissions records no consent", changes.isEmpty())
    }

    @Test
    fun anInvalidLabelShowsAnErrorAndKeepsFinishDisabled() {
        onboarding(
            OnboardingState(deviceLabel = "", disclosureAccepted = true, message = OnboardingMessage.INVALID_LABEL),
        )
        compose.onNodeWithText(text(R.string.error_invalid_label)).performScrollTo()
        compose.onNodeWithText(text(R.string.action_finish_setup)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun onboardingHasHeadingsForScreenReaders() {
        onboarding(OnboardingState())
        assertTrue(compose.onAllNodes(hasHeading).fetchSemanticsNodes().size >= 3)
    }

    @Test
    fun aFreshDashboardIsExplicitlyInactiveAndOffersOnlyStart() {
        var started = 0
        dashboard(onStart = { started++ })

        compose.onNodeWithText(text(R.string.monitoring_inactive)).assertExists()
        compose.onNodeWithText(text(R.string.dashboard_inactive_body)).assertExists()
        compose.onNodeWithText(text(R.string.action_stop)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.action_start)).performScrollTo().assertIsEnabled()
            .assertHasClickAction().performClick()
        assertEquals(1, started)
    }

    @Test
    fun theSingleControlOffersStopInEveryStateExceptInactive() {
        var current by mutableStateOf(MonitoringState.INACTIVE)
        compose.setContent {
            RelayTraxTheme {
                DashboardContent(
                    DashboardState(status = MonitoringStatus(current, null)),
                    LockCardState(visible = false, enabled = false),
                    {}, {}, {}, {}, {},
                )
            }
        }
        for (state in MonitoringState.entries) {
            current = state
            compose.waitForIdle()
            if (state == MonitoringState.INACTIVE) {
                compose.onNodeWithText(text(R.string.action_start)).assertExists()
                compose.onNodeWithText(text(R.string.action_stop)).assertDoesNotExist()
            } else {
                compose.onNodeWithText(text(R.string.action_stop)).performScrollTo()
                    .assertIsEnabled().assertHasClickAction()
                compose.onNodeWithText(text(R.string.action_start)).assertDoesNotExist()
            }
        }
        // The last enum entry is not INACTIVE, so Stop is on screen and enabled.
        compose.onNodeWithText(text(R.string.action_stop)).assertIsEnabled()
    }

    @Test
    fun anActiveStatusIsShownAsTextNotColourAlone() {
        dashboard(DashboardState(status = MonitoringStatus(MonitoringState.ACTIVE, null)))
        compose.onNodeWithText(text(R.string.monitoring_active)).assertExists()
    }

    @Test
    fun blockedReadinessListsWhatIsStillNeeded() {
        dashboard(
            DashboardState(
                readiness = Readiness.Blocked(
                    setOf(ReadinessReason.TOKEN_MISSING, ReadinessReason.RECIPIENT_MISSING),
                ),
            ),
        )
        compose.onNodeWithText(text(R.string.section_missing)).performScrollTo()
        compose.onNodeWithText(text(R.string.reason_token_missing), substring = true).assertExists()
        compose.onNodeWithText(text(R.string.reason_recipient_missing), substring = true).assertExists()
    }

    @Test
    fun startReportsTheRequestAndTheLockCardIsHiddenWhileLocked() {
        var started = 0
        dashboard(lockCard = LockCardState(visible = false, enabled = true), onStart = { started++ })

        compose.onNodeWithText(text(R.string.action_start)).performScrollTo().performClick()
        assertEquals(1, started)
        compose.onNodeWithText(text(R.string.lock_card_title)).assertDoesNotExist()
    }

    @Test
    fun theLockCardTogglesWhenVisible() {
        val toggles = mutableListOf<Boolean>()
        dashboard(
            lockCard = LockCardState(visible = true, enabled = false),
            onToggleLock = { toggles += it },
        )
        compose.onNodeWithText(text(R.string.lock_card_title)).performScrollTo().assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
            .performScrollTo().performClick()
        assertEquals(listOf(true), toggles)
    }

    @Test
    fun theLockScreenOffersUnlockAndShowsAFailure() {
        var unlocks = 0
        compose.setContent {
            RelayTraxTheme { LockScreen(failureMessage = R.string.lock_failed, onUnlock = { unlocks++ }) }
        }
        compose.onNodeWithText(text(R.string.lock_title)).assertExists()
        compose.onNodeWithText(text(R.string.lock_failed)).assertExists()
        compose.onNodeWithText(text(R.string.action_unlock)).assertHasClickAction().performClick()
        assertEquals(1, unlocks)
    }

    @Test
    fun largeFontKeepsEveryDashboardActionReachable() {
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                RelayTraxTheme {
                    DashboardContent(DashboardState(), LockCardState(true, false), {}, {}, {}, {}, {})
                }
            }
        }
        compose.onNodeWithText(text(R.string.action_start)).performScrollTo().assertIsEnabled()
        compose.onNodeWithText(text(R.string.action_stop)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.action_open_history)).performScrollTo().assertIsEnabled()
        compose.onNodeWithText(text(R.string.action_open_diagnostics)).performScrollTo().assertIsEnabled()
    }
}
