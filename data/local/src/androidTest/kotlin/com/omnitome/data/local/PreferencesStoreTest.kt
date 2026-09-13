package com.omnitome.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreferencesStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clearSettingsFile() {
        context.filesDir.resolve("datastore/settings.preferences_pb").delete()
    }

    @Test
    fun movementResetDefaultsToFalseAndPersistsTrue() = runBlocking {
        val store = PreferencesStore(context)

        assertFalse(store.resetSleepTimerOnMovement.first())

        store.setResetSleepTimerOnMovement(true)

        assertTrue(store.resetSleepTimerOnMovement.first())
    }

    @Test
    fun contextRewindDefaultsToEnabledAndPersistsDisabled() = runBlocking {
        val store = PreferencesStore(context)

        assertTrue(store.contextRewindEnabled.first())

        store.setContextRewindEnabled(false)

        assertFalse(store.contextRewindEnabled.first())
    }
}
