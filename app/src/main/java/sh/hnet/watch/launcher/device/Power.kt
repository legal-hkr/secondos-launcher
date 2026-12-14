package sh.hnet.watch.launcher.device

import android.os.PowerManager
import android.os.SystemClock

/** PowerManager.WAKE_REASON_GESTURE (a system API constant) */
private const val WAKE_REASON_GESTURE = 4

/** PowerManager.WAKE_REASON_PLUGGED_IN */
private const val WAKE_REASON_PLUGGED_IN = 3

/**
 * Wakes the screen. PowerManager.wakeUp(long, int, String) is a system API (not in the public SDK); the launcher is
 * signed with the platform key, which exempts it from the hidden API restrictions, and holds DEVICE_POWER.
 */
private fun PowerManager.wake(reason: Int, details: String) {
    PowerManager::class.java
        .getMethod("wakeUp", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        .invoke(this, SystemClock.uptimeMillis(), reason, details)
}

fun PowerManager.wakeByGesture() = wake(WAKE_REASON_GESTURE, "sh.hnet.watch.launcher:wrist")

fun PowerManager.wakeByCharger() = wake(WAKE_REASON_PLUGGED_IN, "sh.hnet.watch.launcher:charger")
