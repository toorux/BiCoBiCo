package ink.tooru.bicobico.content

import org.junit.Assert.*
import org.junit.Test

class ThemeSettingsTest {
    @Test fun fixedModesIgnoreClock() {
        for (minute in listOf(0,420,1320,1439)) {
            assertNull(ThemeSettings().darkAt(minute))
            assertEquals(true,ThemeSettings(ThemeMode.NIGHT).darkAt(minute))
            assertEquals(false,ThemeSettings(ThemeMode.DAY).darkAt(minute))
        }
    }

    @Test fun overnightIncludesStartAndExcludesEnd() {
        val schedule = ThemeSettings(ThemeMode.AUTO)
        assertEquals(false,schedule.darkAt(1319))
        assertEquals(true,schedule.darkAt(1320))
        assertEquals(true,schedule.darkAt(0))
        assertEquals(true,schedule.darkAt(419))
        assertEquals(false,schedule.darkAt(420))
    }

    @Test fun sameDayAndAllDay() {
        val schedule = ThemeSettings(ThemeMode.AUTO,481,1082)
        for (minute in 0..1439) {
            assertEquals(minute in 481..1081,schedule.darkAt(minute))
            assertEquals(true,schedule.copy(end = 481).darkAt(minute))
        }
    }
}
