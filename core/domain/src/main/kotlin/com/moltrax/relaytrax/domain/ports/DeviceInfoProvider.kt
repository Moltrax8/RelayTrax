package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.DeviceInfo

/**
 * Reads a non-sensitive device description.
 *
 * Implementations must not read serial numbers, IMEI, Android ID, advertising ID, hidden
 * system properties or root status.
 */
interface DeviceInfoProvider {
    fun read(): DeviceInfo
}
