package sh.hnet.watch.launcher

import androidx.wear.watchface.complications.data.ComplicationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.hnet.watch.launcher.face.Slot
import sh.hnet.watch.launcher.face.SlotRule
import sh.hnet.watch.launcher.face.SlotSource

class SlotRuleTest {
    private val text = listOf(ComplicationType.SHORT_TEXT)

    @Test fun theBatteryAndTheDayOfTheWeekAreTheHostsOwn() {
        // Energy's slots: the battery, and one whose named app isn't there, so the day of the week
        assertEquals(SlotSource.Battery(ComplicationType.SHORT_TEXT), SlotRule.source(Slot(2, true, text, 1, ComplicationType.SHORT_TEXT)))
        assertEquals(SlotSource.DayOfWeek(ComplicationType.SHORT_TEXT), SlotRule.source(Slot(3, true, text, 13, ComplicationType.SHORT_TEXT)))
    }

    @Test fun aSlotGetsTheKindItsFaceAsksFor() {
        val both = listOf(ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT)
        assertEquals(SlotSource.Battery(ComplicationType.SHORT_TEXT), SlotRule.source(Slot(1, true, both, 1, ComplicationType.SHORT_TEXT)))
        assertEquals(SlotSource.Battery(ComplicationType.RANGED_VALUE), SlotRule.source(Slot(1, true, both, 1, ComplicationType.RANGED_VALUE)))
        // Asked for as a kind the source doesn't give: the first the face draws that it does
        assertEquals(SlotSource.Battery(ComplicationType.RANGED_VALUE), SlotRule.source(Slot(1, true, both, 1, ComplicationType.SMALL_IMAGE)))
        assertEquals(SlotSource.DayOfWeek(ComplicationType.LONG_TEXT), SlotRule.source(Slot(1, true, listOf(ComplicationType.LONG_TEXT), 13, ComplicationType.SHORT_TEXT)))
    }

    @Test fun whatTheHostHasNoSourceForIsLeftAlone() {
        // Steps (4) until an app gives them; a stopwatch's readout with no fallback (UltraBlack); a kind nobody gives
        assertNull(SlotRule.source(Slot(1, true, listOf(ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT), 4, ComplicationType.RANGED_VALUE)))
        assertNull(SlotRule.source(Slot(1, true, text, -1, ComplicationType.SHORT_TEXT)))
        assertNull(SlotRule.source(Slot(1, true, listOf(ComplicationType.SMALL_IMAGE), 1, ComplicationType.SMALL_IMAGE)))
        // A slot the face's settings have turned off
        assertNull(SlotRule.source(Slot(2, false, text, 1, ComplicationType.SHORT_TEXT)))
    }
}
