package com.moltrax.relaytrax.domain

import com.moltrax.relaytrax.domain.policy.ReleaseGate
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseGateTest {

    private val requirements = ReleaseRequirements(
        software = setOf("P01-01", "P01-02"),
        hardware = setOf("P01-04"),
        release = setOf("P11-06"),
    )
    private val allowed = ReleaseAuthorization(true, true, true)
    private val validArtifact = VerificationReport(listOf(VerificationCheck("hash", true), VerificationCheck("signer", true)))

    private fun record(id: String, gate: AcceptanceGate, status: AcceptanceStatus = AcceptanceStatus.PASS, evidence: String? = "docs/evidence/X.md") =
        AcceptanceRecord(id, gate, status, evidence)

    private val goodRecords = listOf(
        record("P01-01", AcceptanceGate.SOFTWARE),
        record("P01-02", AcceptanceGate.SOFTWARE),
        record("P01-04", AcceptanceGate.HARDWARE),
        record("P11-06", AcceptanceGate.RELEASE, evidence = "https://github.com/Moltrax8/RelayTrax/releases/tag/v1.0.0"),
    )

    private fun device(result: AcceptanceStatus = AcceptanceStatus.PASS, finished: String = "2026-12-01T01:00:00Z", path: String = "docs/evidence/device.md") =
        DeviceTestRecord(
            "Redmi Note 9S", "QKQ1.191215.002", "MIUI 12.0.3", Instant.parse("2026-12-01T00:00:00Z"),
            Instant.parse(finished), "SMS notice arrives once", "Arrived once", path, result,
        )

    private fun evidence(
        records: List<AcceptanceRecord> = goodRecords,
        devices: List<DeviceTestRecord> = listOf(device()),
        artifact: VerificationReport = validArtifact,
    ) = ReleaseEvidence(records, devices, artifact)

    private fun decide(
        evidence: ReleaseEvidence = evidence(),
        requirements: ReleaseRequirements = this.requirements,
        authorization: ReleaseAuthorization = allowed,
    ) = ReleaseGate.evaluate(evidence, requirements, authorization)

    private fun reasons(decision: ReleaseDecision) = (decision as ReleaseDecision.Blocked).reasons

    @Test
    fun everythingPresentPassingAndAuthorizedIsApproved() {
        assertEquals(ReleaseDecision.Approved, decide())
    }

    @Test
    fun aMissingRequiredIdBlocks() {
        assertEquals(setOf("missing:P01-02"), reasons(decide(evidence(goodRecords.filterNot { it.id == "P01-02" }))))
    }

    @Test
    fun aDuplicateIdBlocksEvenWhenBothCopiesPass() {
        val doubled = goodRecords + record("P01-01", AcceptanceGate.SOFTWARE)
        assertEquals(setOf("duplicate:P01-01"), reasons(decide(evidence(doubled))))
    }

    @Test
    fun anUnknownIdBlocksAndAnUnrecognisableOneIsNeverEchoed() {
        val extra = goodRecords + record("P99-01", AcceptanceGate.SOFTWARE) + record("weird\u0007id", AcceptanceGate.SOFTWARE)
        val result = reasons(decide(evidence(extra)))
        assertEquals(setOf("unknown:P99-01", "unknown:invalid"), result)
    }

    @Test
    fun everyNonPassStatusBlocks() {
        for (status in listOf(AcceptanceStatus.FAIL, AcceptanceStatus.BLOCKED, AcceptanceStatus.NOT_RUN)) {
            val records = goodRecords.map { if (it.id == "P01-04") it.copy(status = status) else it }
            assertEquals(status.name, setOf("not_pass:P01-04"), reasons(decide(evidence(records))))
        }
    }

    @Test
    fun aPassWithoutUsableEvidenceBlocks() {
        for (bad in listOf(null, "   ", "/etc/passwd", "../outside.md", "http://insecure.example/x", "C:\\x")) {
            val records = goodRecords.map { if (it.id == "P01-01") it.copy(evidence = bad) else it }
            assertEquals(bad.toString(), setOf("no_evidence:P01-01"), reasons(decide(evidence(records))))
        }
        assertTrue(runCatching { record("P01-01", AcceptanceGate.SOFTWARE, evidence = "") }.isFailure)
    }

    @Test
    fun aRecordInTheWrongGateBlocks() {
        val records = goodRecords.map { if (it.id == "P01-04") it.copy(gate = AcceptanceGate.SOFTWARE) else it }
        assertEquals(setOf("gate_mismatch:P01-04"), reasons(decide(evidence(records))))
    }

    @Test
    fun noPhysicalTestsBlocks() {
        assertEquals(setOf("no_device_tests"), reasons(decide(evidence(devices = emptyList()))))
    }

    @Test
    fun anInvalidOrNonPassingDeviceTestBlocks() {
        assertEquals(setOf("device_invalid:0"), reasons(decide(evidence(devices = listOf(device(finished = "2026-11-30T00:00:00Z"))))))
        assertEquals(setOf("device_invalid:0"), reasons(decide(evidence(devices = listOf(device(path = "/abs/path"))))))
        for (status in listOf(AcceptanceStatus.FAIL, AcceptanceStatus.BLOCKED, AcceptanceStatus.NOT_RUN)) {
            assertEquals(setOf("device_not_pass:0"), reasons(decide(evidence(devices = listOf(device(result = status))))))
        }
    }

    @Test
    fun oneBadDeviceTestAmongGoodOnesStillBlocks() {
        val mixed = listOf(device(), device(result = AcceptanceStatus.FAIL), device())
        assertEquals(setOf("device_not_pass:1"), reasons(decide(evidence(devices = mixed))))
    }

    @Test
    fun anArtifactThatDidNotVerifyBlocks() {
        val failed = VerificationReport(listOf(VerificationCheck("hash", true), VerificationCheck("signer", false)))
        assertEquals(setOf("artifact_invalid"), reasons(decide(evidence(artifact = failed))))
        assertEquals(setOf("artifact_invalid"), reasons(decide(evidence(artifact = VerificationReport(emptyList())))))
    }

    @Test
    fun eachMissingOwnerDecisionBlocksOnItsOwn() {
        assertEquals(setOf("visibility_not_approved"), reasons(decide(authorization = allowed.copy(ownerApprovedVisibility = false))))
        assertEquals(setOf("publication_not_approved"), reasons(decide(authorization = allowed.copy(ownerApprovedPublication = false))))
        assertEquals(setOf("signing_not_authorized"), reasons(decide(authorization = allowed.copy(signingAuthorized = false))))
    }

    @Test
    fun invalidRequirementsBlockBeforeAnythingElseIsTrusted() {
        val overlapping = requirements.copy(release = setOf("P01-01"))
        val empty = requirements.copy(hardware = emptySet())
        val malformed = requirements.copy(release = setOf("not-an-id"))
        for (bad in listOf(overlapping, empty, malformed)) {
            assertTrue(reasons(decide(requirements = bad)).contains("requirements_invalid"))
        }
    }

    @Test
    fun everythingWrongReportsEveryReasonAndNeverApproves() {
        val decision = decide(evidence(emptyList(), emptyList(), VerificationReport(emptyList())), authorization = ReleaseAuthorization(false, false, false))
        val result = reasons(decision)
        for (expected in listOf("missing:P01-01", "missing:P11-06", "no_device_tests", "artifact_invalid", "visibility_not_approved")) {
            assertTrue(expected, expected in result)
        }
        assertTrue(result.all { it.length in 1..64 })
    }

    @Test
    fun modelsRefuseOutOfRangeValues() {
        assertTrue(runCatching { AcceptanceRecord("", AcceptanceGate.SOFTWARE, AcceptanceStatus.PASS, null) }.isFailure)
        assertTrue(runCatching { AcceptanceRecord("x".repeat(17), AcceptanceGate.SOFTWARE, AcceptanceStatus.PASS, null) }.isFailure)
        assertTrue(runCatching { AcceptanceRecord("P01-01", AcceptanceGate.SOFTWARE, AcceptanceStatus.PASS, "e".repeat(257)) }.isFailure)
        assertTrue(runCatching { ReleaseEvidence(List(201) { goodRecords[0] }, emptyList(), validArtifact) }.isFailure)
        assertTrue(runCatching { ReleaseEvidence(emptyList(), List(101) { device() }, validArtifact) }.isFailure)
        assertTrue(runCatching { ReleaseDecision.Blocked(emptySet()) }.isFailure)
        assertTrue(runCatching { ReleaseDecision.Blocked(setOf("x".repeat(65))) }.isFailure)
    }

    @Test
    fun deviceRecordValidationChecksEveryField() {
        assertTrue(device().validate() is Outcome.Success)
        assertTrue(device().copy(model = " ").validate() is Outcome.Failure)
        assertTrue(device().copy(osBuild = "x".repeat(129)).validate() is Outcome.Failure)
        assertTrue(device().copy(miuiLabel = "").validate() is Outcome.Failure)
        assertTrue(device().copy(miuiLabel = null).validate() is Outcome.Success)
        assertTrue(device().copy(expected = "").validate() is Outcome.Failure)
        assertTrue(device().copy(observed = "o".repeat(1_001)).validate() is Outcome.Failure)
        assertFalse(DeviceTestRecord.isRepoRelative("a/../b"))
    }
}
