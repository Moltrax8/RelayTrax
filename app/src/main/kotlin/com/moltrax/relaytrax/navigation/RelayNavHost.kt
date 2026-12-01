package com.moltrax.relaytrax.navigation

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.di.AppContainer
import com.moltrax.relaytrax.di.Repositories
import com.moltrax.relaytrax.diagnostics.FeasibilityRoute
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockState
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.feature.calls.CallSettingsRoute
import com.moltrax.relaytrax.feature.calls.CallSettingsViewModel
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.feature.dashboard.AppReadinessInputProvider
import com.moltrax.relaytrax.feature.history.HistoryRoute
import com.moltrax.relaytrax.feature.history.HistoryViewModel
import com.moltrax.relaytrax.feature.settings.SettingsRoute
import com.moltrax.relaytrax.feature.updates.UpdateRoute
import com.moltrax.relaytrax.feature.updates.UpdatePrompt
import com.moltrax.relaytrax.feature.updates.UpdateViewModel
import com.moltrax.relaytrax.feature.settings.SettingsViewModel
import com.moltrax.relaytrax.feature.dashboard.DashboardRoute
import com.moltrax.relaytrax.feature.dashboard.DashboardViewModel
import com.moltrax.relaytrax.feature.dashboard.LockCardState
import com.moltrax.relaytrax.feature.onboarding.OnboardingRoute
import com.moltrax.relaytrax.feature.onboarding.OnboardingViewModel
import com.moltrax.relaytrax.feature.rules.RulesRoute
import com.moltrax.relaytrax.feature.rules.RulesViewModel
import com.moltrax.relaytrax.feature.telegram.TelegramRoute
import com.moltrax.relaytrax.feature.telegram.TelegramViewModel
import com.moltrax.relaytrax.security.LockScreen
import com.moltrax.relaytrax.telegram.PairingCoordinator
import com.moltrax.relaytrax.telegram.SyntheticTestUseCase
import kotlinx.coroutines.launch

/**
 * Navigation host.
 *
 * Every requested route is resolved through [RouteGuard], so the lock matrix applies to all
 * navigation and the app registers no deep links.
 */
