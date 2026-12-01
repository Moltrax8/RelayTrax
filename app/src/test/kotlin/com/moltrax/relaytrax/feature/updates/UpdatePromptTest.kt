package com.moltrax.relaytrax.feature.updates

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdatePromptTest {

    @Test
    fun dashLinesBecomeBulletsAndHeadingsStay() {
        val notes = "New\n- One start button\n- Version shown\n\nFixed\n- Updater signer check\n"
        assertEquals("New\n•  One start button\n•  Version shown\nFixed\n•  Updater signer check", bullets(notes))
    }

    @Test
    fun blankInputGivesNothingToShow() {
        assertEquals("", bullets("  \n\n"))
    }

    @Test
    fun aDashInsideALineIsNotTreatedAsABullet() {
        assertEquals("Works on Android 10 - 15", bullets("Works on Android 10 - 15"))
    }
}
