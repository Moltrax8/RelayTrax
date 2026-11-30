package com.moltrax.relaytrax.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.moltrax.relaytrax.data.db.DeliveryEntity
import com.moltrax.relaytrax.data.db.MIGRATIONS
import com.moltrax.relaytrax.data.db.RecipientApprovalEntity
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.data.db.SmsRuleEntity
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.InsertResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.TokenGeneration
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RelayPersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val persistence = TestPersistence(context)

    @After
    fun tearDown() {
        persistence.close()
    }

    @Test
    fun `schema version one is exported with foreign keys and unique indexes`() {
        assertTrue("P01 must not ship a migration yet", MIGRATIONS.isEmpty())

        val schema = File("schemas/com.moltrax.relaytrax.data.db.RelayDatabase/1.json")
        assertTrue("exported Room schema is missing", schema.isFile)
        val json = JSONObject(schema.readText())
        val database = json.getJSONObject("database")
        assertEquals(1, database.getInt("version"))

        val entities = database.getJSONArray("entities")
        val byName = (0 until entities.length()).associate { index ->
            val entity = entities.getJSONObject(index)
            entity.getString("tableName") to entity
        }
        assertTrue(byName.containsKey("sms_rules"))
        assertTrue(byName.containsKey("recipient_approvals"))
        assertTrue(byName.containsKey("deliveries"))

        val smsIndices = byName.getValue("sms_rules").getJSONArray("indices")
        assertTrue(
            (0 until smsIndices.length()).any { index ->
                val entry = smsIndices.getJSONObject(index)
                entry.getBoolean("unique") &&
                    entry.getJSONArray("columnNames").toString().contains("sender_key_hash")
            },
        )

        val recipientIndices = byName.getValue("recipient_approvals").getJSONArray("indices")
        assertTrue(
            (0 until recipientIndices.length()).any { index ->
                val entry = recipientIndices.getJSONObject(index)
                entry.getBoolean("unique") &&
                    entry.getJSONArray("columnNames").toString().contains("chat_id_hash")
            },
        )

        val deliveryForeignKeys = byName.getValue("deliveries").getJSONArray("foreignKeys")
        val referenced = (0 until deliveryForeignKeys.length()).map { index ->
            deliveryForeignKeys.getJSONObject(index).getString("table")
        }.toSet()
        assertTrue(referenced.containsAll(setOf("events", "recipient_approvals")))
    }

    @Test
    fun `unique sender and chat hashes reject duplicates at the database layer`() = runBlocking {
        val hash = persistence.hasher.hash("+15551234567")
        persistence.database.smsRuleDao().insert(ruleEntity("rule-1", hash))
        try {
            persistence.database.smsRuleDao().insert(ruleEntity("rule-2", hash))
            fail("duplicate sender hash and SIM scope must be rejected")
        } catch (expected: Exception) {
            assertTrue(expected.message.orEmpty().contains("UNIQUE", ignoreCase = true))
        }

        val chatHash = persistence.hasher.hash("987654321012")
        persistence.database.recipientApprovalDao().insert(recipientEntity("recipient-1", chatHash))
        try {
            persistence.database.recipientApprovalDao().insert(recipientEntity("recipient-2", chatHash))
            fail("duplicate chat hash must be rejected")
        } catch (expected: Exception) {
            assertTrue(expected.message.orEmpty().contains("UNIQUE", ignoreCase = true))
        }
    }

    @Test
    fun `delivery foreign keys reject an unknown event and unknown approval`() = runBlocking {
        val delivery = deliveryEntity(
            id = "delivery-1",
            eventId = "missing-event",
            approvalId = "missing-approval",
        )
        try {
            persistence.database.deliveryDao().insert(delivery)
            fail("foreign keys must reject an orphan delivery")
        } catch (expected: Exception) {
            assertTrue(expected.message.orEmpty().contains("FOREIGN KEY", ignoreCase = true))
        }
    }

    @Test
    fun `enqueueAll rolls back the whole fan out when one authority is stale`() = runBlocking {
        val consent = enableSmsConsent()
        val approval = approve(987654321012L, "Owner")
        val notice = persistence.smsNotice()

        val result = persistence.deliveries.enqueueAll(
            notice = notice,
            authorities = listOf(
                authority(approval.id, approval.generation, consent.generation),
                authority(
                    RecipientId("stale-recipient"),
                    approval.generation,
                    consent.generation,
                ),
            ),
            now = persistence.clock.now(),
        )

        val rejected = (result as Outcome.Success).value as FanoutResult.Rejected
        assertEquals(FailureKind.VALIDATION, rejected.failure.kind)
        assertNull(persistence.database.eventDao().findById(notice.eventId.value))
        assertEquals(0, persistence.database.deliveryDao().countOutstanding())
    }

    @Test
    fun `enqueueAll is idempotent and rejects a conflicting payload for the same event`() =
        runBlocking {
            val consent = enableSmsConsent()
            val approval = approve(987654321012L, "Owner")
            val authority = authority(approval.id, approval.generation, consent.generation)
            val notice = persistence.smsNotice()

            val first = persistence.deliveries.enqueueAll(
                notice,
                listOf(authority),
                persistence.clock.now(),
            ) as Outcome.Success
            val firstEnqueued = first.value as FanoutResult.Enqueued
            val firstId = firstEnqueued.perRecipient.getValue(approval.id)

            val second = persistence.deliveries.enqueueAll(
                notice,
                listOf(authority),
                persistence.clock.now(),
            ) as Outcome.Success
            val secondEnqueued = second.value as FanoutResult.Enqueued
            assertEquals(firstId, secondEnqueued.perRecipient.getValue(approval.id))
            assertEquals(1, persistence.database.deliveryDao().countOutstanding())

            val conflict = persistence.deliveries.enqueueAll(
                persistence.smsNotice(ruleLabel = "Different label"),
                listOf(authority),
                persistence.clock.now(),
            ) as Outcome.Success
            val rejected = conflict.value as FanoutResult.Rejected
            assertEquals(FailureKind.CONFLICT, rejected.failure.kind)
            assertEquals(1, persistence.database.deliveryDao().countOutstanding())
        }

    @Test
    fun `event insert is idempotent and a different payload is a conflict`() = runBlocking {
        val notice = persistence.smsNotice()
        assertEquals(
            InsertResult.Inserted,
            (persistence.events.insertIfAbsent(notice) as Outcome.Success).value,
        )
        assertEquals(
            InsertResult.AlreadyPresent,
            (persistence.events.insertIfAbsent(notice) as Outcome.Success).value,
        )
        val conflict = persistence.events.insertIfAbsent(
            persistence.smsNotice(ruleLabel = "Other"),
        )
        assertEquals(FailureKind.CONFLICT, (conflict as Outcome.Failure).failure.kind)
    }

    @Test
    fun `recipient re-approval reuses the row clears revocation and increments once`() =
        runBlocking {
            val first = persistence.recipients.upsertApproval(
                RecipientApprovalDraft(null, PrivateChatId(987654321012L), "Owner", "owner"),
            ) as Outcome.Success
            assertEquals(1, first.value.generation)
            assertEquals(ApprovalState.APPROVED, first.value.state)

            val revoked = persistence.recipients.revokeLocally(first.value.id) as Outcome.Success
            assertEquals(2, revoked.value.newGeneration)
            assertEquals(ApprovalState.REVOKED, persistence.recipients.list().single().state)

            val second = persistence.recipients.upsertApproval(
                RecipientApprovalDraft(null, PrivateChatId(987654321012L), "Owner", null),
            ) as Outcome.Success
            assertEquals(first.value.id, second.value.id)
            assertEquals(3, second.value.generation)
            assertEquals(ApprovalState.APPROVED, second.value.state)
            assertNull(second.value.revokedAt)
            assertEquals(1, persistence.recipients.list().size)
        }

    @Test
    fun `recipient upsert rejects a non-null id that does not match the identity`() = runBlocking {
        val first = persistence.recipients.upsertApproval(
            RecipientApprovalDraft(null, PrivateChatId(987654321012L), "Owner", null),
        ) as Outcome.Success
        val mismatch = persistence.recipients.upsertApproval(
            RecipientApprovalDraft(
                RecipientId("other-id"),
                PrivateChatId(987654321012L),
                "Owner",
                null,
            ),
        )
        assertEquals(FailureKind.VALIDATION, (mismatch as Outcome.Failure).failure.kind)
        assertEquals(1, persistence.recipients.list().size)
        assertEquals(first.value.generation, persistence.recipients.list().single().generation)
    }

    @Test
    fun `claim complete and stale lease recovery follow the lease contract`() = runBlocking {
        val consent = enableSmsConsent()
        val approval = approve(987654321012L, "Owner")
        val notice = persistence.smsNotice()
        val enqueued = persistence.deliveries.enqueueAll(
            notice,
            listOf(authority(approval.id, approval.generation, consent.generation)),
            persistence.clock.now(),
        ) as Outcome.Success
        val deliveryId = (enqueued.value as FanoutResult.Enqueued).perRecipient.getValue(approval.id)

        val claimed = persistence.deliveries.claimDue(
            now = persistence.clock.now(),
            leaseId = "lease-1",
            leaseDuration = Duration.ofSeconds(120),
            limit = 20,
        )
        assertEquals(1, claimed.size)
        assertEquals(DeliveryState.SENDING, claimed.single().state)

        val completed = persistence.deliveries.complete(
            deliveryId,
            "lease-1",
            com.moltrax.relaytrax.domain.SendOutcome.Sent("remote-1"),
        )
        assertTrue(completed is Outcome.Success)
        val sent = (persistence.deliveries.get(deliveryId) as Outcome.Success).value
        assertEquals(DeliveryState.SENT, sent.state)
        assertEquals("remote-1", sent.remoteMessageId)

        val second = persistence.deliveries.enqueueAll(
            persistence.smsNotice(eventId = "event-2"),
            listOf(authority(approval.id, approval.generation, consent.generation)),
            persistence.clock.now(),
        ) as Outcome.Success
        val secondId = (second.value as FanoutResult.Enqueued).perRecipient.getValue(approval.id)
        val claimedSecond = persistence.deliveries.claimDue(
            now = persistence.clock.now(),
            leaseId = "lease-2",
            leaseDuration = Duration.ofSeconds(30),
            limit = 20,
        )
        assertEquals(1, claimedSecond.size)

        val later = persistence.clock.now().plusSeconds(31)
        val recovered = persistence.deliveries.recoverStale(later) as Outcome.Success
        assertEquals(1, recovered.value)
        val ambiguous = (persistence.deliveries.get(secondId) as Outcome.Success).value
        assertEquals(DeliveryState.AMBIGUOUS, ambiguous.state)
        assertEquals(
            com.moltrax.relaytrax.domain.AmbiguityReason.LEASE_EXPIRED,
            ambiguous.ambiguity,
        )
    }

    @Test
    fun `encrypted fields never store plaintext sender chat or notice payload`() = runBlocking {
        val sender = "+15551234567"
        val chatId = 987654321012L
        val displayName = "Owner Display"
        val marker = "secret-sms-marker"

        val rule = persistence.smsRules.save(
            senderRule(RuleId("rule-1"), sender),
        )
        assertTrue(rule is Outcome.Success)
        val approval = persistence.recipients.upsertApproval(
            RecipientApprovalDraft(null, PrivateChatId(chatId), displayName, null),
        ) as Outcome.Success
        val consent = enableSmsConsent()
        val notice = persistence.smsNotice(ruleLabel = marker)
        persistence.deliveries.enqueueAll(
            notice,
            listOf(authority(approval.value.id, approval.value.generation, consent.generation)),
            persistence.clock.now(),
        )

        val forbidden = listOf(sender, chatId.toString(), displayName, marker)
        val raw = persistence.database.openHelper.readableDatabase
        for (table in listOf(
            "sms_rules",
            "recipient_approvals",
            "events",
            "deliveries",
            "consent",
        )) {
            raw.query("SELECT * FROM $table").use { cursor ->
                while (cursor.moveToNext()) {
                    for (index in 0 until cursor.columnCount) {
                        if (cursor.getType(index) == android.database.Cursor.FIELD_TYPE_STRING) {
                            val value = cursor.getString(index)
                            for (secret in forbidden) {
                                assertFalse(
                                    "$table column ${cursor.getColumnName(index)} leaked plaintext",
                                    value.contains(secret),
                                )
                            }
                        }
                    }
                }
            }
        }
        raw.query("SELECT name, sql FROM sqlite_master").use { cursor ->
            while (cursor.moveToNext()) {
                val sql = cursor.getString(1).orEmpty()
                for (secret in forbidden) {
                    assertFalse("schema leaked plaintext", sql.contains(secret))
                }
            }
        }
    }

    @Test
    fun `unknown newer schema fails closed without wiping local data`() = runBlocking {
        context.deleteDatabase(RelayDatabase.NAME)
        context.openOrCreateDatabase(RelayDatabase.NAME, Context.MODE_PRIVATE, null).use { raw ->
            raw.execSQL("CREATE TABLE sentinel (value TEXT NOT NULL)")
            raw.execSQL("INSERT INTO sentinel VALUES ('keep-me')")
            raw.version = 99
        }

        val factory = com.moltrax.relaytrax.data.db.DatabaseFactory(
            context,
            object : com.moltrax.relaytrax.domain.ports.DispatcherProvider {
                override val io: kotlinx.coroutines.CoroutineDispatcher =
                    kotlinx.coroutines.Dispatchers.IO
                override val default: kotlinx.coroutines.CoroutineDispatcher =
                    kotlinx.coroutines.Dispatchers.Default
                override val main: kotlinx.coroutines.CoroutineDispatcher =
                    kotlinx.coroutines.Dispatchers.IO
            },
        )
        val result = factory.open()
        assertTrue("an unknown schema must fail closed", result is Outcome.Failure)

        context.openOrCreateDatabase(RelayDatabase.NAME, Context.MODE_PRIVATE, null).use { raw ->
            assertEquals(99, raw.version)
            raw.rawQuery("SELECT value FROM sentinel", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("keep-me", cursor.getString(0))
            }
        }
        context.deleteDatabase(RelayDatabase.NAME)
        Unit
    }

    @Test
    fun `history and retention only see terminal rows`() = runBlocking {
        val consent = enableSmsConsent()
        val approval = approve(987654321012L, "Owner")
        val notice = persistence.smsNotice()
        persistence.deliveries.enqueueAll(
            notice,
            listOf(authority(approval.id, approval.generation, consent.generation)),
            persistence.clock.now(),
        )

        val page = persistence.history.page(
            com.moltrax.relaytrax.domain.HistoryFilter(null, null, null, null, null),
            null,
            50,
        )
        assertEquals(1, page.items.size)
        assertEquals("This device", page.items.single().deviceLabel)
        assertEquals("Owner", page.items.single().recipientLabel)
        assertFalse(page.items.single().canRetry)

        val before = persistence.clock.now().plusSeconds(60)
        assertEquals(0, (persistence.history.clearTerminal(before) as Outcome.Success).value)
        assertEquals(
            0,
            (persistence.retention.apply(emptyList()) as Outcome.Success).value.deliveriesDeleted,
        )
    }

    private suspend fun enableSmsConsent(): ConsentSnapshot =
        (persistence.consent.setLocalConsent(
            Feature.SMS_NOTICE,
            enabled = true,
            policyVersion = 1,
        ) as Outcome.Success).value

    private suspend fun approve(chatId: Long, name: String) =
        (persistence.recipients.upsertApproval(
            RecipientApprovalDraft(null, PrivateChatId(chatId), name, null),
        ) as Outcome.Success).value

    private fun authority(
        id: RecipientId,
        approvalGeneration: Long,
        consentGeneration: Long,
    ) = DeliveryAuthority(
        approvalId = id,
        approvalGeneration = approvalGeneration,
        consentGeneration = consentGeneration,
        tokenGeneration = TokenGeneration(1),
        policyVersion = 1,
    )

    private fun ruleEntity(id: String, hash: ByteArray) = SmsRuleEntity(
        id = id,
        senderKeyHash = hash,
        senderKeyCiphertext = byteArrayOf(1, 2, 3),
        senderKind = "E164",
        region = "US",
        label = "Family",
        enabled = true,
        simScope = "*",
        enabledAt = 1L,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun recipientEntity(id: String, hash: ByteArray) = RecipientApprovalEntity(
        id = id,
        chatIdHash = hash,
        identityCiphertext = byteArrayOf(1, 2, 3),
        state = "APPROVED",
        generation = 1,
        approvedAt = 1L,
        revokedAt = null,
        updatedAt = 1L,
    )

    private fun deliveryEntity(
        id: String,
        eventId: String,
        approvalId: String,
    ) = DeliveryEntity(
        id = id,
        eventId = eventId,
        approvalId = approvalId,
        approvalGeneration = 1,
        consentGeneration = 1,
        tokenGeneration = 1,
        policyVersion = 1,
        state = "PENDING",
        attempt = 0,
        manualRetryCount = 0,
        dueAt = 1L,
        expiresAt = 2L,
        leaseId = null,
        leaseUntil = null,
        ambiguity = null,
        safeError = null,
        remoteMessageId = null,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun senderRule(id: RuleId, canonical: String): SenderRule = SenderRule(
        id = id,
        key = SenderKey(SenderKeyKind.E164, canonical, "US"),
        label = "Family",
        enabled = true,
        simScope = "*",
        enabledAt = Instant.ofEpochMilli(1),
        createdAt = Instant.ofEpochMilli(1),
        updatedAt = Instant.ofEpochMilli(1),
    )
}
