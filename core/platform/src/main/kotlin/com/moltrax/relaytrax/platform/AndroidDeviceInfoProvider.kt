package com.moltrax.relaytrax.platform

import com.moltrax.relaytrax.domain.DeviceInfo
import com.moltrax.relaytrax.domain.ports.DeviceInfoProvider

/**
 * Public `Build` fields only.
 *
 * The MIUI label is derived from documented build text. When the vendor does not expose a
 * `MIUI <version>` token in `Build.DISPLAY` or `Build.VERSION.INCREMENTAL`, the label is
 * `null`; the app never falls back to hidden system properties.
 */
class AndroidDeviceInfoProvider : DeviceInfoProvider {

    override fun read(): DeviceInfo = DeviceInfo(
        apiLevel = android.os.Build.VERSION.SDK_INT,
        manufacturer = android.os.Build.MANUFACTURER.safeValue(),
        model = android.os.Build.MODEL.safeValue(),
        osBuild = android.os.Build.DISPLAY.safeValue(),
        miuiLabel = MiuiLabel.fromBuildStrings(
            android.os.Build.DISPLAY,
            android.os.Build.VERSION.INCREMENTAL,
        ),
    )

    private fun String?.safeValue(): String =
        this?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN_VALUE

    private companion object {
        const val UNKNOWN_VALUE = "unknown"
    }
}
