package com.moltrax.relaytrax.domain.format

import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SmsFields
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeFormatterTest {

    private val at = Instant.parse("2026-01-01T10:30:00Z")
    private val utc = ZoneId.of("UTC")

    private fun sms(fields: SmsFields = SmsFields("My bank", null, false)) = SafeNotice(
        EventId("e1"), DeviceId("d"), "Test phone", Feature.SMS_NOTICE, at, fields, PolicyVersions.SMS_NOTICE,
    )

    private fun text(notice: SafeNotice, zone: ZoneId = utc) =
        (NoticeFormatter.format(notice, zone) as Outcome.Success).value

    @Test
    fun anSmsNoticeIsMetadataOnlyAndStatesThatContentIsWithheld() {
        val expected = listOf(
            "RelayTrax - SMS notice",
            "Device: Test phone",
            "Rule: My bank",
            "Message content: withheld",
            "Time: 2026-01-01 10:30:00 +00:00",
        ).joinToString("\n")
        assertEquals(expected, text(sms()))
    }

    @Test
    fun theSimLineAppearsOnlyWhenApprovedAndSaysUnknownWhenTheLabelIsMissing() {
        assertFalse(text(sms()).contains("SIM"))
        assertTrue(text(sms(SmsFields("My bank", "SIM 2", true))).contains("SIM: SIM 2"))
        assertTrue(text(sms(SmsFields("My bank", null, true))).contains("SIM: unknown"))
        assertFalse(text(sms(SmsFields("My bank", "SIM 2", false))).contains("SIM 2"))
    }

    @Test
    fun theSameNoticeAndZoneAlwaysGiveTheSameTextAndTheZoneChangesOnlyTheTime() {
        val notice = sms()
        assertEquals(text(notice, utc), text(notice, ZoneId.of("UTC")))
        val tokyo = text(notice, ZoneId.of("Asia/Tokyo"))
        assertTrue(tokyo.contains("Time: 2026-01-01 19:30:00 +09:00"))
        assertEquals(text(notice, utc).lines().dropLast(1), tokyo.lines().dropLast(1))
    }

    @Test
    fun aCallNoticeShowsOnlyApprovedAndAvailableFields() {
        val fields = CallFields(
            kind = CallKind.MISSED,
            durationSeconds = 5,
            contactLabel = "Ann",
            simLabel = "SIM 1",
            number = "+442071838750",
            includedFields = setOf(CallField.CATEGORY, CallField.NUMBER),
        )
        val notice = SafeNotice(
            EventId("c1"), DeviceId("d"), "Test phone", Feature.CALL_SUMMARY, at, fields, PolicyVersions.CALL_NOTICE,
        )
        val result = text(notice)
        assertTrue(result.contains("Missed call"))
        assertTrue(result.contains("Number: +442071838750"))
        assertFalse(result.contains("Ann"))
        assertFalse(result.contains("Duration"))
        assertFalse(result.contains("SIM"))
    }

    @Test
    fun noMarkupCharactersAreAddedAndTheTextStaysWithinTheLimit() {
        val result = text(sms(SmsFields("A_b*c`d", null, false)))
        assertTrue(result.contains("Rule: A_b*c`d"))
        assertTrue(result.length in 1..3_500)
    }
}
