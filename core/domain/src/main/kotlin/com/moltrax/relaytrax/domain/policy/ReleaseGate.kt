package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.AcceptanceGate
import com.moltrax.relaytrax.domain.AcceptanceRecord
import com.moltrax.relaytrax.domain.AcceptanceStatus
import com.moltrax.relaytrax.domain.DeviceTestRecord
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseAuthorization
import com.moltrax.relaytrax.domain.ReleaseDecision
import com.moltrax.relaytrax.domain.ReleaseEvidence
import com.moltrax.relaytrax.domain.ReleaseRequirements

/**
 * The final, fail-closed release decision. It trusts nothing it is not given as evidence: every
 * required acceptance ID must appear exactly once, in the right gate, as PASS with evidence; the
 * physical tests must exist, be valid and pass; the artifact check must have passed; and the owner
 * must have approved visibility, publication and signing. Anything else is a refusal with codes.
 */
object ReleaseGate {

    private val ID = Regex("^P\\d\\d-\\d\\d$")

    fun evaluate(
        evidence: ReleaseEvidence,
        requirements: ReleaseRequirements,
        authorization: ReleaseAuthorization,
    ): ReleaseDecision {
        val reasons = linkedSetOf<String>()
        checkRequirements(requirements, reasons)
        if ("requirements_invalid" !in reasons) checkAcceptance(evidence.acceptance, requirements, reasons)
        checkDeviceTests(evidence.deviceTests, reasons)
        if (!evidence.artifact.passed) reasons += "artifact_invalid"
        if (!authorization.ownerApprovedVisibility) reasons += "visibility_not_approved"
        if (!authorization.ownerApprovedPublication) reasons += "publication_not_approved"
        if (!authorization.signingAuthorized) reasons += "signing_not_authorized"
        return if (reasons.isEmpty()) ReleaseDecision.Approved else ReleaseDecision.Blocked(reasons)
    }

    private fun checkRequirements(requirements: ReleaseRequirements, reasons: MutableSet<String>) {
        val sets = listOf(requirements.software, requirements.hardware, requirements.release)
        val all = sets.flatten()
        val invalid = sets.any { it.isEmpty() } ||
            all.size != all.toSet().size ||
            all.any { !ID.matches(it) }
        if (invalid) reasons += "requirements_invalid"
    }

    private fun checkAcceptance(records: List<AcceptanceRecord>, requirements: ReleaseRequirements, reasons: MutableSet<String>) {
        val gateOf = buildMap {
            requirements.software.forEach { put(it, AcceptanceGate.SOFTWARE) }
            requirements.hardware.forEach { put(it, AcceptanceGate.HARDWARE) }
            requirements.release.forEach { put(it, AcceptanceGate.RELEASE) }
        }
        val byId = records.groupBy { it.id }
        for ((id, group) in byId) {
            // Reason codes are fixed-shape: an unrecognisable id is never echoed back.
            val shown = if (ID.matches(id)) id else "invalid"
            if (id !in gateOf) reasons += "unknown:$shown"
            if (group.size > 1) reasons += "duplicate:$shown"
        }
        for ((id, gate) in gateOf) {
            val record = byId[id]?.firstOrNull()
            when {
                record == null -> reasons += "missing:$id"
                record.gate != gate -> reasons += "gate_mismatch:$id"
                record.status != AcceptanceStatus.PASS -> reasons += "not_pass:$id"
                !hasEvidence(record.evidence) -> reasons += "no_evidence:$id"
            }
        }
    }

    private fun hasEvidence(evidence: String?): Boolean {
        if (evidence.isNullOrBlank()) return false
        return evidence.startsWith("https://") || DeviceTestRecord.isRepoRelative(evidence)
    }

    private fun checkDeviceTests(tests: List<DeviceTestRecord>, reasons: MutableSet<String>) {
        if (tests.isEmpty()) {
            reasons += "no_device_tests"
            return
        }
        tests.forEachIndexed { index, test ->
            if (test.validate() !is Outcome.Success) reasons += "device_invalid:$index"
            if (test.result != AcceptanceStatus.PASS) reasons += "device_not_pass:$index"
        }
    }
}
