package com.moltrax.relaytrax.navigation

import com.moltrax.relaytrax.domain.GuardedArea

/**
 * Every destination in the app. Later phases attach their screens to the matching entry;
 * the lock matrix lives here so a new screen cannot skip it.
 */
enum class Route(val area: GuardedArea?) {
    ONBOARDING(null),
    DASHBOARD(null),
    DIAGNOSTICS(null),
    LOCK(null),
    HISTORY(GuardedArea.HISTORY),
    SETTINGS(GuardedArea.SETTINGS),
    SMS_RULES(GuardedArea.SETTINGS),
    CALL_SETTINGS(GuardedArea.SETTINGS),
    DESTINATIONS(GuardedArea.DESTINATIONS),
    UPDATES(GuardedArea.SETTINGS),
}

/**
 * Decides what is actually shown for a requested route.
 *
 * Every navigation request, including any future deep link, goes through [resolve].
 */
object RouteGuard {

    private val openBeforeOnboarding = setOf(Route.ONBOARDING, Route.DIAGNOSTICS, Route.LOCK)

    fun resolve(
        requested: Route,
        onboardingComplete: Boolean,
        canAccess: (GuardedArea) -> Boolean,
    ): Route {
        if (!onboardingComplete && requested !in openBeforeOnboarding) return Route.ONBOARDING
        val area = requested.area ?: return requested
        return if (canAccess(area)) requested else Route.LOCK
    }
}
