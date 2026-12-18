package sh.hnet.watch.launcher.system

import android.app.trust.TrustManager
import android.content.Context
import android.os.UserHandle

/**
 * Whether the watch is trusted (worn, and unlocked on the wrist), as SystemUI follows it (`KeyguardUpdateMonitor`):
 * `TrustManager`'s listener (hidden; `TRUST_LISTENER`, signature). The launcher needs it for one thing, to know the
 * moments the watch locks, which Android 11 doesn't report (`LockState`). The system reports the current state at once
 * on registering, then every change.
 */
class TrustFollower(context: Context, private val onTrust: (Boolean) -> Unit) {
    private val manager = context.getSystemService(TrustManager::class.java)

    fun start() {
        manager.registerTrustListener(TrustChanges(UserHandle.myUserId(), onTrust))
    }
}

/** The listener (a system-only interface: kept by name in the app's R8 rules). */
class TrustChanges(private val user: Int, private val onTrust: (Boolean) -> Unit) : TrustManager.TrustListener {
    override fun onTrustChanged(enabled: Boolean, userId: Int, flags: Int) {
        if (userId == user) onTrust(enabled)
    }

    override fun onTrustManagedChanged(enabled: Boolean, userId: Int) = Unit

    override fun onTrustError(message: CharSequence) = Unit
}
