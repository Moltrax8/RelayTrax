package com.moltrax.relaytrax.domain.ports

import java.time.Instant

/** Wall-clock source. Production uses the system clock; tests inject a fixed clock. */
interface Clock {
    fun now(): Instant
}
