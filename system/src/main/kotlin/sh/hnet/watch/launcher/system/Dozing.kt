package sh.hnet.watch.launcher.system

import android.os.PowerManager
import android.service.dreams.DreamService
import android.view.Display

/**
 * A dream that dozes – Android's ambient display: the one dream the system starts as the watch goes to sleep
 * (`config_dozeComponent`), which may keep the screen in a low-power state with something on it. DreamService's
 * dozing calls are hidden, "for use by system UI components": on SecondOS the watch's home is the one that shows the
 * face (owner's D16: typed here, checked by the compiler against the framework's headers).
 */
abstract class DozingDream : DreamService() {
    /** Whether the system started this dream to doze: only the doze component's dream is, as the watch goes to sleep. */
    protected val dozes: Boolean get() = canDoze()

    /** No window of its own: to be said before the dream is attached, in `onCreate`. Only a dream that dozes may. */
    protected fun withoutWindow() {
        isWindowless = true
    }

    /**
     * The screen's state (`Display.STATE_DOZE`, `STATE_DOZE_SUSPEND`) and its brightness (1–255) while the watch
     * dozes. The first call – of this or of [dozeOff] – starts the dozing: until then the system keeps the screen as
     * it was.
     */
    protected fun doze(state: Int, brightness: Int) {
        dozeScreenState = state
        dozeScreenBrightness = brightness
        startDozing()
    }

    /** The watch dozes with its screen off. */
    protected fun dozeOff() = doze(Display.STATE_OFF, PowerManager.BRIGHTNESS_DEFAULT)
}
