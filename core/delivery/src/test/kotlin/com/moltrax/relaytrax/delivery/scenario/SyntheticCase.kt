package com.moltrax.relaytrax.delivery.scenario

import com.moltrax.relaytrax.domain.Feature

/** One named synthetic scenario. Test-only; nothing in it is real data. */
data class SyntheticCase(val id: String, val feature: Feature, val scenario: String) {
    init {
        require(id.length in 1..128) { "id must contain 1..128 characters" }
        require(scenario.length in 1..128) { "scenario must contain 1..128 characters" }
    }
}

/** What a scenario produced. [safeDetail] is a short, sanitized note, never message content. */
data class ScenarioResult(val caseId: String, val passed: Boolean, val safeDetail: String?) {
    init {
        safeDetail?.let { require(it.length in 1..256) { "safeDetail must contain 1..256 characters" } }
    }
}
