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

    private val ranged = listOf(ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT)
    private val zdrowie = "sh.hnet.watch.health/sh.hnet.watch.health.face.StepsDataSource"
    private fun offered(component: String) = if (component == zdrowie || component == "an.app/an.app.Source") ranged else emptyList()

    @Test fun theSystemsStepsAreTheAppsThatStandsForThem() {
        // Naruto: Montblanc's fitness app first – not on the watch –, then the system's steps
        val naruto = Slot(1, true, ranged, 4, ComplicationType.RANGED_VALUE, listOf(Slot.Named("fitness.montblanc/fitness.Steps", ComplicationType.RANGED_VALUE)))
        assertEquals(SlotSource.App(zdrowie, ComplicationType.RANGED_VALUE), SlotRule.source(naruto, ::offered, zdrowie))
        // Energy: the same as a short text
        val energy = Slot(1, true, text, 4, ComplicationType.SHORT_TEXT, naruto.named)
        assertEquals(SlotSource.App(zdrowie, ComplicationType.SHORT_TEXT), SlotRule.source(energy, ::offered, zdrowie))
        // No app stands for the steps, or it isn't on the watch (before the first unlock): nothing
        assertNull(SlotRule.source(naruto, ::offered, null))
        assertNull(SlotRule.source(naruto, { emptyList() }, zdrowie))
        // A kind the app doesn't give
        assertNull(SlotRule.source(Slot(1, true, listOf(ComplicationType.SMALL_IMAGE), 4, ComplicationType.SMALL_IMAGE), ::offered, zdrowie))
    }

    @Test fun anAppTheFaceNamesComesBeforeTheSystems() {
        val named = listOf(Slot.Named("not.there/not.there.Source", ComplicationType.SHORT_TEXT), Slot.Named("an.app/an.app.Source", ComplicationType.SHORT_TEXT))
        // The first named that is on the watch, as the kind the face asks of it – not the battery it would fall back to
        assertEquals(SlotSource.App("an.app/an.app.Source", ComplicationType.SHORT_TEXT), SlotRule.source(Slot(2, true, ranged, 1, ComplicationType.SHORT_TEXT, named), ::offered, zdrowie))
        // None of the named is there: the fallback
        assertEquals(SlotSource.Battery(ComplicationType.SHORT_TEXT), SlotRule.source(Slot(2, true, ranged, 1, ComplicationType.SHORT_TEXT, named.take(1)), ::offered, zdrowie))
        // Named with a kind the app doesn't give: the first the face draws that it does
        assertEquals(
            SlotSource.App("an.app/an.app.Source", ComplicationType.RANGED_VALUE),
            SlotRule.source(Slot(2, true, ranged, -1, ComplicationType.NOT_CONFIGURED, listOf(Slot.Named("an.app/an.app.Source", ComplicationType.LONG_TEXT))), ::offered, zdrowie),
        )
    }

    @Test fun whatTheHostHasNoSourceForIsLeftAlone() {
        // Steps (4) while no app stands for them; a stopwatch's readout with no fallback (UltraBlack); a kind nobody gives
        assertNull(SlotRule.source(Slot(1, true, listOf(ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT), 4, ComplicationType.RANGED_VALUE)))
        assertNull(SlotRule.source(Slot(1, true, text, -1, ComplicationType.SHORT_TEXT)))
        assertNull(SlotRule.source(Slot(1, true, listOf(ComplicationType.SMALL_IMAGE), 1, ComplicationType.SMALL_IMAGE)))
        // A slot the face's settings have turned off
        assertNull(SlotRule.source(Slot(2, false, text, 1, ComplicationType.SHORT_TEXT)))
    }
}
