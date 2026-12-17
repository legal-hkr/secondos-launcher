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
    /** The keyguard is up and asks for the PIN (not trusted on the wrist): the lock mark, notifications as a locked watch shows them. */
    val locked: Boolean = false,
    /** The lock screen's notification settings, read with the state. */
    val notifications: LockscreenSettings = LockscreenSettings(),
)

/**
 * Whether the watch is locked, for the face, as SystemUI decides it (`KeyguardUpdateMonitor`): the keyguard is up and
 * the PIN is needed to get past it – a watch kept unlocked on the wrist by a trust agent isn't locked. Trust as SystemUI
 * follows it ([TrustFollower]: after Android's extend-unlock rule, unlike `KeyguardManager.isDeviceLocked`, stage 4
 * review). Android 11 has no keyguard state listener: the state is read again on every trust change, when the screen
 * turns on or off, when the user gets past the keyguard ([Intent.ACTION_USER_PRESENT]) and when the home resumes
 * ([refresh]).
 */
class LockState(private val context: Context) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val policy = context.getSystemService(DevicePolicyManager::class.java)

    private val _status = MutableStateFlow(LockStatus())
    val status: StateFlow<LockStatus> = _status.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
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
        TrustFollower(context) { trusted = it; refresh() }.start()
        refresh()
    }

    /** A PIN is set: the keyguard locks the watch whenever the screen goes off. */
    val secure: Boolean get() = keyguard.isDeviceSecure

    /** Reads the state again. */
    fun refresh() {
        _status.value = LockStatus(locked = keyguard.isKeyguardLocked && keyguard.isDeviceSecure && !trusted, notifications = readSettings())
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