@Composable
fun RelayNavHost(container: AppContainer, repositories: Repositories) {
    val settings by container.settingsStore.observe().collectAsStateWithLifecycle(initialValue = null)
    val current = settings ?: return

    val lock = container.lockController
    val lockState by lock.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var requestedName by rememberSaveable { mutableStateOf(Route.DASHBOARD.name) }
    var lockMessage by remember { mutableStateOf<Int?>(null) }
    val requested = Route.valueOf(requestedName)
    val onboardingComplete = current.onboardingCompletedAt != null

    // Reading lockState keeps this recomposing when the lock changes.
    val shown = RouteGuard.resolve(requested, onboardingComplete) { area ->
        lockState.let { lock.canAccess(area) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { lock.onBackground() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        lock.onForeground()
        // Health is re-derived on every return to the app, never assumed from before.
        scope.launch { container.onAppResumed() }
    }

    BackHandler(enabled = shown != Route.DASHBOARD && shown != Route.LOCK) {
        requestedName = when {
            shown == Route.DIAGNOSTICS && !onboardingComplete -> Route.ONBOARDING.name
            else -> Route.DASHBOARD.name
        }
    }

    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (shown) {
                Route.ONBOARDING -> {
                    val vm: OnboardingViewModel = viewModel {
                        OnboardingViewModel(container.settingsStore, repositories.consent, container.clock)
                    }
                    OnboardingRoute(
                        viewModel = vm,
                        onFinished = { requestedName = Route.DASHBOARD.name },
                        onOpenPermissions = { requestedName = Route.DIAGNOSTICS.name },
                    )
                }

                Route.DASHBOARD -> {
                    val vm: DashboardViewModel = viewModel {
                        DashboardViewModel(
                            settings = container.settingsStore,
                            readinessInputs = AppReadinessInputProvider(
                                settings = container.settingsStore,
                                consent = repositories.consent,
                                recipients = repositories.recipients,
                                probe = container.permissionProbe,
                                hasToken = {
                                    (container.tokenManager.currentGeneration() as? Outcome.Success)
                                        ?.value?.value?.let { it >= 1 } == true
                                },
                            ),
                            monitoring = container.monitoringController,
                            lock = lock,
                        )
                    }
                    val unlocked = lockState is LockState.Unlocked
                    val stats by repositories.history.observeStats().collectAsStateWithLifecycle(LocalStats.EMPTY)
                    DashboardRoute(
                        viewModel = vm,
                        lockCard = LockCardState(
                            visible = !current.appLockEnabled || unlocked,
                            enabled = current.appLockEnabled,
                            messageRes = lockMessage,
                        ),
                        onToggleLock = { enable ->
                            scope.launch {
                                val result = if (enable) lock.enable(LockMethod.BIOMETRIC) else lock.disable()
                                lockMessage = when {
                                    result is Outcome.Failure && result.failure.kind == FailureKind.UNSUPPORTED ->
                                        R.string.lock_unavailable
                                    result is Outcome.Failure && result.failure.kind != FailureKind.USER_CANCELLED ->
                                        R.string.lock_failed
                                    else -> null
                                }
                            }
                        },
                        onOpenConsent = { requestedName = Route.ONBOARDING.name },
                        onOpenDiagnostics = { requestedName = Route.DIAGNOSTICS.name },
                        onOpenTelegram = { requestedName = Route.DESTINATIONS.name },
                        onOpenRules = { requestedName = Route.SMS_RULES.name },
                        onOpenCalls = { requestedName = Route.CALL_SETTINGS.name },
                        onOpenHistory = { requestedName = Route.HISTORY.name },
                        onOpenSettings = { requestedName = Route.SETTINGS.name },
                        stats = stats,
                    )
                    UpdatePrompt(repositories.updates?.coordinator) { requestedName = Route.UPDATES.name }
                }

                Route.DIAGNOSTICS -> FeasibilityRoute()

                Route.LOCK -> LockScreen(
                    failureMessage = lockMessage,
                    onUnlock = {
                        scope.launch {
                            lockMessage = when (val result = lock.authenticate()) {
                                is Outcome.Success -> null
                                is Outcome.Failure ->
                                    if (result.failure.kind == FailureKind.USER_CANCELLED) null else R.string.lock_failed
                            }
                        }
                    },
                )

                Route.DESTINATIONS -> {
                    val vm: TelegramViewModel = viewModel {
                        TelegramViewModel(
                            settings = container.settingsStore,
                            tokens = container.tokenManager,
                            pairing = PairingCoordinator(
                                container.botApiClient, container.tokenManager,
                                repositories.recipients, container.clock, container.ids,
                            ),
                            recipients = repositories.recipients,
                            syntheticTest = SyntheticTestUseCase(
                                container.notificationTransport, repositories.recipients,
                                container.tokenManager, container.settingsStore, container.clock,
                            ),
                        )
                    }
                    TelegramRoute(vm)
                }

                Route.SMS_RULES -> {
                    val vm: RulesViewModel = viewModel {
                        RulesViewModel(repositories.smsRules, container.settingsStore, container.clock, container.ids)
                    }
                    RulesRoute(vm)
                }

                Route.CALL_SETTINGS -> {
                    val vm: CallSettingsViewModel = viewModel {
                        CallSettingsViewModel(container.settingsStore, container.permissionProbe)
                    }
                    CallSettingsRoute(vm, onOpenPermissions = { requestedName = Route.DIAGNOSTICS.name })
                }

                Route.HISTORY -> {
                    val vm: HistoryViewModel = viewModel {
                        HistoryViewModel(repositories.history, repositories.delivery.coordinator, container.clock)
                    }
                    HistoryRoute(vm)
                }

                Route.SETTINGS -> {
                    val vm: SettingsViewModel = viewModel {
                        SettingsViewModel(container.settingsStore, lock, container.retentionScheduler)
                    }
                    SettingsRoute(
                        viewModel = vm,
                        onOpenConsent = { requestedName = Route.ONBOARDING.name },
                        onOpenDiagnostics = { requestedName = Route.DIAGNOSTICS.name },
                        onOpenUpdates = { requestedName = Route.UPDATES.name },
                    )
                }

                Route.UPDATES -> {
                    val updates = repositories.updates
                    val vm: UpdateViewModel = viewModel { UpdateViewModel(updates?.coordinator, autoCheck = true) }
                    UpdateRoute(vm, permissionSettings = { updates?.launcher?.permissionSettingsIntent() ?: Intent() })
                }
            }
        }
    }
}
