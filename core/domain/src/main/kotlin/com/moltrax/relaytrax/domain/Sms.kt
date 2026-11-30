package com.moltrax.relaytrax.domain

import java.time.Instant

enum class SenderKeyKind { E164, SHORT_CODE, ALPHANUMERIC }

enum class SenderKindHint { AUTO, PHONE, SHORT_CODE }

data class SenderInput(
    val raw: String,
    val kindHint: SenderKindHint = SenderKindHint.AUTO,
) {
    init {
        Validation.requireBounded(raw, 1, 64, "sender")
    }
}

data class SenderKey(
    val kind: SenderKeyKind,
    val canonical: String,
    val region: String?,
) {
    init {
        when (kind) {
            SenderKeyKind.E164 -> {
                require(Regex("^\\+[1-9][0-9]{6,14}$").matches(canonical)) {
                    "E.164 sender must start with + and contain 7..15 digits"
                }
                region?.let { require(Validation.isIsoRegion(it)) { "region must be ISO 3166-1 alpha-2" } }
            }
            SenderKeyKind.SHORT_CODE -> {
                require(Regex("^[0-9]{3,8}$").matches(canonical)) {
                    "short code must contain 3..8 digits"
                }
                require(region == null) { "a short code has no region" }
            }
            SenderKeyKind.ALPHANUMERIC -> {
                Validation.requireBounded(canonical, 1, 32, "alphanumeric sender")
                require(region == null) { "an alphanumeric sender has no region" }
            }
        }
    }
}

data class SenderRule(
    val id: RuleId,
    val key: SenderKey,
    val label: String,
    val enabled: Boolean,
    val simScope: String,
    val enabledAt: Instant?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        Validation.requireBounded(label, 1, 64, "rule label")
        require(Validation.isSimScope(simScope)) {
            "SIM scope must be * or a subscription id"
        }
        if (enabled) {
            require(enabledAt != null) { "an enabled rule requires enabledAt" }
        }
    }
}

data class SenderRuleDraft(
    val id: RuleId?,
    val sender: SenderInput,
    val label: String,
    val simScope: String,
    val enabled: Boolean,
) {
    init {
        Validation.requireBounded(label, 1, 64, "rule label")
        require(Validation.isSimScope(simScope)) {
            "SIM scope must be * or a subscription id"
        }
    }
}
