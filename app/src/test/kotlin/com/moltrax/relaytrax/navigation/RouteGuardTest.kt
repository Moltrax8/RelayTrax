package com.moltrax.relaytrax.navigation

import com.moltrax.relaytrax.domain.GuardedArea
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGuardTest {

    private val guarded = Route.entries.filter { it.area != null }
    private val unguardedAfterSetup = listOf(Route.ONBOARDING, Route.DASHBOARD, Route.DIAGNOSTICS, Route.LOCK)

    private fun resolve(route: Route, complete: Boolean, unlocked: Boolean) =
        RouteGuard.resolve(route, complete, canAccess = { unlocked })

    @Test
    fun matrixCoversEveryRouteAndGuardsExactlyTheSpecifiedOnes() {
        assertEquals(
            setOf(
                Route.HISTORY, Route.SETTINGS, Route.SMS_RULES,
                Route.CALL_SETTINGS, Route.DESTINATIONS, Route.UPDATES,
            ),
            guarded.toSet(),
        )
        assertEquals(GuardedArea.HISTORY, Route.HISTORY.area)
        assertEquals(GuardedArea.DESTINATIONS, Route.DESTINATIONS.area)
        assertEquals(GuardedArea.SETTINGS, Route.UPDATES.area)
        assertEquals(Route.entries.toSet(), (guarded + unguardedAfterSetup).toSet())
    }

    @Test
    fun lockedAppSendsEveryGuardedRouteToTheLockScreen() {
        guarded.forEach { assertEquals(it.name, Route.LOCK, resolve(it, complete = true, unlocked = false)) }
    }

    @Test
    fun unlockedAppOpensEveryGuardedRoute() {
        guarded.forEach { assertEquals(it, resolve(it, complete = true, unlocked = true)) }
    }

    @Test
    fun unguardedRoutesStayOpenWhileLocked() {
        unguardedAfterSetup.forEach {
            assertEquals(it.name, it, resolve(it, complete = true, unlocked = false))
        }
    }

    @Test
    fun beforeOnboardingEverythingElseRedirectsToOnboarding() {
        (guarded + Route.DASHBOARD).forEach {
            assertEquals(it.name, Route.ONBOARDING, resolve(it, complete = false, unlocked = true))
        }
        listOf(Route.ONBOARDING, Route.DIAGNOSTICS, Route.LOCK).forEach {
            assertEquals(it, resolve(it, complete = false, unlocked = false))
        }
    }

    @Test
    fun guardAsksTheLockAboutTheRoutesOwnArea() {
        val asked = mutableListOf<GuardedArea>()
        RouteGuard.resolve(Route.HISTORY, true) { asked += it; true }
        RouteGuard.resolve(Route.DESTINATIONS, true) { asked += it; true }
        assertEquals(listOf(GuardedArea.HISTORY, GuardedArea.DESTINATIONS), asked)
    }

    @Test
    fun theManifestExposesNoDeepLinks() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertFalse("no VIEW deep links", manifest.contains("android.intent.action.VIEW"))
        assertFalse("no BROWSABLE links", manifest.contains("android.intent.category.BROWSABLE"))
        assertTrue(manifest.contains("android.intent.category.LAUNCHER"))
    }
}
