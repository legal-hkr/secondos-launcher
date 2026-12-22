package sh.hnet.watch.launcher.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PeekRuleTest {
    @Test fun aSleepingWatchPreviewsNothing() {
        assertEquals(PeekPlace.NOWHERE, PeekRule.place(awake = false, homeInFront = true, locked = false) { false })
        assertEquals(PeekPlace.NOWHERE, PeekRule.place(awake = false, homeInFront = false, locked = false) { false })
    }

    @Test fun theLauncherPreviewsOverItsOwnScreensOnALockedWatchToo() {
        assertEquals(PeekPlace.HOME, PeekRule.place(awake = true, homeInFront = true, locked = false) { fail("not asked about the launcher").let { true } })
        assertEquals(PeekPlace.HOME, PeekRule.place(awake = true, homeInFront = true, locked = true) { false })
    }

    @Test fun anotherAppIsCoveredUnlessItAskedNotToBe() {
        assertEquals(PeekPlace.OVER_APP, PeekRule.place(awake = true, homeInFront = false, locked = false) { false })
        assertEquals(PeekPlace.NOWHERE, PeekRule.place(awake = true, homeInFront = false, locked = false) { true })
    }

    @Test fun aLockedWatchPreviewsNothingOverAnApp() {
        assertEquals(PeekPlace.NOWHERE, PeekRule.place(awake = true, homeInFront = false, locked = true) { false })
    }

    @Test fun aWakingPreviewsOnlyWhatCameAMomentAgo() {
        assertTrue(PeekRule.afterWake(came = 5_000, now = 14_999))
        assertFalse(PeekRule.afterWake(came = 5_000, now = 15_000))
    }
}
