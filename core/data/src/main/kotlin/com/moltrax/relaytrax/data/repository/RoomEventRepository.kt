package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.EventEntity
import com.moltrax.relaytrax.data.db.NoticePayloadCodec
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.InsertResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.EventRepository
import com.moltrax.relaytrax.domain.ports.FieldCipher
import kotlinx.coroutines.CancellationException

class RoomEventRepository(
    private val database: RelayDatabase,
    private val cipher: FieldCipher,
    private val clock: Clock,
) : EventRepository {

    override suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult> {
        val plaintext = NoticePayloadCodec.encode(notice)
        val ciphertext = when (
            val encrypted = cipher.encrypt(
                plaintext,
                FieldAad(PAYLOAD_ALIAS, TABLE, notice.eventId.value),
            )
        ) {
            is Outcome.Failure -> return encrypted
            is Outcome.Success -> encrypted.value
        }

        return try {
            database.withTransaction {
                val existing = database.eventDao().findById(notice.eventId.value)
                if (existing != null) {
                    val decrypted = when (
                        val result = cipher.decrypt(
                            existing.payloadCiphertext,
                            FieldAad(PAYLOAD_ALIAS, TABLE, existing.id),
                        )
                    ) {
                        is Outcome.Failure -> return@withTransaction result
                        is Outcome.Success -> result.value
                    }
                    return@withTransaction if (decrypted.contentEquals(plaintext)) {
                        Outcome.Success(InsertResult.AlreadyPresent)
                    } else {
                        failure(
                            FailureKind.CONFLICT,
                            "Event identity already has a different payload",
                        )
                    }
                }

                database.eventDao().insert(
                    EventEntity(
                        id = notice.eventId.value,
                        feature = notice.feature.name,
                        deviceId = notice.deviceId.value,
                        occurredAt = notice.occurredAt.toEpochMilli(),
                        payloadCiphertext = ciphertext,
                        policyVersion = notice.policyVersion,
                        createdAt = clock.now().toEpochMilli(),
                    ),
                )
                Outcome.Success(InsertResult.Inserted)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            failure(FailureKind.STORAGE, "Event could not be stored")
        }
    }

    override suspend fun get(id: EventId): Outcome<SafeNotice> {
        val entity = database.eventDao().findById(id.value)
            ?: return failure(FailureKind.NOT_FOUND, "Event not found")
        val plaintext = when (
            val result = cipher.decrypt(
                entity.payloadCiphertext,
                FieldAad(PAYLOAD_ALIAS, TABLE, entity.id),
            )
        ) {
            is Outcome.Failure -> return result
            is Outcome.Success -> result.value
        }
        val notice = NoticePayloadCodec.decode(plaintext)
            ?: return failure(FailureKind.SECRET_CORRUPTED, "Event could not be read")
        return Outcome.Success(notice)
    }

    private companion object {
        const val PAYLOAD_ALIAS = "event.payload"
        const val TABLE = "events"
    }
}
