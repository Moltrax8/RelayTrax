package com.moltrax.relaytrax.domain

/**
 * Non-sensitive device description used by diagnostics.
 *
 * Never carries a serial number, IMEI, Android ID, advertising ID or invented root status.
 */
data class DeviceInfo(
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val osBuild: String,
    val miuiLabel: String?,
)
