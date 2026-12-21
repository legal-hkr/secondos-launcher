package sh.hnet.watch.launcher.ambient

/** The always-on screen's rules, apart from Android (tested). */
object AmbientRule {
    /** The always-on screen's brightness (1–255) on a watch whose profile has no curve: what a lit room gets on the Summit 3's. */
    const val DEFAULT_BRIGHTNESS = 42

    private const val MINUTE_MS = 60_000L

    /**
     * Whether the face stays on the screen as the watch goes to sleep (owner's D140): the option is on, the watch is on
     * a wrist – on a table or a charger nobody reads it –, the battery isn't being saved, and the watch isn't locked:
     * a locked watch shows its face when it is woken.
     */
    fun shows(alwaysOn: Boolean, worn: Boolean, batterySaver: Boolean, locked: Boolean): Boolean = alwaysOn && worn && !batterySaver && !locked

    /**
     * The always-on screen's brightness in light of [lux], by the watch's curve: [levels] are the lux values at which
     * the brightness steps up, [values] each step's brightness – one more than there are levels, the first for
     * everything below the first level. Steps, not a line between them: a screen read at a glance once a minute has
     * no use for a brightness that drifts. The light not known yet ([lux] null): the darkest step – it is known a
     * moment later, and a moment too dim in a lit room is nothing beside a flash in a dark one (owner: the screen
     * showed brighter for a second, then settled).
     */
    fun brightness(lux: Float?, levels: List<Int>, values: List<Int>): Int {
        if (values.size != levels.size + 1) return DEFAULT_BRIGHTNESS
        return values[if (lux == null) 0 else levels.count { lux >= it }].coerceIn(1, 255)
    }

    /** From [now] (ms since the epoch) to the beginning of the next minute, when the face has something new to show. */
    fun untilNextMinute(now: Long): Long = MINUTE_MS - Math.floorMod(now, MINUTE_MS)
}
