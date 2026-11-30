package com.moltrax.relaytrax.domain

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainPurityTest {

    @Test
    fun `domain sources do not import Android Room HTTP or Compose types`() {
        val root = File("src/main/kotlin")
        assertTrue("domain sources are missing", root.isDirectory)
        val forbidden = listOf(
            "import android.",
            "import androidx.",
            "import okhttp3.",
            "import kotlinx.serialization.",
            "import retrofit2.",
        )
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines()
                    .filter { line -> forbidden.any { line.trimStart().startsWith(it) } }
                    .map { "${file.name}: $it" }
            }
            .toList()

        assertFalse("domain must stay platform-free: $offenders", offenders.isNotEmpty())
    }

    @Test
    fun `repository and security ports keep the documented signatures`() {
        val ports = File("src/main/kotlin/com/moltrax/relaytrax/domain/ports")
        val expected = mapOf(
            "SettingsStore.kt" to listOf(
                "fun observe(): Flow<Settings>",
                "suspend fun get(): Settings",
                "suspend fun update(transform: (Settings) -> Outcome<Settings>): Outcome<Settings>",
            ),
            "ConsentStore.kt" to listOf(
                "suspend fun get(feature: Feature): ConsentSnapshot",
                "suspend fun setLocalConsent(",
            ),
            "RecipientStore.kt" to listOf(
                "suspend fun list(): List<RecipientApproval>",
                "suspend fun upsertApproval(draft: RecipientApprovalDraft): Outcome<RecipientApproval>",
                "suspend fun revokeLocally(id: RecipientId): Outcome<AuthorityChange.ApprovalRevoked>",
            ),
            "SmsRuleStore.kt" to listOf(
                "suspend fun list(): List<SenderRule>",
                "suspend fun save(rule: SenderRule): Outcome<RuleId>",
                "suspend fun setEnabled(id: RuleId, enabled: Boolean): Outcome<Unit>",
                "suspend fun delete(id: RuleId): Outcome<Unit>",
            ),
            "EventRepository.kt" to listOf(
                "suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult>",
            ),
            "DeliveryRepository.kt" to listOf(
                "suspend fun enqueueAll(",
                "suspend fun get(id: DeliveryId): Outcome<DeliveryRecord>",
                "suspend fun claimDue(",
                "suspend fun recoverStale(now: Instant): Outcome<Int>",
                "suspend fun cancelInvalidated(change: AuthorityChange, now: Instant): Outcome<Int>",
                "suspend fun countOutstanding(): Int",
                "suspend fun save(record: DeliveryRecord, expectedUpdatedAt: Instant): Outcome<Unit>",
                "suspend fun complete(id: DeliveryId, leaseId: String, outcome: SendOutcome): Outcome<Unit>",
            ),
            "HistoryStore.kt" to listOf(
                "suspend fun page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem>",
                "fun observeStats(): Flow<LocalStats>",
                "suspend fun clearTerminal(before: Instant): Outcome<Int>",
            ),
            "UpdateHistoryStore.kt" to listOf(
                "suspend fun record(item: UpdateHistoryItem): Outcome<Unit>",
                "suspend fun recent(limit: Int): List<UpdateHistoryItem>",
            ),
            "RetentionStore.kt" to listOf(
                "suspend fun nextBatch(",
                "suspend fun apply(decisions: List<RetentionDecisionEntry>): Outcome<RetentionReport>",
            ),
            "SecretVault.kt" to listOf(
                "suspend fun put(alias: String, secret: Secret): Outcome<Unit>",
                "suspend fun read(alias: String): Outcome<SecretHandle>",
                "suspend fun remove(alias: String): Outcome<Unit>",
            ),
            "FieldCipher.kt" to listOf(
                "fun encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray>",
                "fun decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray>",
            ),
            "KeyedHasher.kt" to listOf("fun hash(value: String): ByteArray"),
            "AuthorityChangeBus.kt" to listOf(
                "fun emit(change: AuthorityChange)",
                "fun observe(): Flow<AuthorityChange>",
            ),
            "MonotonicClock.kt" to listOf("fun elapsedMillis(): Long"),
            "DispatcherProvider.kt" to listOf(
                "val io: CoroutineDispatcher",
                "val default: CoroutineDispatcher",
                "val main: CoroutineDispatcher",
            ),
            "LocalResetUseCase.kt" to listOf("suspend fun resetAll(): Outcome<Unit>"),
        )

        for ((file, signatures) in expected) {
            val text = File(ports, file).readText()
            for (signature in signatures) {
                assertTrue("$file is missing '$signature'", text.contains(signature))
            }
        }
    }
}
