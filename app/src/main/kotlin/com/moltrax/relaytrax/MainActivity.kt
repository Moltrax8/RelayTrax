package com.moltrax.relaytrax

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.moltrax.relaytrax.diagnostics.FeasibilityNotifications
import com.moltrax.relaytrax.diagnostics.FeasibilityRoute
import com.moltrax.relaytrax.ui.theme.RelayTraxTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FeasibilityNotifications.ensureChannel(this)
        enableEdgeToEdge()
        setContent {
            RelayTraxTheme {
                FeasibilityRoute()
            }
        }
    }
}
