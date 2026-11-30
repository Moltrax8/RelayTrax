package com.moltrax.relaytrax.data.db

import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SmsFields
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant

/**
 * Deterministic binary encoding of a [SafeNotice].
 *
 * Determinism matters: a duplicate event identity is compared by decoding the stored
 * payload and comparing plaintext bytes. The encoding is versioned and length-bounded.
 */
object NoticePayloadCodec {
    private const val VERSION: Byte = 1
    private const val SMS: Byte = 1
    private const val CALL: Byte = 2

    fun encode(notice: SafeNotice): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeByte(VERSION.toInt())
            output.writeString(notice.eventId.value)
            output.writeString(notice.deviceId.value)
            output.writeString(notice.deviceLabel)
            output.writeString(notice.feature.name)
            output.writeLong(notice.occurredAt.toEpochMilli())
            output.writeInt(notice.policyVersion)
            when (val fields = notice.approvedFields) {
                is SmsFields -> {
                    output.writeByte(SMS.toInt())
                    output.writeString(fields.ruleLabel)
                    output.writeNullableString(fields.simLabel)
                    output.writeBoolean(fields.simIncluded)
                }
                is CallFields -> {
                    output.writeByte(CALL.toInt())
                    output.writeString(fields.kind.name)
                    output.writeNullableLong(fields.durationSeconds)
                    output.writeNullableString(fields.contactLabel)
                    output.writeNullableString(fields.simLabel)
                    output.writeNullableString(fields.number)
                    val ordered = fields.includedFields.map { it.name }.sorted()
                    output.writeInt(ordered.size)
                    ordered.forEach { output.writeString(it) }
                }
            }
        }
        return bytes.toByteArray()
    }

    /** Returns null for a malformed payload; callers map that to a typed corruption failure. */
    fun decode(bytes: ByteArray): SafeNotice? = runCatching {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readByte() == VERSION) { "unsupported payload version" }
            val eventId = EventId(input.readString())
            val deviceId = DeviceId(input.readString())
            val deviceLabel = input.readString()
            val feature = Feature.valueOf(input.readString())
            val occurredAt = Instant.ofEpochMilli(input.readLong())
            val policyVersion = input.readInt()
            val fields = when (val type = input.readByte()) {
                SMS -> SmsFields(
                    ruleLabel = input.readString(),
                    simLabel = input.readNullableString(),
                    simIncluded = input.readBoolean(),
                )
                CALL -> {
                    val kind = CallKind.valueOf(input.readString())
                    val duration = input.readNullableLong()
                    val contact = input.readNullableString()
                    val sim = input.readNullableString()
                    val number = input.readNullableString()
                    val count = input.readInt()
                    require(count in 0..CallField.entries.size) { "invalid field count" }
                    val included = buildSet {
                        repeat(count) { add(CallField.valueOf(input.readString())) }
                    }
                    CallFields(
                        kind = kind,
                        durationSeconds = duration,
                        contactLabel = contact,
                        simLabel = sim,
                        number = number,
                        includedFields = included,
                    )
                }
                else -> error("unknown notice type")
            }
            require(input.available() == 0) { "trailing payload bytes" }
            SafeNotice(
                eventId = eventId,
                deviceId = deviceId,
                deviceLabel = deviceLabel,
                feature = feature,
                occurredAt = occurredAt,
                approvedFields = fields,
                policyVersion = policyVersion,
            )
        }
    }.getOrNull()

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        value?.let { writeString(it) }
    }

    private fun DataOutputStream.writeNullableLong(value: Long?) {
        writeBoolean(value != null)
        value?.let(::writeLong)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        require(size in 0..MAX_FIELD_BYTES) { "invalid text length" }
        val encoded = ByteArray(size)
        readFully(encoded)
        return String(encoded, Charsets.UTF_8)
    }

    private fun DataInputStream.readNullableString(): String? =
        if (readBoolean()) readString() else null

    private fun DataInputStream.readNullableLong(): Long? =
        if (readBoolean()) readLong() else null

    private const val MAX_FIELD_BYTES = 4_096
}

/** Versioned encoding of the recipient identity stored in one encrypted field. */
object RecipientIdentityCodec {
    private const val VERSION: Byte = 1

    data class Identity(
        val privateChatId: PrivateChatId,
        val displayName: String,
        val username: String?,
    )

    fun encode(identity: Identity): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeByte(VERSION.toInt())
            output.writeLong(identity.privateChatId.value)
            output.writeString(identity.displayName)
            output.writeNullableString(identity.username)
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): Identity? = runCatching {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readByte() == VERSION) { "unsupported identity version" }
            val chatId = PrivateChatId(input.readLong())
            val displayName = input.readString()
            val username = input.readNullableString()
            require(input.available() == 0) { "trailing identity bytes" }
            Identity(chatId, displayName, username)
        }
    }.getOrNull()

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        value?.let { writeString(it) }
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        require(size in 0..4_096) { "invalid identity text length" }
        val encoded = ByteArray(size)
        readFully(encoded)
        return String(encoded, Charsets.UTF_8)
    }

    private fun DataInputStream.readNullableString(): String? =
        if (readBoolean()) readString() else null
}

/** Versioned encoding of a sender key stored in one encrypted field. */
object SenderKeyCodec {
    private const val VERSION: Byte = 1

    data class SenderIdentity(
        val kind: String,
        val canonical: String,
        val region: String?,
    )

    fun encode(identity: SenderIdentity): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeByte(VERSION.toInt())
            output.writeString(identity.kind)
            output.writeString(identity.canonical)
            output.writeNullableString(identity.region)
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): SenderIdentity? = runCatching {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readByte() == VERSION) { "unsupported sender version" }
            val kind = input.readString()
            val canonical = input.readString()
            val region = input.readNullableString()
            require(input.available() == 0) { "trailing sender bytes" }
            SenderIdentity(kind, canonical, region)
        }
    }.getOrNull()

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        value?.let { writeString(it) }
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        require(size in 0..4_096) { "invalid sender text length" }
        val encoded = ByteArray(size)
        readFully(encoded)
        return String(encoded, Charsets.UTF_8)
    }

    private fun DataInputStream.readNullableString(): String? =
        if (readBoolean()) readString() else null
}
