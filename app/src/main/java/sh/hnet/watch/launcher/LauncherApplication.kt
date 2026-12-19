package sh.hnet.watch.launcher

import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import sh.hnet.watch.launcher.apps.AppRepository
import sh.hnet.watch.launcher.device.ButtonPosition
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.device.PhoneConnection
import sh.hnet.watch.launcher.device.PowerActions
import sh.hnet.watch.launcher.device.TouchToWake
import sh.hnet.watch.launcher.device.WakeController
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.face.FaceHost
import sh.hnet.watch.launcher.face.FacePictures
import sh.hnet.watch.launcher.face.FacesProvider
import sh.hnet.watch.launcher.lock.LockState
import sh.hnet.watch.launcher.media.Playback
import sh.hnet.watch.launcher.notifications.Notifications
import sh.hnet.watch.launcher.quick.QuickSettings
import sh.hnet.watch.launcher.settings.LauncherOption
import sh.hnet.watch.launcher.settings.LauncherOptions
import sh.hnet.watch.launcher.settings.LauncherSettings
import sh.hnet.watch.launcher.status.StatusRepository
import sh.hnet.watch.launcher.system.SettingKeys
import sh.hnet.watch.launcher.system.disableSystemBars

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
    lateinit var options: LauncherOptions
        private set
    lateinit var quick: QuickSettings
        private set
    lateinit var notifications: Notifications
        private set
    lateinit var power: PowerActions
        private set
    lateinit var lock: LockState
        private set
    lateinit var phone: PhoneConnection
        private set
    lateinit var playback: Playback
        private set
    lateinit var touch: TouchToWake
        private set

    /** The faces' pictures for the phone (FacesProvider); null until the watch is unlocked. */
    @Volatile var facePictures: FacePictures? = null
        private set

    private val _optionValues = MutableStateFlow<Map<LauncherOption, Boolean>?>(null)

    /** The options as last read (null until the storage is unlocked): the options page starts with them, no blank frame. */
    val optionValues: StateFlow<Map<LauncherOption, Boolean>?> = _optionValues.asStateFlow()

    private val _buttons = MutableStateFlow<Map<ButtonPosition, ComponentName>>(emptyMap())

    /** Each button's app (LOGIKA §22), known once the storage is unlocked; until then the buttons do nothing. */
    val buttons: StateFlow<Map<ButtonPosition, ComponentName>> = _buttons.asStateFlow()

    /** The activity in front when the screen went off. */
    private var topAtSleep: ComponentName? = null

    /**
     * The activity in front (getRunningTasks: deprecated for apps, a system app sees every task). An activity, not a
     * package: the options page is the launcher's but runs over Settings, and counts as another app (review).
     */
    @Suppress("DEPRECATION")
    private fun topActivity(): ComponentName? = try {
        getSystemService(ActivityManager::class.java).getRunningTasks(1).firstOrNull()?.topActivity
    } catch (e: Exception) {
        null
    }

    private val homeActivity by lazy { ComponentName(this, HomeActivity::class.java) }

    /**
     * The playback screen stands in the face's place (watch link SPEC §4.2.5; owner, 18 Dec 2026): the option is on and
     * the playback that started wasn't left by the user. The options not read yet (the watch not unlocked since it
     * started): not shown.
     */
    fun playbackTakesFace(
        startedAt: Long = playback.startedAt.value,
        dismissedStart: Long = playback.dismissedStart.value,
        options: Map<LauncherOption, Boolean>? = optionValues.value,
        shown: Boolean = playback.info.value?.shownAt(SystemClock.elapsedRealtime()) == true,
    ): Boolean = options?.get(LauncherOption.PLAYBACK_AUTO_SHOW) == true && startedAt != 0L && startedAt != dismissedStart && shown

    private val _homeFront = MutableStateFlow(false)

    /** The home activity is in front (resumed), to follow. */
    val homeFront: StateFlow<Boolean> = _homeFront.asStateFlow()

    /** The home activity is in front (resumed). */
    var homeInFront: Boolean
        get() = _homeFront.value
        set(value) {
            _homeFront.value = value
        }

    override fun onCreate() {
        super.onCreate()
        // First: a touchscreen left off by a process that stopped comes back before anything else can fail (review)
        touch = TouchToWake(this, scope)
        disableSystemBars(this)
        profile = DeviceProfile.load(this)
        settings = LauncherSettings(this, profile)
        options = LauncherOptions(this)
        faceHost = FaceHost(this, scope, settings, profile)
        status = StatusRepository(this).also { it.start() }
        apps = AppRepository(this, profile).also { it.start() }
        wake = WakeController(this, profile).also { it.start() }
        quick = QuickSettings(this).also { it.start() }
        notifications = Notifications(this)
        phone = PhoneConnection(this, scope).also { it.start() }
        playback = Playback(this)
        power = PowerActions(this)
        lock = LockState(this).also { it.start() }
        // The process may start before the storage is unlocked (the black wallpaper is direct boot aware): the
        // launcher's settings live in credential-protected storage, so the face host starts once it's unlocked
        // Listening first, then checking: an unlock in between is not missed (start() runs once)
        val unlocked = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                unregisterReceiver(this)
                faceHost.start()
                followOptions()
            }
        }
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (getSystemService(UserManager::class.java).isUserUnlocked) {
            faceHost.start()
            followOptions()
        }
        scope.launch {
            // Waking after 30 s or more over another app: back to the face (SPEC §3.8); on a locked watch at once,
            // so the face, not the PIN pad over the app, shows the locked watch (LOGIKA-4 §5)
            wake.wakes.collect { target ->
                // Only over the app the user left: an app that turned the screen on itself (an alarm, a call) or
                // came up while it was off stays in front
                val top = topActivity()
                lock.refresh()
                if ((target == WakeTarget.FACE || lock.status.value.locked) && top != homeActivity && top == topAtSleep) bringFace()
            }
        }
        scope.launch {
            wake.screenOn.collect { on ->
                if (on) return@collect
                topAtSleep = topActivity()
            }
        }
        // The launcher shows when locked: as the watch locks, its screens above the face (the app list) close, or they
        // would show on a locked watch (LOGIKA-4 §5). Another app in front is left alone here – an alarm or a call
        // that will ring over the lock must not end behind the face; the waking above brings the face over the app
        // the user left. A trusted watch doesn't lock with its screen: it wakes where it was (SPEC §3.8).
        lock.locking = { if (topActivity() == homeActivity && getSystemService(UserManager::class.java).isUserUnlocked) bringFace() }
    }

    /**
     * The face in front, the launcher's screens above it closed ([HomeActivity.EXTRA_TO_FACE]). Not before the first run is over: until then Settings' first run is the home screen, and bringing the face would skip its steps (Settings LOGIKA-5a §3).
     */
    private fun bringFace() {
        if (Settings.Secure.getInt(contentResolver, SettingKeys.USER_SETUP_COMPLETE, 0) == 0) return
        try {
            startActivity(
                Intent(this, HomeActivity::class.java)
                    // The screen is coming on or going off: no closing animation of the app left
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(HomeActivity.EXTRA_TO_FACE, true),
            )
        } catch (e: Exception) {
            Log.w("Launcher", "Face not brought back", e)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The language may have changed: the A–Z order follows it
        apps.reload()
    }

    /**
     * The options live in credential-protected storage: read once the watch is unlocked (until then waking on wrist
     * raise stays on, its default), then followed – a change from the phone applies at once.
     */
    private fun followOptions() {
        scope.launch {
            options.values.collect { values ->
                _optionValues.value = values
                wake.setWristRaise(values.getValue(LauncherOption.WRIST_RAISE))
            }
        }
        touch.follow(options.values.map { it.getValue(LauncherOption.TAP_TO_WAKE) }, wake.screenOn)
        scope.launch { settings.buttons.collect { _buttons.value = it } }
        // The faces as the phone has them (FacesProvider): which is on the watch and how it fares, which the picker
        // shows, and – from the pictures themselves – how the running one looks
        if (facePictures == null) {
            facePictures = FacePictures(this, scope, faceHost) { contentResolver.notifyChange(FacesProvider.URI, null) }.also { it.start() }
            scope.launch {
                // Also when the running face says its settings, and when a style is kept for it (its editor, the phone):
                // the picture may stay as it was, and the phone follows the values (review)
                combine(faceHost.state, faceHost.failed, faceHost.look, faceHost.schema, settings.faceVisibility.distinctUntilChanged()) { _, _, _, _, _ -> }
                    .collect { contentResolver.notifyChange(FacesProvider.URI, null) }
            }
            // The face's own editor is over the home: once the home is in front again, the editor is gone, whatever it said
            scope.launch { homeFront.collect { front -> if (front) faceHost.editEnded() } }
        }
    }
}
