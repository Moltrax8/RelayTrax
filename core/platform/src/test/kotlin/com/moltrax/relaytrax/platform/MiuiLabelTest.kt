package com.moltrax.relaytrax.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiuiLabelTest {

    @Test
    fun `reads plain miui label`() {
        assertEquals("MIUI 12.0.3", MiuiLabel.fromBuildStrings("MIUI 12.0.3"))
    }

    @Test
    fun `reads miui label with v prefix and build suffix`() {
        assertEquals("MIUI 12.0.3.0", MiuiLabel.fromBuildStrings("MIUI V12.0.3.0.QJWMIXM"))
    }

    @Test
    fun `reads lower case and dash separator`() {
        assertEquals("MIUI 12.5", MiuiLabel.fromBuildStrings("miui-12.5"))
    }

    @Test
    fun `does not treat a bare vendor version as miui`() {
        assertNull(MiuiLabel.fromBuildStrings("12.0.3.0.QJWMIXM"))
    }

    @Test
    fun `requires at least two numeric components`() {
        assertNull(MiuiLabel.fromBuildStrings("MIUI 12"))
    }

    @Test
    fun `does not match miui inside another word`() {
        assertNull(MiuiLabel.fromBuildStrings("XXMIUI 12.0.3"))
    }

    @Test
    fun `uses the first candidate that exposes a label`() {
        assertEquals(
            "MIUI 12.0.3",
            MiuiLabel.fromBuildStrings(null, "12.0.3.0.QJWMIXM", "MIUI 12.0.3"),
        )
    }

    @Test
    fun `blank candidates yield null`() {
        assertNull(MiuiLabel.fromBuildStrings(null, "", "   "))
    }
}
