package sh.hnet.watch.launcher.ambient

/**
 * The always-on screen's course from the watch going to sleep to its waking, apart from Android (tested): what is
 * asked of the screen, the face and the watch, and in which order. [AmbientDisplay] is the Android side of it.
 *
 * The course: [begin] – the face in its ambient look, the screen in its low-power state at the always-on
 * brightness, and left to rest once the face has had its time; then, each [minute], one frame; until the watch wakes ([end]) or there is nothing to show any
 * more ([off]: taken off, saving its battery, locked), after which the screen stays off until the watch wakes.
 */
class AmbientCourse(
    private val out: Out,
    /** Whether the face may still be shown ([AmbientDisplay.shows]), asked each minute. */
    private val shows: () -> Boolean,
    /** The screen's brightness (1–255) in the light as last measured. */
    private val brightness: () -> Int,
) {
    interface Out {
        /** The screen in its low-power state, the one it can be drawn to, at [brightness]. */
        fun draw(brightness: Int)

        /** The screen keeps its picture by itself, at [brightness]. */
        fun rest(brightness: Int)

        /** The screen off, the watch still asleep. */
        fun off()

        /** The face in its ambient look, or its usual one again. */
        fun faceAmbient(on: Boolean)

        /** The face draws one frame of its ambient look. */
        fun faceFrame()

        /** What the launcher draws itself takes the time of now. */
        fun clock()

        /** The watch is kept awake, or left to sleep again. Kept awake it sleeps again by itself after a while. */
        fun awake(on: Boolean)

        /** The light is measured, or not: only around a frame, so nobody else is handed a reading a minute old. */
        fun light(on: Boolean)

        /** [rested] is to be called after [ms]. */
        fun restAfter(ms: Long)

        /** [minute] is to be called when the next minute begins, the watch woken for it. */
        fun atNextMinute()

        /** Neither is to be called any more. */
        fun cancel()
    }

    /** The face is on the screen of the sleeping watch. */
    var showing = false
        private set

    /** The face was put into its ambient look and hasn't been taken out of it yet. */
    private var began = false

    /** A frame is on its way: the screen is in the state it can be drawn to, at [lit]. */
    private var drawing = false
    private var lit = 0

    /**
     * The watch went to sleep with the face to stay: the face's ambient look and the always-on brightness at once.
     * (A gradual change of brightness was tried and set aside, owner, 21 Dec 2026: this watch's system changes a
     * brightness only in jumps, the launcher's own steps worked, but the face blinked at the start of them.)
     */
    fun begin() {
        if (showing) return
        showing = true
        began = true
        out.awake(true)
        out.light(true)
        out.clock()
        out.faceAmbient(true)
        draw()
        out.restAfter(SETTLE_MS)
        out.atNextMinute()
    }

    /** A minute began, or the clock was set. */
    fun minute() {
        if (!showing) return
        if (!shows()) {
            off()
            return
        }
        out.awake(true)
        out.light(true)
        out.clock()
        // Drawing needs the screen out of its rest (DreamService.setDozeScreenState: a suspended screen may not show
        // what is drawn)
        draw()
        out.faceFrame()
        out.restAfter(FRAME_MS)
        out.atNextMinute()
    }

    /**
     * The light was measured. While a frame is on its way the screen takes its brightness at once: the first reading
     * of a sleep comes a moment after its beginning, and until then the screen is at its darkest.
     */
    fun measured() {
        if (!showing || !drawing) return
        val now = brightness()
        if (now == lit) return
        lit = now
        out.draw(now)
    }

    /** The frame under way has had its time: the screen rests, in the light as last measured, and the watch sleeps. */
    fun rested() {
        if (!showing) return
        drawing = false
        lit = brightness()
        out.rest(lit)
        out.light(false)
        out.awake(false)
    }

    /**
     * Nothing to show any more while the watch stays asleep. The face goes back to its usual look behind the dark
     * screen: the first thing seen at waking is then the face as it is awake.
     */
    fun off() {
        if (!showing) return
        stop()
        out.off()
        awaken()
    }

    /** The watch woke, or the dream is over for another reason: the face as it is when awake again. */
    fun end() {
        if (showing) stop()
        awaken()
    }

    private fun awaken() {
        if (!began) return
        began = false
        out.faceAmbient(false)
    }

    private fun draw() {
        drawing = true
        lit = brightness()
        out.draw(lit)
    }

    private fun stop() {
        showing = false
        drawing = false
        out.cancel()
        out.light(false)
        out.awake(false)
    }

    companion object {
        /** Time the face has to draw its ambient look, and a frame of it, before the screen is left to rest. */
        const val SETTLE_MS = 1500L
        const val FRAME_MS = 1000L
    }
}
