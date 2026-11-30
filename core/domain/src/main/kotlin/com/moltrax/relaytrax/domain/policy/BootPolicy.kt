package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Settings

enum class BootBlockReason {
    PREFERENCE_OFF,
    NO_PRIOR_INTENT,
    NOT_READY,
    ONBOARDING_INCOMPLETE,

    /** Newer Android versions do not let a reboot start a data-sync foreground service. */
    PLATFORM_RESTRICTED,
}

sealed interface BootDecision {
    data object Start : BootDecision
    data class StayInactive(val reasons: Set<BootBlockReason>) : BootDecision {
        init {
            require(reasons.isNotEmpty()) { "staying inactive needs at least one reason" }
        }
    }
}

/**
 * Whether monitoring may resume after a reboot. Off by default: it starts only when the user
 * turned the preference on, monitoring was active before, setup is complete and every readiness
 * prerequisite still holds. Otherwise it stays inactive and says why.
 */
object BootPolicy {

    fun evaluate(
        settings: Settings,
        priorIntent: MonitoringIntent,
        readiness: Readiness,
        platformAllowsBootStart: Boolean = true,
    ): BootDecision {
        val reasons = linkedSetOf<BootBlockReason>()
        if (!settings.autostart) reasons += BootBlockReason.PREFERENCE_OFF
        if (priorIntent != MonitoringIntent.ACTIVE) reasons += BootBlockReason.NO_PRIOR_INTENT
        if (settings.onboardingCompletedAt == null) reasons += BootBlockReason.ONBOARDING_INCOMPLETE
        if (readiness !is Readiness.Ready) reasons += BootBlockReason.NOT_READY
        if (!platformAllowsBootStart) reasons += BootBlockReason.PLATFORM_RESTRICTED
        return if (reasons.isEmpty()) BootDecision.Start else BootDecision.StayInactive(reasons)
    }
}
