package sh.hnet.watch.launcher.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import sh.hnet.watch.launcher.LauncherApplication

private const val TAG = "ButtonReceiver"

/** Intent.ACTION_GLOBAL_BUTTON (not in the public SDK) */
private const val ACTION_GLOBAL_BUTTON = "android.intent.action.GLOBAL_BUTTON"

/**
 * The buttons beside the crown, whatever is on screen: SecondOS's global_keys.xml sends them here as
 * ACTION_GLOBAL_BUTTON (LOGIKA §8). A button starts the app assigned to it; unassigned, it does nothing (owner's
 * decision). Stage 1: nothing is assigned yet.
 */
class ButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_GLOBAL_BUTTON) return
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return
        val profile = (context.applicationContext as LauncherApplication).profile
        val position = profile.buttons[event.keyCode]
        Log.i(TAG, "Button ${KeyEvent.keyCodeToString(event.keyCode)} (${position ?: "not in the profile"})")
    }
}
