package com.moltrax.relaytrax

import android.app.Application
import com.moltrax.relaytrax.di.AppContainer
import com.moltrax.relaytrax.lifecycle.PlatformWiring

/** Application entry point and composition root owner. */
class RelayTraxApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Receivers and the service can wake a fresh process; their hooks must exist before they run.
        PlatformWiring.install { container }
    }
}
