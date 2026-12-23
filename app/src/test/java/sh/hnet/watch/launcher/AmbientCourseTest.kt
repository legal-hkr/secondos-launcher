package sh.hnet.watch.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.launcher.ambient.AmbientCourse

class AmbientCourseTest {
    /** Writes down what the course asks for, in order. */
    private class Log : AmbientCourse.Out {
        val said = ArrayList<String>()
        override fun draw(brightness: Int) { said += "draw $brightness" }
        override fun rest(brightness: Int) { said += "rest $brightness" }
        override fun off() { said += "off" }
        override fun faceAmbient(on: Boolean) { said += if (on) "face ambient" else "face awake" }
        override fun faceFrame() { said += "face frame" }
        override fun clock() { said += "clock" }
        override fun awake(on: Boolean) { said += if (on) "awake" else "asleep" }
        override fun light(on: Boolean) { said += if (on) "light on" else "light off" }
        override fun restAfter(ms: Long) { said += "rest after $ms" }
        override fun atNextMinute() { said += "at next minute" }
        override fun cancel() { said += "cancel" }

        fun taken(): List<String> = said.toList().also { said.clear() }
    }

    private var shows = true
    private var brightness = 42
    private val log = Log()
    private val course = AmbientCourse(log, { shows }, { brightness })

    @Test fun theFaceGoesAmbientIsDrawnAndTheScreenRests() {
        course.begin()
        assertEquals(listOf("awake", "light on", "clock", "face ambient", "draw 42", "rest after 1500", "at next minute"), log.taken())
        assertTrue(course.showing)
        // The light measured while the frame was on its way is what the screen rests at
        brightness = 17
        course.rested()
        assertEquals(listOf("rest 17", "light off", "asleep"), log.taken())
    }

    @Test fun theFirstReadingOfTheLightIsTakenAtOnce() {
        brightness = 17
        course.begin()
        log.taken()
        // A lit room, known a moment into the first frame
        brightness = 42
        course.measured()
        assertEquals(listOf("draw 42"), log.taken())
        // The same again changes nothing
        course.measured()
        assertEquals(emptyList<String>(), log.taken())
        course.rested()
        assertEquals(listOf("rest 42", "light off", "asleep"), log.taken())
        // At rest the screen is left alone: what was measured late waits for the next frame
        brightness = 60
        course.measured()
        assertEquals(emptyList<String>(), log.taken())
        course.minute()
        assertEquals(listOf("awake", "light on", "clock", "draw 60", "face frame", "rest after 1000", "at next minute"), log.taken())
    }

    @Test fun anAppsScreenIsDrawnByItsAppAndNeverRests() {
        course.begin(byApp = true)
        assertEquals(listOf("awake", "light on", "clock", "draw 42", "rest after 1500", "at next minute"), log.taken())
        brightness = 17
        course.rested()
        assertEquals(listOf("draw 17", "light off", "asleep"), log.taken())
        // Each minute only the brightness; the face behind it is left alone
        course.minute()
        assertEquals(listOf("awake", "light on", "clock", "draw 17", "rest after 1000", "at next minute"), log.taken())
        course.end()
        assertEquals(listOf("cancel", "light off", "asleep"), log.taken())
    }

    @Test fun theFaceTakesOverFromAnAppsScreen() {
        course.begin(byApp = true)
        course.rested()
        log.taken()
        course.face()
        assertEquals(listOf("awake", "clock", "face ambient", "draw 42", "rest after 1500"), log.taken())
        course.rested()
        assertEquals(listOf("rest 42", "light off", "asleep"), log.taken())
        // Only once, and only from an app
        course.face()
        assertEquals(emptyList<String>(), log.taken())
        course.end()
        assertEquals(listOf("cancel", "light off", "asleep", "face awake"), log.taken())
    }

    @Test fun eachMinuteIsOneFrame() {
        course.begin()
        course.rested()
        log.taken()
        course.minute()
        assertEquals(listOf("awake", "light on", "clock", "draw 42", "face frame", "rest after 1000", "at next minute"), log.taken())
        course.rested()
        assertEquals(listOf("rest 42", "light off", "asleep"), log.taken())
    }

    @Test fun wakingEndsItAtOnceAndOnlyOnce() {
        course.begin()
        log.taken()
        // In the middle of the first frame's time
        course.end()
        assertEquals(listOf("cancel", "light off", "asleep", "face awake"), log.taken())
        assertFalse(course.showing)
        // The dream says it again when its window is gone; what was still on its way does nothing
        course.end()
        course.rested()
        course.minute()
        assertEquals(emptyList<String>(), log.taken())
    }

    @Test fun takenOffTheScreenGoesOffAndStaysOffUntilTheWatchWakes() {
        course.begin()
        course.rested()
        log.taken()
        course.off()
        // The face goes back to its usual look behind the dark screen
        assertEquals(listOf("cancel", "light off", "asleep", "off", "face awake"), log.taken())
        course.off()
        course.minute()
        course.rested()
        assertEquals(emptyList<String>(), log.taken())
        // Waking has nothing left to do
        course.end()
        assertEquals(emptyList<String>(), log.taken())
    }

    @Test fun aMinuteWithNothingToShowAnyMoreTurnsTheScreenOff() {
        course.begin()
        course.rested()
        log.taken()
        shows = false
        course.minute()
        assertEquals(listOf("cancel", "light off", "asleep", "off", "face awake"), log.taken())
    }

    @Test fun beginningTwiceIsBeginningOnce() {
        course.begin()
        log.taken()
        // The dream's window came up anew (the text size changed while the watch slept)
        course.begin()
        assertEquals(emptyList<String>(), log.taken())
    }

    @Test fun nothingBegunNothingEnds() {
        course.end()
        course.off()
        course.minute()
        course.rested()
        assertEquals(emptyList<String>(), log.taken())
    }

    @Test fun afterWakingTheNextSleepBeginsAnew() {
        course.begin()
        course.end()
        log.taken()
        course.begin()
        assertEquals(listOf("awake", "light on", "clock", "face ambient", "draw 42", "rest after 1500", "at next minute"), log.taken())
    }
}
