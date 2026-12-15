package sh.hnet.watch.launcher

import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import sh.hnet.watch.launcher.apps.AppRepository
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.device.PowerActions
import sh.hnet.watch.launcher.device.WakeController
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.device.disableSystemBars
import sh.hnet.watch.launcher.face.FaceHost
import sh.hnet.watch.launcher.notifications.Notifications
import sh.hnet.watch.launcher.quick.QuickSettings
import sh.hnet.watch.launcher.settings.LauncherSettings
import sh.hnet.watch.launcher.status.StatusRepository

/**
 * The launcher's process is persistent (LOGIKA §1): it starts with the system and lives as long as the watch runs,
 * so the face host, the wrist sensor and the state for the marks belong to it, not to an activity.
 */
class LauncherApplication : Application() {
    /** A failure in the launcher's work is logged, never fatal: the process is the watch's only UI. */
    val scope = MainScope() + CoroutineExceptionHandler { _, e -> Log.e("Launcher", "Unhandled", e) }
    lateinit var profile: DeviceProfile
        private set
    lateinit var settings: LauncherSettings
        private set
    lateinit var faceHost: FaceHost
        private set
    lateinit var status: StatusRepository
        private set
    lateinit var apps: AppRepository
        private set
    lateinit var wake: WakeController
        private set
    lateinit var quick: QuickSettings
        private set
    lateinit var notifications: Notifications
        private set
    lateinit var power: PowerActions
        private set

    /** The app in front when the screen went off. */
    private var topAtSleep: String? = null

    /** The package of the task in front (getRunningTasks: deprecated for apps, a system app sees every task). */
    @Suppress("DEPRECATION")
    private fun topPackage(): String? = try {
        getSystemService(ActivityManager::class.java).getRunningTasks(1).firstOrNull()?.topActivity?.packageName
    } catch (e: Exception) {
        null
    }

    /** The home activity is in front (resumed). */
    @Volatile
    var homeInFront = false

    override fun onCreate() {
        super.onCreate()
        disableSystemBars(this)
        profile = DeviceProfile.load(this)
        settings = LauncherSettings(this, profile)
        faceHost = FaceHost(this, scope, settings, profile)
        status = StatusRepository(this).also { it.start() }
        apps = AppRepository(this, profile).also { it.start() }
        wake = WakeController(this, profile).also { it.start() }
        quick = QuickSettings(this).also { it.start() }
        notifications = Notifications(this)
        power = PowerActions(this)
        // The process may start before the storage is unlocked (the black wallpaper is direct boot aware): the
        // launcher's settings live in credential-protected storage, so the face host starts once it's unlocked
        // Listening first, then checking: an unlock in between is not missed (start() runs once)
        val unlocked = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                unregisterReceiver(this)
                faceHost.start()
            }
        }
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (getSystemService(UserManager::class.java).isUserUnlocked) faceHost.start()
        scope.launch {
            // Waking after 30 s or more over another app: back to the face (SPEC §3.8)
            wake.wakes.collect { target ->
                // Only over the app the user left: an app that turned the screen on itself (an alarm, a call) or
                // came up while it was off stays in front
                val top = topPackage()
                if (target == WakeTarget.FACE && top != packageName && top == topAtSleep) {
                    try {
                        startActivity(
                            Intent(this@LauncherApplication, HomeActivity::class.java)
                                // The screen is just coming on: no closing animation of the app left
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                .putExtra(HomeActivity.EXTRA_TO_FACE, true),
                        )
                    } catch (e: Exception) {
                        Log.w("Launcher", "Face not brought back", e)
                    }
                }
            }
        }
        scope.launch {
            wake.screenOn.collect { on -> if (!on) topAtSleep = topPackage() }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The language may have changed: the A–Z order follows it
        apps.reload()
    }
}
