package com.moltrax.relaytrax.domain.ports

import kotlinx.coroutines.CoroutineDispatcher

/** Injectable dispatchers. Production supplies Android dispatchers; tests supply fakes. */
interface DispatcherProvider {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}
