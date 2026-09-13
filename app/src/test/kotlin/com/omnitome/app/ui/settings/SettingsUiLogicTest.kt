package com.omnitome.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsUiLogicTest {
    @Test
    fun exportDescriptionExplainsScope() {
        assertEquals(
            "Includes books in your library and removed books; audio files are not included.",
            exportRecordsDescription(),
        )
    }
}
