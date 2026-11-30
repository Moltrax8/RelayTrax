package com.moltrax.relaytrax.data

import android.content.Context
import androidx.room.Room
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.data.repository.RoomConsentStore
import com.moltrax.relaytrax.data.repository.RoomDeliveryRepository
import com.moltrax.relaytrax.data.repository.RoomEventRepository
import com.moltrax.relaytrax.data.repository.RoomHistoryStore
import com.moltrax.relaytrax.data.repository.RoomRecipientStore
import com.moltrax.relaytrax.data.repository.RoomRetentionStore
import com.moltrax.relaytrax.data.repository.RoomSmsRuleStore
import com.moltrax.relaytrax.data.repository.RoomUpdateHistoryStore
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import com.moltrax.relaytrax.domain.testing.TestAuthorityChangeBus
import com.moltrax.relaytrax.domain.testing.TestFieldCipher
import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import java.time.Instant

class TestPersistence(context: Context) {
    val clock = FixedClock()
    val ids = SequenceIdFactory("id")
    val cipher = TestFieldCipher()
    val hasher = TestKeyedHasher()
    val bus = TestAuthorityChangeBus()
    val database: RelayDatabase = Room.inMemoryDatabaseBuilder(
        context,
        RelayDatabase::class.java,
    ).allowMainThreadQueries().build()

    val events = RoomEventRepository(database, cipher, clock)
    val consent = RoomConsentStore(database, clock, bus)
    val recipients = RoomRecipientStore(database, cipher, hasher, ids, clock, bus)
    val smsRules = RoomSmsRuleStore(database, cipher, hasher, clock)
    val deliveries = RoomDeliveryRepository(database, events, ids, clock)
    val history = RoomHistoryStore(database, cipher, clock)
    val updateHistory = RoomUpdateHistoryStore(database, ids)
    val retention = RoomRetentionStore(database, clock)

    fun smsNotice(
        eventId: String = "event-1",
        ruleLabel: String = "Family",
        occurredAt: Instant = clock.now(),
    ): SafeNotice = SafeNotice(
        eventId = EventId(eventId),
        deviceId = DeviceId("device-1"),
        deviceLabel = "This device",
        feature = Feature.SMS_NOTICE,
        occurredAt = occurredAt,
        approvedFields = SmsFields(ruleLabel, null, false),
        policyVersion = PolicyVersions.SMS_NOTICE,
    )

    fun close() {
        database.close()
    }
}

internal val DEFAULT_CALL_FIELDS = setOf(CallField.CATEGORY, CallField.DURATION)
