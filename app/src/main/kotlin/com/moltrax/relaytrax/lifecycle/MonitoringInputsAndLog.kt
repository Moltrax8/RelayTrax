package com.moltrax.relaytrax.lifecycle

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import com.moltrax.relaytrax.domain.policy.FeatureHealth
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.TokenAuthority
import com.moltrax.relaytrax.feature.dashboard.ReadinessInputProvider
import com.moltrax.relaytrax.platform.monitoring.MonitoringInputs
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * The facts the lifecycle controller acts on, read fresh each time.
 *
 * A feature is healthy only if it is enabled, its consent matches the current policy version, its
 * permissions and notifications are ready, there is an approved recipient and a token, and, for
 * the call feature, the foreground service is running. Anything else is blocked.
 */
class AppMonitoringInputs(
    private val consent: ConsentStore,
    private val recipients: RecipientStore,
    private val tokens: TokenAuthority,
    private val probe: PermissionProbe,
    private val readinessInputs: ReadinessInputProvider,
) : MonitoringInputs {

    override suspend fun readiness(): Readiness = ReadinessPolicy.evaluateAny(readinessInputs.current())

    override suspend fun enabledFeatureHealth(serviceRunning: Boolean): Map<Feature, FeatureHealth> {
        val snapshot = probe.snapshot()
        val hasRecipient = recipients.list().any { it.state == ApprovalState.APPROVED }
        val tokenGeneration = (tokens.currentGeneration() as? Outcome.Success)?.value?.value ?: 0L
        val hasToken = tokenGeneration >= 1

        val result = linkedMapOf<Feature, FeatureHealth>()
        for (feature in Feature.entries) {
            val current = consent.get(feature)
            if (!current.enabled) continue
            val healthy = current.policyVersion == ReadinessPolicy.currentPolicyVersion(feature) &&
                CapabilityEvaluator.evaluate(snapshot, feature) == CapabilityResult.Ready &&
                snapshot.notificationReady &&
                hasRecipient &&
                hasToken &&
                (feature != Feature.CALL_SUMMARY || serviceRunning)
            result[feature] = if (healthy) FeatureHealth.HEALTHY else FeatureHealth.BLOCKED
        }
        return result
    }

    override suspend fun approval(feature: Feature): SourceApproval? {
        val current = consent.get(feature)
        if (!current.enabled) return null
        return SourceApproval(feature, current.generation, probe.snapshot())
    }
}

/**
 * A small in-memory trail of what monitoring did and why it dropped something. Entries are fixed
 * codes with a time, never message content, numbers or identifiers.
 */
class DiagnosticsLog(
    private val clock: Clock,
    private val capacity: Int = 50,
) {
    private val entries = ArrayDeque<Pair<Instant, String>>()

    @Synchronized
    fun record(code: String) {
        val safe = code.filter { it.isLetterOrDigit() || it in "._:-" }.take(64)
        if (safe.isEmpty()) return
        entries.addLast(clock.now() to safe)
        while (entries.size > capacity) entries.removeFirst()
    }

    @Synchronized
    fun recent(): List<String> = entries.map { it.second }
}

/**
 * Stands in for the real controller until the database has opened. Until then nothing can start,
 * but stopping always works and still announces itself. Observers that subscribe early follow the
 * real controller as soon as it exists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LateMonitoringController(
    private val onStopBeforeReady: () -> Unit,
) : MonitoringController {

    private val real = MutableStateFlow<MonitoringController?>(null)
    private val idle = flowOf(MonitoringStatus(MonitoringState.INACTIVE, null))

    fun attach(controller: MonitoringController) {
        real.value = controller
    }

    override suspend fun startLocally(): Outcome<MonitoringState> =
        real.value?.startLocally() ?: Outcome.Failure(
            Failure(FailureKind.UNSUPPORTED, "Monitoring is not ready yet"),
        )

    override suspend fun stopLocally(): Outcome<Unit> {
        val controller = real.value
        if (controller != null) return controller.stopLocally()
        onStopBeforeReady()
        return Outcome.Success(Unit)
    }

    override fun observe(): Flow<MonitoringStatus> =
        real.flatMapLatest { it?.observe() ?: idle }
}
