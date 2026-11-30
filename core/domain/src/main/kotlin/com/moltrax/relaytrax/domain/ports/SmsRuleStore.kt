package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderRule

interface SmsRuleStore {
    suspend fun list(): List<SenderRule>
    suspend fun save(rule: SenderRule): Outcome<RuleId>
    suspend fun setEnabled(id: RuleId, enabled: Boolean): Outcome<Unit>
    suspend fun delete(id: RuleId): Outcome<Unit>
}
