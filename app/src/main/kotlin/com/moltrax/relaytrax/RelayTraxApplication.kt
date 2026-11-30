package com.moltrax.relaytrax

import android.app.Application
import com.moltrax.relaytrax.di.AppContainer

/** Application entry point and composition root owner. */
class RelayTraxApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
