package com.moltrax.relaytrax.delivery

import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.moltrax.relaytrax.delivery.testing.FakeTokenAuthority
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.testing.FakeMonitoringController
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryConsentStore
import com.moltrax.relaytrax.domain.testing.InMemoryRecipientStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class ReadyProbe(var status: CapabilityStatus = CapabilityStatus.READY) : PermissionProbe {
    override fun snapshot() = CapabilitySnapshot(
        mapOf(PermissionKind.RECEIVE_SMS to status),
        true,
        Instant.EPOCH,
    )
}

class AppAuthorityProviderTest {

    private val clock = FixedClock()
    private val bus = RecordingAuthorityChangeBus()
    private val consent = InMemoryConsentStore(clock, bus)
    private val recipients = InMemoryRecipientStore(clock, bus)
    private val tokens = FakeTokenAuthority(2)
    private val monitoring = FakeMonitoringController()
    private val probe = ReadyProbe()
    private val provider = AppAuthorityProvider(consent, recipients, tokens, monitoring, probe)

    private suspend fun approve(chat: Long) =
        (recipients.upsertApproval(RecipientApprovalDraft(null, PrivateChatId(chat), "R$chat", null)) as Outcome.Success).value

    @Test
    fun withoutConsentOrATokenThereAreNoAuthoritiesAndThatIsNotAnError() = runBlocking {
        approve(1)
        val none = provider.authorities(Feature.SMS_NOTICE)
        assertTrue((none as Outcome.Success).value.isEmpty())

        consent.setLocalConsent(Feature.SMS_NOTICE, true, PolicyVersions.SMS_NOTICE)
        tokens.generation = 0
        assertTrue((provider.authorities(Feature.SMS_NOTICE) as Outcome.Success).value.isEmpty())
    }

    @Test
    fun onlyApprovedRecipientsCarryTheCurrentGenerationsAndPolicyVersion() = runBlocking {
        val first = approve(1)
        val second = approve(2)
        recipients.revokeLocally(second.id)
        val consentGeneration = (consent.setLocalConsent(Feature.SMS_NOTICE, true, PolicyVersions.SMS_NOTICE) as Outcome.Success).value.generation

        val authorities = (provider.authorities(Feature.SMS_NOTICE) as Outcome.Success).value
        assertEquals(1, authorities.size)
        val only = authorities.single()
        assertEquals(first.id, only.approvalId)
        assertEquals(first.generation, only.approvalGeneration)
        assertEquals(consentGeneration, only.consentGeneration)
        assertEquals(2L, only.tokenGeneration.value)
        assertEquals(PolicyVersions.SMS_NOTICE, only.policyVersion)
    }

    @Test
    fun aSnapshotReflectsTheLiveStateEveryTimeItIsAsked() = runBlocking {
        val approval = approve(1)
        consent.setLocalConsent(Feature.SMS_NOTICE, true, PolicyVersions.SMS_NOTICE)
        monitoring.emit(MonitoringStatus(MonitoringState.ACTIVE, Instant.EPOCH))

        val live = (provider.snapshot(Feature.SMS_NOTICE, approval.id) as Outcome.Success).value
        assertEquals(MonitoringState.ACTIVE, live.monitoringState)
        assertEquals(2L, live.tokenGeneration.value)
        assertTrue(live.consent.enabled)

        recipients.revokeLocally(approval.id)
        consent.setLocalConsent(Feature.SMS_NOTICE, false, 0)
        monitoring.stopLocally()
        probe.status = CapabilityStatus.DENIED
        tokens.generation = 3

        val after = (provider.snapshot(Feature.SMS_NOTICE, approval.id) as Outcome.Success).value
        assertEquals(MonitoringState.INACTIVE, after.monitoringState)
        assertEquals(3L, after.tokenGeneration.value)
        assertTrue(!after.consent.enabled)
        assertEquals(CapabilityStatus.DENIED, after.capability.permissions[PermissionKind.RECEIVE_SMS])
    }

    @Test
    fun anUnknownRecipientIsNotFound() = runBlocking {
        val result = provider.snapshot(Feature.SMS_NOTICE, RecipientId("ghost"))
        assertEquals(FailureKind.NOT_FOUND, (result as Outcome.Failure).failure.kind)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkManagerQueueSchedulerTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val clock = FixedClock()

    private fun scheduler(): WorkManagerQueueScheduler {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        return WorkManagerQueueScheduler(context, clock)
    }

    private fun scheduled(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(WorkManagerQueueScheduler.UNIQUE_NAME).get()

    @Test
    fun theJobIsUniqueNetworkConstrainedAndDelayedUntilTheDueTime() = runBlocking {
        scheduler().scheduleAt(clock.now().plusSeconds(90))
        val work = scheduled().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        assertEquals(90_000L, work.initialDelayMillis)
        assertEquals("relaytrax-delivery", WorkManagerQueueScheduler.UNIQUE_NAME)
    }

    @Test
    fun aPastDueTimeRunsImmediatelyRatherThanBeingScheduledInThePast() = runBlocking {
        scheduler().scheduleAt(clock.now().minusSeconds(500))
        assertEquals(0L, scheduled().single().initialDelayMillis)
    }

    @Test
    fun schedulingAgainChainsInsteadOfCancellingAndTheNameStaysTheSame() = runBlocking {
        val scheduler = scheduler()
        scheduler.scheduleAt(clock.now().plusSeconds(10))
        scheduler.scheduleAt(clock.now().plusSeconds(20))
        val states = scheduled().map { it.state }
        assertTrue(states.none { it == WorkInfo.State.CANCELLED })
        assertTrue(states.isNotEmpty() && states.size <= 2)
    }

    @Test
    fun noPayloadOrIdentifierTravelsInTheWorkRequest() = runBlocking {
        scheduler().scheduleAt(clock.now())
        val work = scheduled().single()
        assertEquals(setOf("com.moltrax.relaytrax.delivery.DeliveryWorker"), work.tags)
    }
}
