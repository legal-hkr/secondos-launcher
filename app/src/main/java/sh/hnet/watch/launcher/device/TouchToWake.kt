package sh.hnet.watch.launcher.device

import android.content.Context
import android.hardware.input.InputManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.system.TouchInput

private const val TAG = "TouchToWake"

/**
 * "Dotknięcie ekranu" (LOGIKA §24, D59), as Wear OS's WearTouchMediator: with the option off, the touchscreen is off as
 * an input device while the screen is off, so a touch doesn't wake the watch (the crown and the wrist do); on while
 * the screen is on, and whenever the option is on. On at every start: a disabled device must not outlive a process
 * that stopped (Android doesn't keep it across a reboot either).
 */
class TouchToWake(context: Context, private val scope: CoroutineScope) {
    private val input = context.getSystemService(InputManager::class.java)

    /** The touchscreens found while on: a disabled device may not be listed as one. */
    private var known = emptySet<Int>()

    /** What the touchscreen should be now; a device added again (a new id, enabled) takes it too (review). */
    private var enabled = true

    init {
        apply(true)
        input.registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) {
                if (!enabled) apply(false)
            }

            override fun onInputDeviceRemoved(deviceId: Int) {
                known = known - deviceId
            }

            override fun onInputDeviceChanged(deviceId: Int) = Unit
        }, null)
    }

    fun follow(option: Flow<Boolean>, screenOn: StateFlow<Boolean>) {
        scope.launch {
            combine(option, screenOn) { tapWakes, on -> tapWakes || on }.distinctUntilChanged().collect(::apply)
        }
    }

    private fun apply(enabled: Boolean) {
        this.enabled = enabled
        val ids = (known + TouchInput.builtIn(input)).also { known = it }
        if (ids.isEmpty()) Log.w(TAG, "No built-in touchscreen")
        ids.forEach { TouchInput.setEnabled(input, it, enabled) }
    }
}
