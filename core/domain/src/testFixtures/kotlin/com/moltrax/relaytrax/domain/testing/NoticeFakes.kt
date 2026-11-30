package com.moltrax.relaytrax.domain.testing

import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PlatformNoticeEvent
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.ports.PlatformNoticeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** Test double for the platform: events are pushed by the test, nothing is read from a device. */
class FakePlatformNoticeSource : PlatformNoticeSource {
    private val shared = MutableSharedFlow<PlatformNoticeEvent>(extraBufferCapacity = 64)
    val approvals = mutableListOf<SourceApproval>()
    var openSessions = 0
        private set

    override fun open(approval: SourceApproval): Outcome<NoticeSession> {
        approvals += approval
        openSessions++
        return Outcome.Success(
            object : NoticeSession {
                private var closed = false
                override val events: Flow<PlatformNoticeEvent> = shared

                override fun close() {
                    if (!closed) {
                        closed = true
                        openSessions--
                    }
                }
            },
        )
    }

    fun emit(event: PlatformNoticeEvent) {
        shared.tryEmit(event)
    }
}

/** Same uniqueness, cap and enabledAt rules as the Room rule store. */
class InMemorySmsRuleStore(
    private val clock: com.moltrax.relaytrax.domain.ports.Clock,
) : com.moltrax.relaytrax.domain.ports.SmsRuleStore {
    private val rows = linkedMapOf<String, com.moltrax.relaytrax.domain.SenderRule>()

    override suspend fun list(): List<com.moltrax.relaytrax.domain.SenderRule> = rows.values.toList()

    override suspend fun save(rule: com.moltrax.relaytrax.domain.SenderRule): Outcome<com.moltrax.relaytrax.domain.RuleId> {
        val duplicate = rows.values.any {
            it.id != rule.id && it.key.canonical == rule.key.canonical && it.simScope == rule.simScope
        }
        if (duplicate) {
            return Outcome.Failure(
                com.moltrax.relaytrax.domain.Failure(com.moltrax.relaytrax.domain.FailureKind.CONFLICT, "duplicate"),
            )
        }
        if (rule.id.value !in rows && rows.size >= com.moltrax.relaytrax.domain.Limits.MAX_SMS_RULES) {
            return Outcome.Failure(
                com.moltrax.relaytrax.domain.Failure(com.moltrax.relaytrax.domain.FailureKind.VALIDATION, "limit"),
            )
        }
        rows[rule.id.value] = rule
        return Outcome.Success(rule.id)
    }

    override suspend fun setEnabled(id: com.moltrax.relaytrax.domain.RuleId, enabled: Boolean): Outcome<Unit> {
        val rule = rows[id.value] ?: return Outcome.Failure(
            com.moltrax.relaytrax.domain.Failure(com.moltrax.relaytrax.domain.FailureKind.NOT_FOUND, "missing"),
        )
        rows[id.value] = rule.copy(
            enabled = enabled,
            enabledAt = if (enabled) (if (rule.enabled) rule.enabledAt else clock.now()) else null,
            updatedAt = clock.now(),
        )
        return Outcome.Success(Unit)
    }

    override suspend fun delete(id: com.moltrax.relaytrax.domain.RuleId): Outcome<Unit> {
        rows.remove(id.value)
        return Outcome.Success(Unit)
    }
}
