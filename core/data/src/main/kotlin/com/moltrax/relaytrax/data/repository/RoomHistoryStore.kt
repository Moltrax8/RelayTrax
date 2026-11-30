package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.data.db.HistoryRow
import com.moltrax.relaytrax.data.db.NoticePayloadCodec
import com.moltrax.relaytrax.data.db.RecipientIdentityCodec
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.Cursor
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Page
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.HistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant

class RoomHistoryStore(
    private val database: RelayDatabase,
    private val cipher: FieldCipher,
    private val clock: Clock,
) : HistoryStore {

    override suspend fun page(
        filter: HistoryFilter,
        cursor: Cursor?,
        limit: Int,
    ): Page<HistoryItem> {
        val boundedLimit = limit.coerceIn(1, Limits.HISTORY_PAGE_MAX)
        val parsed = cursor?.let(::parseCursor)
        if (cursor != null && parsed == null) {
            return Page(emptyList(), null)
        }
        val cursorTime = parsed?.first ?: Long.MAX_VALUE
        val cursorId = parsed?.second ?: CURSOR_END
        val rows = database.deliveryDao().historyPage(
            feature = filter.feature?.name,
            state = filter.state?.name,
            from = filter.from?.toEpochMilli(),
            to = filter.to?.toEpochMilli(),
            query = filter.query
                ?.takeIf { it.isNotEmpty() }
                ?.let { "%${escapeLike(it)}%" },
            cursorTime = cursorTime,
            cursorId = cursorId,
            limit = boundedLimit,
        )
        val now = clock.now()
        val items = rows.mapNotNull { row -> row.toItem(now) }
        val nextCursor = if (rows.size == boundedLimit && rows.isNotEmpty()) {
            val last = rows.last()
            Cursor("${last.occurredAt}:${last.id}")
        } else {
            null
        }
        return Page(items, nextCursor)
    }

    override fun observeStats(): Flow<LocalStats> =
        database.deliveryDao().observeStateCounts()
            .map(::toStats)
            .distinctUntilChanged()

    override suspend fun clearTerminal(before: Instant): Outcome<Int> = try {
        Outcome.Success(database.deliveryDao().clearTerminal(before.toEpochMilli()))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "History could not be cleared")
    }

    private fun HistoryRow.toItem(now: Instant): HistoryItem? {
        val identity = cipher.decrypt(
            identityCiphertext,
            FieldAad(RECIPIENT_ALIAS, RECIPIENT_TABLE, approvalId),
        )
        val decodedIdentity = (identity as? Outcome.Success)?.value
            ?.let(RecipientIdentityCodec::decode)
            ?: return null
        val payload = cipher.decrypt(
            payloadCiphertext,
            FieldAad(PAYLOAD_ALIAS, EVENT_TABLE, eventId),
        )
        val notice = (payload as? Outcome.Success)?.value
            ?.let(NoticePayloadCodec::decode)
            ?: return null
        val deliveryState = runCatching { DeliveryState.valueOf(state) }.getOrNull() ?: return null
        return runCatching {
            HistoryItem(
                id = DeliveryId(id),
                eventId = EventId(eventId),
                feature = Feature.valueOf(feature),
                occurredAt = Instant.ofEpochMilli(occurredAt),
                deviceLabel = notice.deviceLabel,
                recipientLabel = decodedIdentity.displayName,
                state = deliveryState,
                ambiguity = ambiguity?.let(AmbiguityReason::valueOf),
                safeError = safeError,
                remoteMessageId = remoteMessageId,
                canRetry = (deliveryState == DeliveryState.FAILED ||
                    deliveryState == DeliveryState.AMBIGUOUS) &&
                    manualRetryCount < Limits.MAX_MANUAL_RETRIES &&
                    Instant.ofEpochMilli(expiresAt).isAfter(now),
            )
        }.getOrNull()
    }

    private fun toStats(rows: List<com.moltrax.relaytrax.data.db.StateCountRow>): LocalStats {
        var sent = 0L
        var pending = 0L
        var sending = 0L
        var retrying = 0L
        var ambiguous = 0L
        var failed = 0L
        var cancelled = 0L
        var expired = 0L
        for (row in rows) {
            when (row.state) {
                DeliveryState.SENT.name -> sent = row.count
                DeliveryState.PENDING.name -> pending = row.count
                DeliveryState.SENDING.name -> sending = row.count
                DeliveryState.RETRYING.name -> retrying = row.count
                DeliveryState.AMBIGUOUS.name -> ambiguous = row.count
                DeliveryState.FAILED.name -> failed = row.count
                DeliveryState.CANCELLED.name -> cancelled = row.count
                DeliveryState.EXPIRED.name -> expired = row.count
            }
        }
        val total = sent + pending + sending + retrying + ambiguous + failed + cancelled + expired
        return LocalStats(
            total = total,
            sent = sent,
            pending = pending,
            sending = sending,
            retrying = retrying,
            ambiguous = ambiguous,
            failed = failed,
            cancelled = cancelled,
            expired = expired,
        )
    }

    private fun parseCursor(cursor: Cursor): Pair<Long, String>? {
        val separator = cursor.value.indexOf(':')
        if (separator <= 0 || separator == cursor.value.lastIndex) return null
        val time = cursor.value.substring(0, separator).toLongOrNull() ?: return null
        val id = cursor.value.substring(separator + 1)
        return time to id
    }

    private fun escapeLike(value: String): String = value
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    private companion object {
        const val RECIPIENT_ALIAS = "recipient.identity"
        const val RECIPIENT_TABLE = "recipient_approvals"
        const val PAYLOAD_ALIAS = "event.payload"
        const val EVENT_TABLE = "events"
        const val CURSOR_END = "\uFFFF"
    }
}
