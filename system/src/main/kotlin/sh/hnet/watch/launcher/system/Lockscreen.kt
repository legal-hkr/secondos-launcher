package sh.hnet.watch.launcher.system

import android.service.notification.NotificationListenerService.Ranking

/**
 * The user's lock screen choice for one notification, as SystemUI reads it (`NotificationLockscreenUserManagerImpl`):
 * hidden in Android 11 (public from API 31 as `getLockscreenVisibilityOverride`). The system fills it from the
 * channel's lock screen visibility (`VisibilityExtractor`), which the user sets per app or channel.
 */
object LockscreenVisibility {
    /** No choice: the notification's own visibility decides. */
    const val NO_OVERRIDE = Ranking.VISIBILITY_NO_OVERRIDE

    /** `Notification.VISIBILITY_*`, or [NO_OVERRIDE]. */
    fun override(ranking: Ranking): Int = ranking.visibilityOverride
}
