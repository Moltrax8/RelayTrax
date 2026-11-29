package com.moltrax.relaytrax

import com.moltrax.relaytrax.domain.ports.Clock
import java.time.Instant

/** Production wall clock. Tests inject their own [Clock]. */
object SystemClock : Clock {
    override fun now(): Instant = Instant.now()
}
