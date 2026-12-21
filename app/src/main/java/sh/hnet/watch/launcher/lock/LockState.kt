package sh.hnet.watch.launcher.lock

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.watch.launcher.notifications.LockscreenSettings
import sh.hnet.watch.launcher.system.SettingKeys
import sh.hnet.watch.launcher.system.TrustFollower

/** The watch as the locked face shows it (LOGIKA-4 §5, §6a). */
data class LockStatus(
    /** The keyguard is up, and asks for the PIN: the lock mark, notifications as a locked watch shows them. */
    val locked: Boolean = false,
    /** The lock screen's notification settings, read with the state. */
    val notifications: LockscreenSettings = LockscreenSettings(),
)

/**
 * Whether the watch is locked, the launcher's one answer to it: a PIN is set and the keyguard is up. On SecondOS a
 * keyguard that is up asks for the PIN – a watch trusted on the wrist has none (Settings LOGIKA-4 §12: Settings set
 * AOSP's keyguard so, SystemUI's `WatchLockPolicy` holds it).
 *
 * Android 11 has no keyguard state listener: the state is read again when the screen turns on, when the user gets past
 * the keyguard ([Intent.ACTION_USER_PRESENT]) and when the home resumes ([refresh]). The two moments the watch locks
 * are known without reading, and counted as locked at once: trust ends (Android locks then,
 * `LOCK_SCREEN_WHEN_TRUST_LOST`) and the screen goes off without trust (`WatchLockPolicy` locks then). [locking]
 * reports them, for the launcher's screens above the face to close.
 */
class LockState(private val context: Context) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val policy = context.getSystemService(DevicePolicyManager::class.java)

    private val _status = MutableStateFlow(LockStatus())
    val status: StateFlow<LockStatus> = _status.asStateFlow()

    /** Called when the watch locks (main thread). */
    var locking: () -> Unit = {}

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && !trusted) locked() else refresh()
        }
    }

    // Reported by the system on registering, then on each change (main thread: TrustManager's handler)
    private var trusted = false

    /** Starts listening; the launcher's process lives as long as the watch runs, so there is no stop. */
    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // Exported: USER_PRESENT comes from SystemUI's uid, which a ContextCompat not-exported receiver on API 30
        // doesn't get (as Bluetooth's broadcasts in QuickSettings); all three are protected, only the system sends them
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        TrustFollower(context) {
            val lost = trusted && !it
            trusted = it
            if (lost) locked() else refresh()
        }.start()
        refresh()
    }

    /** The watch locks now, the keyguard a moment behind: locked already, if a PIN is set. */
    private fun locked() {
        if (!secure) {
            refresh()
            return
        }
        _status.value = LockStatus(locked = true, notifications = readSettings())
        locking()
    }

    /** A PIN is set. */
    val secure: Boolean get() = keyguard.isDeviceSecure

    /**
     * The watch locks when its screen goes off: a PIN is set and the watch isn't trusted (on the wrist). For what is
     * decided as the watch goes to sleep, a moment before the lock comes (main thread).
     */
    val locksWithScreen: Boolean get() = secure && !trusted

    /** Reads the state again. */
    fun refresh() {
        _status.value = LockStatus(locked = keyguard.isKeyguardLocked && secure, notifications = readSettings())
    }

    /** As SystemUI reads them (`NotificationLockscreenUserManagerImpl`), a device admin's restrictions included. */
    private fun readSettings(): LockscreenSettings {
        val resolver = context.contentResolver
        val disabled = policy.getKeyguardDisabledFeatures(null)
        return LockscreenSettings(
            showNotifications = Settings.Secure.getInt(resolver, SettingKeys.LOCK_SCREEN_SHOW_NOTIFICATIONS, 1) != 0 &&
                disabled and DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS == 0,
            allowPrivate = Settings.Secure.getInt(resolver, SettingKeys.LOCK_SCREEN_ALLOW_PRIVATE_NOTIFICATIONS, 0) != 0 &&
                disabled and DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS == 0,
            showSilent = Settings.Secure.getInt(resolver, SettingKeys.LOCK_SCREEN_SHOW_SILENT_NOTIFICATIONS, 1) != 0,
        )
    }
}
