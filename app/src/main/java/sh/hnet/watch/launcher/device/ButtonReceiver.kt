package sh.hnet.watch.launcher.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import sh.hnet.watch.launcher.HomeActivity
import sh.hnet.watch.launcher.LauncherApplication

private const val TAG = "ButtonReceiver"

/** Intent.ACTION_GLOBAL_BUTTON (not in the public SDK) */
private const val ACTION_GLOBAL_BUTTON = "android.intent.action.GLOBAL_BUTTON"

/**
 * The buttons beside the crown, whatever is on screen: SecondOS's global_keys.xml sends them here as
 * ACTION_GLOBAL_BUTTON (LOGIKA §8). A button starts the app assigned to it (the options, LOGIKA §22); unassigned, or
 * its app gone, it does nothing (owner's decision). On a locked watch it only asks for the PIN, as the crown does
 * (owner, 17 Dec 2026: unlocking does nothing else).
 */
class ButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_GLOBAL_BUTTON) return
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return
        val app = context.applicationContext as LauncherApplication
        // A press on a sleeping watch wakes it and nothing more. With the screen off the system doesn't hand it on at
        // all; with the screen always on it does, as to whatever shows on a lit screen (review)
        if (app.wake.pressedAsleep(event.downTime)) return
        val position = app.profile.buttons[event.keyCode]
        Log.i(TAG, "Button ${KeyEvent.keyCodeToString(event.keyCode)} (${position ?: "not in the profile"})")
        val component = position?.let { app.buttons.value[it] } ?: return
        val entry = app.apps.apps.value.firstOrNull { it.component == component } ?: return
        // Read now: the lock may have come after the screen went off, with no broadcast (review)
        app.lock.refresh()
        when {
            // Only the PIN, then the face (owner, 17 Dec 2026)
            app.lock.status.value.locked -> {
                Log.i(TAG, "Locked: the PIN only")
                context.startActivity(Intent(context, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.EXTRA_UNLOCK, true))
            }
            !app.apps.open(entry, null) -> Log.w(TAG, "${component.flattenToShortString()} didn't open")
        }
    }
}
