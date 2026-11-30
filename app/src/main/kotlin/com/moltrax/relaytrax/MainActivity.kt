package com.moltrax.relaytrax

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.diagnostics.FeasibilityNotifications
import com.moltrax.relaytrax.domain.ThemeMode
import com.moltrax.relaytrax.startup.StartupRoute
import com.moltrax.relaytrax.ui.RelayTraxTheme
import kotlinx.coroutines.flow.map

/** A FragmentActivity so the platform credential prompt has a host. */
class MainActivity : FragmentActivity() {

    private val container get() = (application as RelayTraxApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FeasibilityNotifications.ensureChannel(this)
        enableEdgeToEdge()
        container.lockVerifier.attach(this)
        val themeFlow = container.settingsStore.observe().map { it.theme }
        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            RelayTraxTheme(theme) {
                StartupRoute(container)
            }
        }
    }

    override fun onDestroy() {
        container.lockVerifier.detach(this)
        super.onDestroy()
    }
}
