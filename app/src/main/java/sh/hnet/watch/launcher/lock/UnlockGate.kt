package sh.hnet.watch.launcher.lock

import android.app.Activity
import android.app.KeyguardManager

/**
 * What a locked watch does only after the PIN (owner's D35 B, 17 Dec 2026): the face, the lock mark, quick settings' switches, the notifications as a locked
 * watch shows them and the power menu need nothing; everything else runs through [run]. While the keyguard is showing
 * (occluded by the face, LOGIKA-4 §5) the action waits for its dismissal – the PIN pad, or nothing to enter when a
 * trust agent keeps the watch unlocked on the wrist – and runs on success only; cancelled or refused, nothing happens
 * but [run]'s `onCancelled`. A newer request replaces a waiting one (that one counts as cancelled).
 *
 * [keyguardShowing]: the keyguard is up, occluded or not (`KeyguardManager.isKeyguardLocked`); [requestDismiss]: asks
 * the system to dismiss it and reports the outcome once, on the main thread.
 */
class UnlockGate(
    private val keyguardShowing: () -> Boolean,
    private val requestDismiss: (onSucceeded: () -> Unit, onNotSucceeded: () -> Unit) -> Unit,
) {
    private class Request(val action: () -> Unit, val onCancelled: () -> Unit)

    private var waiting: Request? = null

    /** The keyguard is up: an action would wait for the PIN. */
    val locked: Boolean get() = keyguardShowing()

    /** Runs [action] now when the watch is unlocked, else after the keyguard is dismissed. */
    fun run(onCancelled: () -> Unit = {}, action: () -> Unit) {
        if (keyguardShowing()) afterUnlock(onCancelled, action) else action()
    }

    /** Asks for the keyguard's dismissal and runs [action] once it's gone. */
    fun afterUnlock(onCancelled: () -> Unit = {}, action: () -> Unit) {
        val request = Request(action, onCancelled)
        waiting?.onCancelled?.invoke()
        waiting = request
        requestDismiss(
            {
                if (waiting === request) {
                    waiting = null
                    request.action()
                }
            },
            {
                if (waiting === request) {
                    waiting = null
                    request.onCancelled()
                }
            },
        )
    }

    companion object {
        /** The gate of [activity], which shows when locked: Android's `requestDismissKeyguard` (the PIN pad of SecondOS's SystemUI). */
        fun of(activity: Activity): UnlockGate {
            val keyguard = activity.getSystemService(KeyguardManager::class.java)
            return UnlockGate(
                keyguardShowing = { keyguard.isKeyguardLocked },
                requestDismiss = { onSucceeded, onNotSucceeded ->
                    keyguard.requestDismissKeyguard(
                        activity,
                        object : KeyguardManager.KeyguardDismissCallback() {
                            override fun onDismissSucceeded() = onSucceeded()
                            override fun onDismissCancelled() = onNotSucceeded()
                            override fun onDismissError() = onNotSucceeded()
                        },
                    )
                },
            )
        }
    }
}
