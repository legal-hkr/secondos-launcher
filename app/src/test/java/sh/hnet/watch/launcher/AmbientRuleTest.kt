package sh.hnet.watch.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.launcher.ambient.AmbientRule

class AmbientRuleTest {
    private val levels = listOf(50, 100, 200, 400, 500, 800, 1000, 1600, 5000, 10000)
    private val values = listOf(17, 34, 42, 52, 53, 56, 58, 59, 60, 70, 89)

    @Test fun theFaceStaysOnlyOnAWornUnlockedWatchThatIsNotSavingItsBattery() {
        assertTrue(AmbientRule.shows(alwaysOn = true, worn = true, batterySaver = false, locked = false))
        assertFalse(AmbientRule.shows(alwaysOn = false, worn = true, batterySaver = false, locked = false))
        assertFalse(AmbientRule.shows(alwaysOn = true, worn = false, batterySaver = false, locked = false))
        assertFalse(AmbientRule.shows(alwaysOn = true, worn = true, batterySaver = true, locked = false))
        assertFalse(AmbientRule.shows(alwaysOn = true, worn = true, batterySaver = false, locked = true))
    }

    @Test fun theBrightnessStepsUpAtEachLevel() {
        assertEquals(17, AmbientRule.brightness(0f, levels, values))
        assertEquals(17, AmbientRule.brightness(49.9f, levels, values))
        assertEquals(34, AmbientRule.brightness(50f, levels, values))
        assertEquals(42, AmbientRule.brightness(150f, levels, values))
        assertEquals(59, AmbientRule.brightness(1200f, levels, values))
        assertEquals(60, AmbientRule.brightness(4000f, levels, values))
        assertEquals(70, AmbientRule.brightness(9999f, levels, values))
        assertEquals(89, AmbientRule.brightness(10000f, levels, values))
        assertEquals(89, AmbientRule.brightness(120000f, levels, values))
    }

    @Test fun beforeTheLightIsKnownTheScreenIsAtItsDarkest() {
        assertEquals(17, AmbientRule.brightness(null, levels, values))
    }

    @Test fun withoutACurveTheBrightnessIsTheDefault() {
        assertEquals(AmbientRule.DEFAULT_BRIGHTNESS, AmbientRule.brightness(null, emptyList(), emptyList()))
        assertEquals(AmbientRule.DEFAULT_BRIGHTNESS, AmbientRule.brightness(300f, emptyList(), emptyList()))
        // A curve that doesn't fit together isn't read by its first numbers
        assertEquals(AmbientRule.DEFAULT_BRIGHTNESS, AmbientRule.brightness(300f, levels, values.dropLast(1)))
    }

    @Test fun theBrightnessStaysWhatAScreenCanShow() {
        assertEquals(1, AmbientRule.brightness(10f, listOf(50), listOf(0, 400)))
        assertEquals(255, AmbientRule.brightness(60f, listOf(50), listOf(0, 400)))
    }

    @Test fun theNextFrameIsAtTheNextMinute() {
        assertEquals(60_000L, AmbientRule.untilNextMinute(0))
        assertEquals(1L, AmbientRule.untilNextMinute(59_999))
        assertEquals(60_000L, AmbientRule.untilNextMinute(1_797_854_400_000))
        assertEquals(22_750L, AmbientRule.untilNextMinute(1_797_854_437_250))
    }
}
