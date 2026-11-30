package com.moltrax.relaytrax.feature.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.delivery.AmbiguousResolution
import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.delivery.testing.FakeAuthorityProvider
import com.moltrax.relaytrax.delivery.testing.FakeTokenAuthority
import com.moltrax.relaytrax.delivery.testing.InMemoryDeliveryRepository
import com.moltrax.relaytrax.delivery.testing.InMemoryEventRepository
import com.moltrax.relaytrax.delivery.testing.RecordingAuditLog
import com.moltrax.relaytrax.delivery.testing.RecordingScheduler
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.Cursor
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Page
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.ports.HistoryStore
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.ui.RelayTraxTheme
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

/** History over the in-memory queue, following the Room store's projection and `canRetry` rule. */
private class FakeHistoryStore(
    private val repository: InMemoryDeliveryRepository,
    private val clock: FixedClock,
) : HistoryStore {

    private val stats = MutableStateFlow(LocalStats.EMPTY)

    private fun item(row: DeliveryRecord) = HistoryItem(
        id = row.id,
        eventId = row.eventId,
        feature = row.feature,
        occurredAt = row.createdAt,
        deviceLabel = "Test phone",
        recipientLabel = "Owner",
        state = row.state,
        ambiguity = row.ambiguity,
        safeError = row.safeError,
        remoteMessageId = row.remoteMessageId,
        canRetry = (row.state == DeliveryState.FAILED || row.state == DeliveryState.AMBIGUOUS) &&
            row.manualRetryCount < 3 && row.expiresAt.isAfter(clock.now()),
    )

    override suspend fun page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem> {
        val matching = repository.all
            .filter { filter.state == null || it.state == filter.state }
            .filter { filter.feature == null || it.feature == filter.feature }
            .filter { filter.from == null || !it.createdAt.isBefore(filter.from!!) }
            .sortedWith(compareByDescending<DeliveryRecord> { it.createdAt }.thenByDescending { it.id.value })
        val offset = cursor?.value?.toIntOrNull() ?: 0
        val slice = matching.drop(offset).take(limit)
        val next = if (offset + limit < matching.size) Cursor((offset + limit).toString()) else null
        return Page(slice.map(::item), next)
    }

    override fun observeStats(): Flow<LocalStats> = stats

    override suspend fun clearTerminal(before: Instant): Outcome<Int> {
        val terminal = setOf(DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.CANCELLED, DeliveryState.EXPIRED)
        val doomed = repository.all.filter { it.state in terminal && it.updatedAt.isBefore(before) }
        repository.removeAll(doomed.map { it.id })
        return Outcome.Success(doomed.size)
    }
}

private val T0: Instant = Instant.parse("2026-01-01T00:00:00Z")

private fun row(
    id: String,
    state: DeliveryState = DeliveryState.PENDING,
    manual: Int = 0,
    expires: Instant = T0.plus(Duration.ofDays(7)),
    ambiguity: AmbiguityReason? = null,
    lease: String? = null,
    offset: Long = 0,
    safeError: String? = null,
    created: Instant = T0.plusSeconds(offset),
) = DeliveryRecord(
    id = DeliveryId(id),
    eventId = EventId("e-$id"),
    feature = Feature.SMS_NOTICE,
    approvalId = RecipientId("r1"),
    approvalGeneration = 1,
    consentGeneration = 1,
    tokenGeneration = TokenGeneration(1),
    policyVersion = PolicyVersions.SMS_NOTICE,
    state = state,
    attempt = 0,
    manualRetryCount = manual,
    nextDueAt = T0,
    expiresAt = expires,
    leaseId = lease,
    leaseUntil = lease?.let { T0.plusSeconds(120) },
    ambiguity = ambiguity,
    safeError = safeError,
    remoteMessageId = null,
    createdAt = created,
    updatedAt = T0,
)

class HistoryViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = FixedClock(T0)
    private val events = InMemoryEventRepository()
    private val repository = InMemoryDeliveryRepository(events, clock)
    private val authority = FakeAuthorityProvider { clock.now() }.also { it.approve("r1", chat = 1) }
    private val audit = RecordingAuditLog()
    private val coordinator = DeliveryCoordinator(
        repository, authority, FakeTokenAuthority(1), audit, RecordingScheduler(), clock,
    )
    private val store = FakeHistoryStore(repository, clock)

    private fun viewModel() = HistoryViewModel(store, coordinator, clock)

    // P07-01
    @Test
    fun anEmptyHistoryIsLoadedAndSaysSo() = runTest {
        val vm = viewModel()
        assertTrue(vm.state.value.loaded)
        assertTrue(vm.state.value.items.isEmpty())
        assertNull(vm.state.value.nextCursor)
    }

    @Test
    fun pagesLoadNewestFirstAndLoadMoreAppendsWithoutRepeats() = runTest {
        repeat(60) { repository.put(row("d$it", offset = it.toLong())) }
        val vm = viewModel()
        assertEquals(50, vm.state.value.items.size)
        assertEquals("d59", vm.state.value.items.first().id.value)
        assertTrue(vm.state.value.nextCursor != null)

        vm.loadMore()
        assertEquals(60, vm.state.value.items.size)
        assertEquals(60, vm.state.value.items.map { it.id }.toSet().size)
        assertNull(vm.state.value.nextCursor)
    }

    @Test
    fun aFilterReplacesTheListAndAnUnmatchedFilterIsEmptyNotLoading() = runTest {
        repository.put(row("a", DeliveryState.SENT))
        repository.put(row("b", DeliveryState.FAILED))
        val vm = viewModel()
        vm.setFilter(HistoryFilter(null, DeliveryState.FAILED, null, null, null))
        assertEquals(listOf("b"), vm.state.value.items.map { it.id.value })
        vm.setFilter(HistoryFilter(null, DeliveryState.EXPIRED, null, null, null))
        assertTrue(vm.state.value.loaded)
        assertTrue(vm.state.value.items.isEmpty())
    }

    // P07-05
    @Test
    fun retryOfAFailedRowSchedulesANewAttemptAndIsAudited() = runTest {
        repository.put(row("d1", DeliveryState.FAILED, safeError = "blocked"))
        val vm = viewModel()
        assertTrue(vm.state.value.items.single().canRetry)

        assertTrue(vm.requestRetry(DeliveryId("d1"), false) is Outcome.Success)
        assertEquals(HistoryMessage.RETRY_SCHEDULED, vm.state.value.message)
        assertEquals(DeliveryState.PENDING, repository.all.single().state)
        assertTrue(audit.entries.any { it.action == "delivery.retry" })
    }

    @Test
    fun retryIsDeniedAfterTheRecipientIsRevoked() = runTest {
        repository.put(row("d1", DeliveryState.FAILED))
        authority.revoke("r1")
        val vm = viewModel()
        assertTrue(vm.requestRetry(DeliveryId("d1"), false) is Outcome.Failure)
        assertEquals(HistoryMessage.RETRY_REFUSED, vm.state.value.message)
        assertEquals(DeliveryState.FAILED, repository.all.single().state)
    }

    @Test
    fun theManualRetryBudgetAndExpiryAreEnforcedAndNotOfferedAsRetryable() = runTest {
        repository.put(row("spent", DeliveryState.FAILED, manual = 3, offset = 2))
        repository.put(row("late", DeliveryState.FAILED, expires = T0.minusSeconds(1), created = T0.minusSeconds(100)))
        val vm = viewModel()
        assertTrue(vm.state.value.items.none { it.canRetry })

        assertTrue(vm.requestRetry(DeliveryId("spent"), false) is Outcome.Failure)
        assertEquals(HistoryMessage.RETRY_REFUSED, vm.state.value.message)
        assertTrue(vm.requestRetry(DeliveryId("late"), false) is Outcome.Failure)
        assertEquals(HistoryMessage.RETRY_EXPIRED, vm.state.value.message)
    }

    @Test
    fun anAmbiguousRetryNeedsTheDuplicateRiskAcknowledgementAndSentRowsCannotRetry() = runTest {
        repository.put(row("amb", DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.UNKNOWN_ACK, offset = 2))
        repository.put(row("sent", DeliveryState.SENT, offset = 1))
        val vm = viewModel()

        assertTrue(vm.requestRetry(DeliveryId("amb"), false) is Outcome.Failure)
        assertEquals(DeliveryState.AMBIGUOUS, repository.all.first { it.id.value == "amb" }.state)
        assertTrue(vm.requestRetry(DeliveryId("amb"), true) is Outcome.Success)
        assertTrue(vm.requestRetry(DeliveryId("sent"), true) is Outcome.Failure)
        assertEquals(DeliveryState.SENT, repository.all.first { it.id.value == "sent" }.state)
    }

    @Test
    fun resolvingAnAmbiguousRowClosesItWithoutSendingAndOtherStatesAreRefused() = runTest {
        repository.put(row("amb", DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.NETWORK_TIMEOUT, offset = 2))
        repository.put(row("pend", DeliveryState.PENDING, offset = 1))
        val vm = viewModel()

        assertTrue(vm.resolveAmbiguous(DeliveryId("pend"), AmbiguousResolution.MARK_FAILED) is Outcome.Failure)
        assertEquals(HistoryMessage.FAILED, vm.state.value.message)
        assertTrue(vm.resolveAmbiguous(DeliveryId("amb"), AmbiguousResolution.MARK_CANCELLED) is Outcome.Success)
        assertEquals(HistoryMessage.RESOLVED, vm.state.value.message)
        assertEquals(DeliveryState.CANCELLED, repository.all.first { it.id.value == "amb" }.state)
        assertNull(repository.all.first { it.id.value == "amb" }.ambiguity)
    }

    @Test
    fun cancellingWaitingWorkIsCleanButASendingRowIsReportedAsUncertain() = runTest {
        repository.put(row("wait", DeliveryState.PENDING, offset = 3))
        repository.put(row("busy", DeliveryState.SENDING, lease = "L", offset = 2))
        repository.put(row("done", DeliveryState.SENT, offset = 1))
        val vm = viewModel()

        assertTrue(vm.cancel(DeliveryId("wait")) is Outcome.Success)
        assertEquals(HistoryMessage.CANCELLED, vm.state.value.message)

        assertTrue(vm.cancel(DeliveryId("busy")) is Outcome.Success)
        assertEquals(HistoryMessage.CANCELLED_IN_FLIGHT, vm.state.value.message)
        assertEquals(DeliveryState.AMBIGUOUS, repository.all.first { it.id.value == "busy" }.state)

        assertTrue(vm.cancel(DeliveryId("done")) is Outcome.Failure)
        assertEquals(HistoryMessage.CANCEL_REFUSED, vm.state.value.message)
    }

    // P07-03
    @Test
    fun clearingFinishedHistoryKeepsWaitingSendingAndAmbiguousRows() = runTest {
        repository.put(row("sent", DeliveryState.SENT, offset = 1))
        repository.put(row("failed", DeliveryState.FAILED, offset = 2))
        repository.put(row("pend", DeliveryState.PENDING, offset = 3))
        repository.put(row("busy", DeliveryState.SENDING, lease = "L", offset = 4))
        repository.put(row("amb", DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.UNKNOWN_ACK, offset = 5))
        val vm = viewModel()

        clock.instant = T0.plusSeconds(10)
        val cleared = vm.clearFinished(clock.now()) as Outcome.Success
        assertEquals(2, cleared.value)
        assertEquals(HistoryMessage.CLEARED, vm.state.value.message)
        assertEquals(setOf("pend", "busy", "amb"), vm.state.value.items.map { it.id.value }.toSet())
    }

    @Test
    fun theViewModelOnlyWritesThroughTheCoordinator() = runTest {
        // A source-level guarantee: the history ViewModel does not take a delivery repository.
        val parameters = HistoryViewModel::class.java.constructors.single().parameterTypes.map { it.simpleName }
        assertFalse(parameters.any { it.contains("DeliveryRepository") })
        assertTrue(parameters.contains("DeliveryCoordinator"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun text(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun item(
        id: String = "d1",
        state: DeliveryState = DeliveryState.SENT,
        canRetry: Boolean = false,
        ambiguity: AmbiguityReason? = null,
        error: String? = null,
    ) = HistoryItem(
        DeliveryId(id), EventId("e-$id"), Feature.SMS_NOTICE, T0, "Test phone", "Owner",
        state, ambiguity, error, null, canRetry,
    )

    private fun list(
        state: HistoryUiState,
        choice: HistoryChoice = HistoryChoice.ALL,
        onChoice: (HistoryChoice) -> Unit = {},
        onSelect: (HistoryItem) -> Unit = {},
        onClear: () -> Unit = {},
        onLoadMore: () -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme { HistoryContent(state, choice, onChoice, onLoadMore, onSelect, onClear) }
    }

    private fun detail(
        item: HistoryItem,
        onRetry: (Boolean) -> Unit = {},
        onResolve: (AmbiguousResolution) -> Unit = {},
        onCancel: () -> Unit = {},
    ) = compose.setContent {
        RelayTraxTheme { HistoryDetailScreen(item, null, {}, onRetry, onResolve, onCancel) }
    }

    @Test
    fun anEmptyHistoryShowsTheEmptyStateAndAFilteredOneSaysNothingMatches() {
        list(HistoryUiState(loaded = true))
        compose.onNodeWithText(text(R.string.history_empty)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aFilteredEmptyListHasItsOwnMessage() {
        list(HistoryUiState(loaded = true), choice = HistoryChoice.FAILED)
        compose.onNodeWithText(text(R.string.history_empty_filtered)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rowsShowTheRecipientAndAStateLabelAsTextAndClickingOpensIt() {
        var opened: HistoryItem? = null
        list(
            HistoryUiState(
                loaded = true,
                items = listOf(item("a", DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.UNKNOWN_ACK), item("b", DeliveryState.FAILED, error = "blocked")),
            ),
            onSelect = { opened = it },
        )
        // The label also appears as a filter chip, so the row chip is the second match.
        assertEquals(2, compose.onAllNodesWithText(text(R.string.state_ambiguous)).fetchSemanticsNodes().size)
        compose.onNodeWithText("blocked").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("blocked").performClick()
        assertEquals("b", opened?.id?.value)
    }

    @Test
    fun theSummaryKeepsAmbiguousSeparateFromSentAndGroupsWaitingStates() {
        list(
            HistoryUiState(
                loaded = true,
                stats = LocalStats(total = 12, sent = 3, pending = 2, sending = 1, retrying = 1, ambiguous = 2, failed = 1, cancelled = 1, expired = 1),
            ),
        )
        compose.onNodeWithText("Sent: 3").assertIsDisplayed()
        compose.onNodeWithText("Waiting: 4").assertIsDisplayed()
        compose.onNodeWithText("Needs review: 2").assertIsDisplayed()
        compose.onNodeWithText("Failed: 1").assertIsDisplayed()
        compose.onNodeWithText("Cancelled or expired: 2").assertIsDisplayed()
    }

    @Test
    fun filterChipsReportTheirChoiceAndLoadMoreAppearsOnlyWithACursor() {
        val choices = mutableListOf<HistoryChoice>()
        var more = 0
        list(HistoryUiState(loaded = true, nextCursor = Cursor("x")), onChoice = { choices += it }, onLoadMore = { more++ })
        compose.onNodeWithText(text(R.string.history_filter_review)).performClick()
        compose.onNodeWithText(text(R.string.history_load_more)).performScrollTo().performClick()
        assertEquals(listOf(HistoryChoice.REVIEW), choices)
        assertEquals(1, more)
    }

    @Test
    fun clearingHistoryAsksFirstExplainsTheEffectAndOnlyActsOnConfirm() {
        var cleared = 0
        list(HistoryUiState(loaded = true), onClear = { cleared++ })
        compose.onNodeWithText(text(R.string.history_clear)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.history_clear_confirm_body)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.history_dismiss)).performClick()
        assertEquals(0, cleared)

        compose.onNodeWithText(text(R.string.history_clear)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.history_confirm)).performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun aSentRowOffersNoActionsAtAll() {
        detail(item(state = DeliveryState.SENT))
        compose.onNodeWithText(text(R.string.history_retry)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.history_cancel)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.history_resolve_failed)).assertDoesNotExist()
    }

    @Test
    fun aFailedRetryableRowOffersRetryWithAConfirmationAndNoDuplicateWarning() {
        val calls = mutableListOf<Boolean>()
        detail(item(state = DeliveryState.FAILED, canRetry = true), onRetry = { calls += it })
        compose.onNodeWithText(text(R.string.history_retry)).performClick()
        compose.onNodeWithText(text(R.string.history_retry_duplicate)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.history_retry_go)).performClick()
        assertEquals(listOf(false), calls)
    }

    @Test
    fun anAmbiguousRetryCannotBeConfirmedUntilTheDuplicateRiskIsAcknowledged() {
        val calls = mutableListOf<Boolean>()
        detail(
            item(state = DeliveryState.AMBIGUOUS, canRetry = true, ambiguity = AmbiguityReason.UNKNOWN_ACK),
            onRetry = { calls += it },
        )
        compose.onNodeWithText(text(R.string.history_detail_ambiguous)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.history_retry)).performClick()
        compose.onNodeWithText(text(R.string.history_retry_go)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.history_retry_duplicate)).performClick()
        compose.onNodeWithText(text(R.string.history_retry_go)).assertIsEnabled().performClick()
        assertEquals(listOf(true), calls)
    }

    @Test
    fun resolutionIsOfferedOnlyForAmbiguousRowsAndAsksForConfirmation() {
        val resolved = mutableListOf<AmbiguousResolution>()
        detail(
            item(state = DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.NETWORK_TIMEOUT),
            onResolve = { resolved += it },
        )
        compose.onNodeWithText(text(R.string.history_resolve_failed)).performClick()
        compose.onNodeWithText(text(R.string.history_resolve_confirm_body)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.history_confirm)).performClick()
        assertEquals(listOf(AmbiguousResolution.MARK_FAILED), resolved)
    }

    @Test
    fun cancellingAWaitingDeliveryAsksFirst() {
        var cancelled = 0
        detail(item(state = DeliveryState.PENDING), onCancel = { cancelled++ })
        compose.onNodeWithText(text(R.string.history_cancel)).performClick()
        compose.onNodeWithText(text(R.string.history_dismiss)).performClick()
        assertEquals(0, cancelled)
        compose.onNodeWithText(text(R.string.history_cancel)).performClick()
        compose.onNodeWithText(text(R.string.history_confirm)).performClick()
        assertEquals(1, cancelled)
    }
}
