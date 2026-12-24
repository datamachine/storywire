package app.storywire.player.catalog

import app.storywire.model.ShakeSettings
import app.storywire.model.TransportSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ListeningRoutineTest {
    @Test fun scheduleIncludesStartAndExcludesEndAcrossMidnight() {
        val night = ListeningRoutine(scheduled = true)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 22, 23), (0..23).filter { night.active(it) })
        val daytime = night.copy(startHour = 14, endHour = 16)
        assertEquals(listOf(14, 15), (0..23).filter { daytime.active(it) })
        assertFalse(daytime.copy(scheduled = false).active(14))
        assertFalse(daytime.copy(endHour = 14).active(14))
    }

    @Test fun overridesKeepDeviceSettingsAndResetWithoutAffectingOtherBooks() {
        val device = TransportSettings(forwardMs = 60000, resumeBluetooth = true)
        val night = ListeningRoutine(scheduled = true, volumePercent = 50)
        val custom = BookControls(backMs = 10000, routine = night, shake = ShakeSettings(enabled = true))
        val library = PersonalLibrary().changeBook("a") { it.copy(controls = custom) }
        assertEquals(device.copy(backMs = 10000), library.controls("a").transport(device))
        assertEquals(device, library.controls("b").transport(device))
        assertEquals(night, library.routine("a"))
        assertEquals(library.bedtime, library.routine("b"))
        val reset = library.changeBook("a") { it.copy(controls = null) }
        assertEquals(device, reset.controls("a").transport(device))
        assertNull(reset.controls("a").shake)
        assertEquals(library.bedtime, reset.routine("a"))
    }

    @Test fun oldProfilesInheritDefaultsAndBackupHonorsSettingsChoice() {
        val old = Json.decodeFromString<PersonalLibrary>("""{"profiles":{"a":{"rating":2}}}""")
        val incoming = PersonalLibrary(bedtime = ListeningRoutine(scheduled = true))
            .changeBook("a") { it.copy(controls = BookControls(forwardMs = 15000)) }
        assertEquals(ListeningRoutine(), old.routine("a"))
        assertEquals(old, old.restorePersonal(incoming, restoreSettings = false))
        val restored = old.restorePersonal(incoming, restoreSettings = true)
        assertEquals(15000L, restored.controls("a").forwardMs)
        assertTrue(restored.routine("a").scheduled)
        assertEquals(2, restored.profiles["a"]?.rating)
    }
}
