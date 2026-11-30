package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.data.db.SenderKeyCodec
import com.moltrax.relaytrax.data.db.SmsRuleEntity
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.KeyUnavailableException
import com.moltrax.relaytrax.domain.ports.KeyedHasher
import com.moltrax.relaytrax.domain.ports.SmsRuleStore
import kotlinx.coroutines.CancellationException

class RoomSmsRuleStore(
    private val database: RelayDatabase,
    private val cipher: FieldCipher,
    private val hasher: KeyedHasher,
    private val clock: Clock,
) : SmsRuleStore {

    override suspend fun list(): List<SenderRule> =
        database.smsRuleDao().list().mapNotNull(::decrypt)

    override suspend fun save(rule: SenderRule): Outcome<RuleId> {
        val hash = try {
            hasher.hash(rule.key.canonical)
        } catch (error: KeyUnavailableException) {
            return failure(FailureKind.SECRET_UNAVAILABLE, "Lookup key is unavailable")
        }
        val identity = SenderKeyCodec.SenderIdentity(
            kind = rule.key.kind.name,
            canonical = rule.key.canonical,
            region = rule.key.region,
        )
        val ciphertext = when (
            val encrypted = cipher.encrypt(
                SenderKeyCodec.encode(identity),
                FieldAad(SENDER_ALIAS, TABLE, rule.id.value),
            )
        ) {
            is Outcome.Failure -> return encrypted
            is Outcome.Success -> encrypted.value
        }

        return try {
            database.withTransaction {
                val existing = database.smsRuleDao().findById(rule.id.value)
                val conflicting = database.smsRuleDao().findByHashAndScope(hash, rule.simScope)
                if (conflicting != null && conflicting.id != rule.id.value) {
                    return@withTransaction failure(
                        FailureKind.CONFLICT,
                        "A rule already exists for this sender and SIM scope",
                    )
                }
                if (existing == null && database.smsRuleDao().count() >= Limits.MAX_SMS_RULES) {
                    return@withTransaction failure(
                        FailureKind.VALIDATION,
                        "SMS rule limit reached",
                    )
                }
                val entity = SmsRuleEntity(
                    id = rule.id.value,
                    senderKeyHash = hash,
                    senderKeyCiphertext = ciphertext,
                    senderKind = rule.key.kind.name,
                    region = rule.key.region,
                    label = rule.label,
                    enabled = rule.enabled,
                    simScope = rule.simScope,
                    enabledAt = rule.enabledAt?.toEpochMilli(),
                    createdAt = existing?.createdAt ?: rule.createdAt.toEpochMilli(),
                    updatedAt = rule.updatedAt.toEpochMilli(),
                )
                if (existing == null) {
                    database.smsRuleDao().insert(entity)
                } else if (database.smsRuleDao().update(entity) == 0) {
                    return@withTransaction failure(
                        FailureKind.CONFLICT,
                        "Rule changed concurrently",
                    )
                }
                Outcome.Success(rule.id)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            failure(FailureKind.STORAGE, "SMS rule could not be saved")
        }
    }

    override suspend fun setEnabled(id: RuleId, enabled: Boolean): Outcome<Unit> = try {
        database.withTransaction {
            val existing = database.smsRuleDao().findById(id.value)
                ?: return@withTransaction failure(FailureKind.NOT_FOUND, "SMS rule not found")
            if (existing.enabled == enabled) {
                return@withTransaction Outcome.Success(Unit)
            }
            val now = clock.now()
            val changed = database.smsRuleDao().setEnabled(
                id = id.value,
                enabled = enabled,
                enabledAt = if (enabled) now.toEpochMilli() else null,
                updatedAt = now.toEpochMilli(),
            )
            if (changed == 0) {
                failure(FailureKind.CONFLICT, "Rule changed concurrently")
            } else {
                Outcome.Success(Unit)
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "SMS rule could not be updated")
    }

    override suspend fun delete(id: RuleId): Outcome<Unit> = try {
        if (database.smsRuleDao().delete(id.value) == 0) {
            failure(FailureKind.NOT_FOUND, "SMS rule not found")
        } else {
            Outcome.Success(Unit)
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "SMS rule could not be deleted")
    }

    private fun decrypt(entity: SmsRuleEntity): SenderRule? {
        val decrypted = cipher.decrypt(
            entity.senderKeyCiphertext,
            FieldAad(SENDER_ALIAS, TABLE, entity.id),
        )
        val identity = (decrypted as? Outcome.Success)?.value?.let(SenderKeyCodec::decode)
            ?: return null
        return runCatching { entity.toDomain(identity) }.getOrNull()
    }

    private companion object {
        const val SENDER_ALIAS = "sms_rule.sender"
        const val TABLE = "sms_rules"
    }
}
