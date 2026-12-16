package sh.hnet.watch.launcher.quick

import android.os.Handler
import android.os.Looper

/**
 * A switch Android carries out over seconds (owner's test, 16 Dec 2026: Bluetooth and Wi-Fi took seconds with nothing on screen, "the user doesn't know whether the tap failed or the system is working"; as Settings' `PendingSwitch`). From the tap it holds the position asked for, until Android reports that position, settles back after it began changing (the change failed), or [timeoutMs] pass with nothing (it never began; [onGiveUp] reads the state again). Bluetooth reports nothing for its first second: it starts its BLE layer first, still "off" to apps. Main thread only.
 */
internal class PendingSwitch(private val timeoutMs: Long, private val onGiveUp: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val giveUp = Runnable {
        target = null
        onGiveUp()
    }
    private var began = false

    /** The position asked for while Android carries it out, else null. */
    var target: Boolean? = null
        private set

    fun ask(on: Boolean) {
        began = false
        target = on
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, timeoutMs)
    }

    /** Android's broadcast told of a change under way (its state or the previous one turning): the change began, even if the live state read later is settled again. */
    fun began() {
        if (target != null) began = true
    }

    /** Android refused the change at once. */
    fun drop() {
        handler.removeCallbacks(giveUp)
        target = null
    }

    /** Android's state: [on] once settled, null while it changes. */
    fun report(on: Boolean?) {
        val target = target ?: return
        when {
            on == null -> began = true
            on == target || began -> drop()
        }
    }
}
