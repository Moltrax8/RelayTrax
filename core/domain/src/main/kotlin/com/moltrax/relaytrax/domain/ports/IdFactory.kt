package com.moltrax.relaytrax.domain.ports

/** Opaque identifier source. Callers never derive identity from device identifiers. */
interface IdFactory {
    fun next(): String
}
