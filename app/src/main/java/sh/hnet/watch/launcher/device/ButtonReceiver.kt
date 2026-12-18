package sh.hnet.watch.launcher.device

import android.app.KeyguardManager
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
        val position = app.profile.buttons[event.keyCode]
        Log.i(TAG, "Button ${KeyEvent.keyCodeToString(event.keyCode)} (${position ?: "not in the profile"})")
        val component = position?.let { app.buttons.value[it] } ?: return
        val entry = app.apps.apps.value.firstOrNull { it.component == component } ?: return
        // Read now: the lock may have come after the screen went off, with no broadcast (review)
        app.lock.refresh()
        val keyguardUp = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        when {
            // Needs the PIN: only the PIN, then the face (owner, 17 Dec 2026)
            app.lock.status.value.locked -> {
                Log.i(TAG, "Locked: the PIN only")
                toHome(context, HomeActivity.EXTRA_UNLOCK, true)
            }
            // Kept unlocked on the wrist, the keyguard still up (occluded by the face): an app started over it brings
            // AOSP's lock screen up instead (owner's test, 18 Dec 2026: "Blokada anulowana przez agenta zaufania", the
            // app only for a moment). The home dismisses the keyguard first – trusted, without the PIN – as the app
            // list does, then opens the app.
            keyguardUp -> {
                Log.i(TAG, "Keyguard up, trusted: through the home")
                toHome(context, HomeActivity.EXTRA_BUTTON, position.name)
            }
            !app.apps.open(entry, null) -> Log.w(TAG, "${component.flattenToShortString()} didn't open")
        }
    }
}

private fun toHome(context: Context, extra: String, value: Any) {
    val intent = Intent(context, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    when (value) {
        is Boolean -> intent.putExtra(extra, value)
        is String -> intent.putExtra(extra, value)
    }
    context.startActivity(intent)
}
