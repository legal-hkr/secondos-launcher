package sh.hnet.watch.launcher.system

import android.app.trust.TrustManager
import android.content.Context
import android.os.UserHandle

/**
 * Whether the keyguard can go without the PIN, as SystemUI follows it (`KeyguardUpdateMonitor`): `TrustManager`'s
 * listener (hidden; `TRUST_LISTENER`, signature), which reports trust after Android's extend-unlock rule – a trust
 * agent's grant while the keyguard shows counts only after the next PIN. `KeyguardManager.isDeviceLocked` doesn't apply
 * that rule (stage 4 review): a watch put on after being locked on a desk read as unlocked there while the keyguard
 * still asked for the PIN. The system reports the current state at once on registering, then every change.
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
