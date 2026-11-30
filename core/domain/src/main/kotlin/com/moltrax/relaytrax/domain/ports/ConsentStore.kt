package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome

/**
 * Local feature consent.
 *
 * The default is disabled with generation 0 and policy version 0. Every material local
 * change is transactional and emits [com.moltrax.relaytrax.domain.AuthorityChange.ConsentChanged].
 */
interface ConsentStore {
    suspend fun get(feature: Feature): ConsentSnapshot
    suspend fun setLocalConsent(
        feature: Feature,
        enabled: Boolean,
        policyVersion: Int,
    ): Outcome<ConsentSnapshot>
}
