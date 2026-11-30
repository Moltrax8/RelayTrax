package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RetentionCandidate
import com.moltrax.relaytrax.domain.RetentionDecisionEntry
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.RetentionReport
import java.time.Instant

interface RetentionStore {
    suspend fun nextBatch(
        kind: RetentionKind,
        now: Instant,
        limit: Int,
    ): List<RetentionCandidate>

    suspend fun apply(decisions: List<RetentionDecisionEntry>): Outcome<RetentionReport>
}
