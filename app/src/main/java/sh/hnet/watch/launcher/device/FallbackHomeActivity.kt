package sh.hnet.watch.launcher.device

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import androidx.core.content.ContextCompat

/**
 * The home screen until the storage is unlocked (AOSP's `FallbackHome`, which lived in AOSP's Settings, removed from SecondOS): the launcher's home isn't direct boot aware, and without a home Android never ends the boot animation – which is what unlocks a watch with no screen lock (`ActivityManagerService.finishBooting`). Lowest priority, direct boot aware, nothing drawn (the blank wallpaper shows through); once the user is unlocked and the real home resolves, it finishes and Android shows the face.
 */
class FallbackHomeActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = maybeFinish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        maybeFinish()
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(unlocked)
        handler.removeCallbacksAndMessages(null)
    }

    private fun maybeFinish() {
        if (!getSystemService(UserManager::class.java).isUserUnlocked) return
        @Suppress("DEPRECATION") // resolveActivity(Intent, int): its API 33 flags overload doesn't exist on Android 11
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        if (home?.activityInfo?.name == javaClass.name) {
            // Unlocked, but the real home doesn't resolve yet: as AOSP's, ask again shortly
            handler.postDelayed(::maybeFinish, RETRY_MS)
        } else {
            finish()
        }
    }

    private companion object {
        const val RETRY_MS = 500L
    }
}
