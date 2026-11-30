package com.moltrax.relaytrax.domain

/**
 * Opaque local identities.
 *
 * None of these values may be derived from a SIM, IMEI, serial number, Android ID or
 * advertising ID. [PrivateChatId] deliberately redacts itself so an accidental log line
 * cannot expose a destination.
 */
@JvmInline
value class DeviceId(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 64) {
            "device id must contain 1..64 characters"
        }
    }

    companion object {
        /** Random install-local identity. Never derived from hardware identifiers. */
        fun create(ids: com.moltrax.relaytrax.domain.ports.IdFactory): DeviceId =
            DeviceId(ids.next())
    }
}

@JvmInline
value class RuleId(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 64) {
            "rule id must contain 1..64 characters"
        }
    }
}

@JvmInline
value class RecipientId(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 64) {
            "recipient id must contain 1..64 characters"
        }
    }
}

@JvmInline
value class EventId(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 128) {
            "event id must contain 1..128 characters"
        }
    }
}

@JvmInline
value class DeliveryId(val value: String) {
    init {
        require(value.isNotBlank() && value.length <= 64) {
            "delivery id must contain 1..64 characters"
        }
    }
}

/** Token generation 0 means no token exists. */
@JvmInline
value class TokenGeneration(val value: Long) {
    init {
        require(value >= 0) { "token generation must not be negative" }
    }
}

@JvmInline
value class PrivateChatId(val value: Long) {
    override fun toString(): String = "PrivateChatId(redacted)"
}
