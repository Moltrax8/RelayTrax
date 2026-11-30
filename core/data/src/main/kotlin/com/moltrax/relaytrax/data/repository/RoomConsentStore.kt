package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore

class RoomConsentStore(
    private val database: RelayDatabase,
    private val clock: Clock,
    private val bus: AuthorityChangeBus,
) : ConsentStore {

    override suspend fun get(feature: Feature): ConsentSnapshot =
        database.consentDao().find(feature.name)?.toDomain() ?: disabled(feature)

    override suspend fun setLocalConsent(
        feature: Feature,
        enabled: Boolean,
        policyVersion: Int,
    ): Outcome<ConsentSnapshot> {
        if (policyVersion < Limits.MIN_CONSENT_POLICY_VERSION) {
            return failure(FailureKind.VALIDATION, "A policy version is required")
        }

        var change: AuthorityChange.ConsentChanged? = null
        val result = database.withTransaction {
            val current = database.consentDao().find(feature.name)?.toDomain() ?: disabled(feature)
            val material = current.enabled != enabled ||
                (enabled && current.policyVersion != policyVersion)
            if (!material) {
                return@withTransaction Outcome.Success(current)
            }
            val now = clock.now()
            val next = ConsentSnapshot(
                feature = feature,
                enabled = enabled,
                generation = current.generation + 1,
                grantedAt = if (enabled) now else null,
                policyVersion = policyVersion,
            )
            database.consentDao().upsert(next.toEntity(now))
            change = AuthorityChange.ConsentChanged(feature, next.generation)
            Outcome.Success(next)
        }

        change?.let(bus::emit)
        return result
    }

    private fun disabled(feature: Feature): ConsentSnapshot = ConsentSnapshot(
        feature = feature,
        enabled = false,
        generation = 0,
        grantedAt = null,
        policyVersion = 0,
    )
}
