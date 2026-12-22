package sh.hnet.watch.launcher.notifications

/** Where the preview of a new notification is drawn. */
enum class PeekPlace {
    /** By the launcher itself, over its own screens. */
    HOME,

    /** In a window of its own, over another app. */
    OVER_APP,

    /** Nowhere: the notification waits on the list. */
    NOWHERE,
}

/**
 * When and where a new notification is previewed (SPEC §3.7.6; owner, 22 Dec 2026: over every app, except where an
 * app says that nothing may cover it; LOGIKA §34). Pure Kotlin, so it is unit-tested.
 */
object PeekRule {
    /** How long the preview shows. */
    const val SHOWN_MS = 4_000L

    /** How long after a notification came a waking still previews it. */
    const val AFTER_WAKE_MS = 10_000L

    /**
     * How long after a waking the preview comes: what the waking puts in front is there by then – the face, or a
     * message of its own on the whole screen (Zdrowie's), which takes its notification off the list, and so there is
     * nothing to preview over it.
     */
    const val SETTLE_MS = 1_000L

    /**
     * Where the preview goes now. A sleeping watch – [awake] false, the always-on screen included – shows none. In
     * front is the launcher ([homeInFront]: its own screens decide the rest) or another app: on a [locked] watch
     * nothing lies over it but the lock, and one that is [immersive] asked not to be interrupted.
     */
    fun place(awake: Boolean, homeInFront: Boolean, locked: Boolean, immersive: () -> Boolean): PeekPlace = when {
        !awake -> PeekPlace.NOWHERE
        homeInFront -> PeekPlace.HOME
        locked || immersive() -> PeekPlace.NOWHERE
        else -> PeekPlace.OVER_APP
    }

    /** Whether a notification that came at [came] on a sleeping watch is still previewed by one woken [now]. */
    fun afterWake(came: Long, now: Long): Boolean = now - came < AFTER_WAKE_MS
}
