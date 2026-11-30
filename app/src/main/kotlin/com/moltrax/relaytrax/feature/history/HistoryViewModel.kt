package com.moltrax.relaytrax.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.delivery.AmbiguousResolution
import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.domain.Cursor
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.HistoryStore
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HistoryMessage {
    RETRY_SCHEDULED,
    RETRY_REFUSED,
    RETRY_EXPIRED,
    RESOLVED,
    CANCELLED,
    CANCELLED_IN_FLIGHT,
    CANCEL_REFUSED,
    CLEARED,
    FAILED,
}

data class HistoryUiState(
    val filter: HistoryFilter = HistoryFilter(null, null, null, null, null),
    val items: List<HistoryItem> = emptyList(),
    val nextCursor: Cursor? = null,
    val loaded: Boolean = false,
    val stats: LocalStats = LocalStats.EMPTY,
    val message: HistoryMessage? = null,
    val clearedCount: Int = 0,
)

/**
 * History and the review actions on it. Every change to a delivery goes through
 * [DeliveryCoordinator], which re-checks authorization and the retry budget; nothing here sends,
 * and nothing here writes a delivery row itself.
 */
class HistoryViewModel(
    private val history: HistoryStore,
    private val coordinator: DeliveryCoordinator,
    private val clock: Clock,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            history.observeStats().collect { stats -> _state.update { it.copy(stats = stats) } }
        }
        viewModelScope.launch { refresh() }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    suspend fun refresh() {
        val page = history.page(_state.value.filter, null, Limits.HISTORY_PAGE_DEFAULT)
        _state.update { it.copy(items = page.items, nextCursor = page.nextCursor, loaded = true) }
    }

    suspend fun setFilter(filter: HistoryFilter) {
        _state.update { it.copy(filter = filter, items = emptyList(), nextCursor = null, loaded = false) }
        refresh()
    }

    suspend fun loadMore() {
        val cursor = _state.value.nextCursor ?: return
        val page = history.page(_state.value.filter, cursor, Limits.HISTORY_PAGE_DEFAULT)
        _state.update { it.copy(items = it.items + page.items, nextCursor = page.nextCursor) }
    }

    suspend fun requestRetry(id: DeliveryId, duplicateRiskAcknowledged: Boolean): Outcome<DeliveryRecord> {
        val result = coordinator.retryManually(id, duplicateRiskAcknowledged)
        val message = when (result) {
            is Outcome.Success -> HistoryMessage.RETRY_SCHEDULED
            is Outcome.Failure -> if (result.failure.kind == FailureKind.EXPIRED) {
                HistoryMessage.RETRY_EXPIRED
            } else {
                HistoryMessage.RETRY_REFUSED
            }
        }
        finish(message)
        return result
    }

    suspend fun resolveAmbiguous(id: DeliveryId, resolution: AmbiguousResolution): Outcome<DeliveryRecord> {
        val result = coordinator.resolveAmbiguous(id, resolution)
        finish(if (result is Outcome.Success) HistoryMessage.RESOLVED else HistoryMessage.FAILED)
        return result
    }

    /** A row that was being sent when cancelled is reported as uncertain, never as cleanly cancelled. */
    suspend fun cancel(id: DeliveryId): Outcome<Unit> {
        val wasSending = _state.value.items.firstOrNull { it.id == id }?.state == DeliveryState.SENDING
        val result = coordinator.cancel(id)
        finish(
            when {
                result is Outcome.Failure -> HistoryMessage.CANCEL_REFUSED
                wasSending -> HistoryMessage.CANCELLED_IN_FLIGHT
                else -> HistoryMessage.CANCELLED
            },
        )
        return result
    }

    /** Deletes only finished rows last changed before [olderThan]; waiting and ambiguous work stays. */
    suspend fun clearFinished(olderThan: Instant = clock.now()): Outcome<Int> {
        val result = history.clearTerminal(olderThan)
        if (result is Outcome.Success) {
            _state.update { it.copy(clearedCount = result.value) }
            finish(HistoryMessage.CLEARED)
        } else {
            finish(HistoryMessage.FAILED)
        }
        return result
    }

    fun filterFor(feature: Feature?, state: DeliveryState?, days: Long? = null): HistoryFilter =
        HistoryFilter(
            feature = feature,
            state = state,
            from = days?.let { clock.now().minus(Duration.ofDays(it)) },
            to = null,
            query = null,
        )

    private suspend fun finish(message: HistoryMessage) {
        _state.update { it.copy(message = message) }
        refresh()
    }
}
