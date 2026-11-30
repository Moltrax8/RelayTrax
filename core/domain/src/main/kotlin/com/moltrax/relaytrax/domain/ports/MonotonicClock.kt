package com.moltrax.relaytrax.domain.ports

/** Monotonic elapsed-time source for leases and timeouts. */
interface MonotonicClock {
    fun elapsedMillis(): Long
}
