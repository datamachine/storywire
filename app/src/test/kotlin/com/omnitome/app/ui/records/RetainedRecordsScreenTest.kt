package com.omnitome.app.ui.records

import org.junit.Assert.assertEquals
import org.junit.Test

class RetainedRecordsScreenTest {
    @Test
    fun retainedManagementHasAnAllRecordsArchiveEntryPoint() {
        assertEquals("Export all records", retainedArchiveActionLabel(hasRecords = true))
    }
}
