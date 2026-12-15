package sh.hnet.watch.launcher.device

import android.content.Context
import android.os.PowerManager
import android.util.Log
import sh.hnet.watch.launcher.ui.PowerAction

private const val TAG = "PowerActions"

/** The power menu's actions (SPEC §3.6.8). They don't return when they work; false when the system refused. */
class PowerActions(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)

    fun perform(action: PowerAction): Boolean = try {
        when (action) {
            // PowerManager.shutdown(confirm, reason, wait) is a system API (the launcher holds REBOOT)
            PowerAction.POWER_OFF -> PowerManager::class.java
                .getMethod("shutdown", Boolean::class.javaPrimitiveType, String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(power, false, null, false)
            PowerAction.RESTART -> power.reboot(null)
            PowerAction.BOOTLOADER -> power.reboot("bootloader")
            // Rebooting to recovery also needs RECOVERY
            PowerAction.RECOVERY -> power.reboot("recovery")
        }
        true
    } catch (e: Exception) {
        Log.e(TAG, "Power action failed: $action", e)
        false
    }
}
