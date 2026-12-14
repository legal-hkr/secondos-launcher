package sh.hnet.watch.launcher.device

import android.content.Context
import android.util.Log

private const val TAG = "SystemBars"

/** StatusBarManager.DISABLE_* (View.STATUS_BAR_DISABLE_*): the shade, notification icons, heads-up, system icons, clock */
private const val DISABLE_EXPAND = 0x00010000
private const val DISABLE_NOTIFICATION_ICONS = 0x00020000
private const val DISABLE_NOTIFICATION_ALERTS = 0x00040000
private const val DISABLE_SYSTEM_INFO = 0x00100000
private const val DISABLE_CLOCK = 0x00800000

/** StatusBarManager.DISABLE2_*: quick settings, system icons, the notification shade (not the power menu yet) */
private const val DISABLE2_QUICK_SETTINGS = 1
private const val DISABLE2_SYSTEM_ICONS = 1 shl 1
private const val DISABLE2_NOTIFICATION_SHADE = 1 shl 2

/**
 * Turns off what AOSP's SystemUI would show over the watch (LOGIKA §11, variant B): its status bar has no height
 * (SecondOS's overlay), and here its shade, icons and heads-up notifications are disabled. StatusBarManager.disable
 * and disable2 are system APIs; the launcher is signed with the platform key and holds STATUS_BAR. The flags last
 * as long as the launcher's process, which is persistent.
 */
fun disableSystemBars(context: Context) {
    try {
        val manager = context.getSystemService("statusbar") ?: return
        manager.javaClass.getMethod("disable", Int::class.javaPrimitiveType)
            .invoke(manager, DISABLE_EXPAND or DISABLE_NOTIFICATION_ICONS or DISABLE_NOTIFICATION_ALERTS or DISABLE_SYSTEM_INFO or DISABLE_CLOCK)
        manager.javaClass.getMethod("disable2", Int::class.javaPrimitiveType)
            .invoke(manager, DISABLE2_QUICK_SETTINGS or DISABLE2_SYSTEM_ICONS or DISABLE2_NOTIFICATION_SHADE)
    } catch (e: Exception) {
        Log.e(TAG, "System bars not disabled", e)
    }
}
