package sh.hnet.watch.launcher.notifications

import android.app.Notification
import android.app.NotificationManager
import sh.hnet.watch.launcher.system.LockscreenVisibility

/** What a notification shows while the watch is locked (owner's D36 B: AOSP's rules). */
enum class LockedContent {
    /** In full, as when unlocked. */
    FULL,

    /** The app's public version, or the app's name with "New notification". */
    REDACTED,

    /** Not at all. */
    HIDDEN,
}

/** The user's lock screen settings for notifications (`Settings.Secure`, and a device admin's restrictions). */
data class LockscreenSettings(
    /** `LOCK_SCREEN_SHOW_NOTIFICATIONS`: notifications on a locked watch at all. */
    val showNotifications: Boolean = true,
    /** `LOCK_SCREEN_ALLOW_PRIVATE_NOTIFICATIONS`: private notifications in full (Settings' "Pełna treść"). */
    val allowPrivate: Boolean = false,
    /** `LOCK_SCREEN_SHOW_SILENT_NOTIFICATIONS`: notifications below the default importance too. */
    val showSilent: Boolean = true,
)

/** What the app and the user said about one notification on a locked watch. */
data class LockscreenFacts(
    /** `Notification.visibility`: the app's choice. */
    val visibility: Int = Notification.VISIBILITY_PRIVATE,
    /** The ranking's visibility override: the user's choice per app or channel, or [LockscreenVisibility.NO_OVERRIDE]. */
    val visibilityOverride: Int = LockscreenVisibility.NO_OVERRIDE,
    /** The channel's lock screen visibility, or [LockscreenVisibility.NO_OVERRIDE]. */
    val channelVisibility: Int = LockscreenVisibility.NO_OVERRIDE,
    /** The ranking's importance. */
    val importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
)

/**
 * SystemUI's rules for a locked watch (`NotificationLockscreenUserManagerImpl`, `KeyguardCoordinator`,
 * `NotificationFilter`): nothing when notifications are off on the lock screen; silent ones only if allowed; the user's
 * choice per app or channel first (secret: hidden, private: redacted); then the app's own: public in full, secret hidden,
 * private redacted unless the user allows private content.
 */
fun lockedContent(settings: LockscreenSettings, facts: LockscreenFacts): LockedContent {
    if (!settings.showNotifications) return LockedContent.HIDDEN
    if (!settings.showSilent && facts.importance < NotificationManager.IMPORTANCE_DEFAULT) return LockedContent.HIDDEN
    // Android 11's ranking carries the channel's choice as its override (VisibilityExtractor); the channel is read
    // for a ranking that has none
    val userChoice = facts.visibilityOverride.takeIf { it != LockscreenVisibility.NO_OVERRIDE } ?: facts.channelVisibility
    return when {
        userChoice == Notification.VISIBILITY_SECRET -> LockedContent.HIDDEN
        userChoice == Notification.VISIBILITY_PRIVATE -> LockedContent.REDACTED
        facts.visibility == Notification.VISIBILITY_SECRET -> LockedContent.HIDDEN
        facts.visibility == Notification.VISIBILITY_PRIVATE && !settings.allowPrivate -> LockedContent.REDACTED
        else -> LockedContent.FULL
    }
}

/** The notification as a locked watch shows it, or null when hidden (the list and the peek). */
fun NotificationItem.forLockedWatch(settings: LockscreenSettings): NotificationItem? = when (lockedContent(settings, lockscreen)) {
    LockedContent.FULL -> this
    LockedContent.HIDDEN -> null
    LockedContent.REDACTED -> copy(
        title = publicVersion?.title.orEmpty(),
        text = publicVersion?.text.orEmpty(),
        fullText = publicVersion?.text.orEmpty(),
        actions = emptyList(),
        hasPicture = false,
        avatar = null,
        messages = emptyList(),
        chronometer = null,
        redacted = true,
    )
}
