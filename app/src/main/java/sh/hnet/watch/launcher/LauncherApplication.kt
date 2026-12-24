package sh.hnet.watch.launcher

import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import sh.hnet.watch.launcher.ambient.AmbientDisplay
import sh.hnet.watch.launcher.ambient.Stays
import sh.hnet.watch.launcher.apps.AppRepository
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.cards.WearTiles
import sh.hnet.watch.launcher.device.ButtonPosition
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.device.PhoneConnection
import sh.hnet.watch.launcher.device.PowerActions
import sh.hnet.watch.launcher.device.TouchToWake
import sh.hnet.watch.launcher.device.WakeController
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.device.Wrist
import sh.hnet.watch.launcher.face.FaceHost
import sh.hnet.watch.launcher.face.FacePictures
import sh.hnet.watch.launcher.face.FacesProvider
import sh.hnet.watch.launcher.lock.LockState
import sh.hnet.watch.launcher.media.Playback
import sh.hnet.watch.launcher.notifications.Notifications
import sh.hnet.watch.launcher.notifications.Peeks
import sh.hnet.watch.launcher.quick.QuickSettings
import sh.hnet.watch.launcher.settings.LauncherOption
import sh.hnet.watch.launcher.settings.LauncherOptions
import sh.hnet.watch.launcher.settings.LauncherSettings
import sh.hnet.watch.launcher.status.StatusRepository
import sh.hnet.watch.launcher.system.SettingKeys
import sh.hnet.watch.launcher.system.disableSystemBars

/** The platform's activity that holds a dream's window (DreamService), in the dream's own package. */
private const val DREAM_ACTIVITY = "android.service.dreams.DreamActivity"

/**
 * The compatibility package's word that an app's source of data for faces has something new (it answers Wear's
 * update requests under Wear's home's name): the source's component and, when the app named them, the slots.
 */
private const val ACTION_SLOT_SOURCE_CHANGED = "sh.hnet.watch.launcher.action.SLOT_SOURCE_CHANGED"
private const val EXTRA_SOURCE = "sh.hnet.watch.launcher.extra.SOURCE"
private const val EXTRA_SOURCE_SLOTS = "sh.hnet.watch.launcher.extra.SOURCE_SLOTS"

/** … and its word that an app's tile has something new: the service that gives it. */
private const val ACTION_TILE_CHANGED = "sh.hnet.watch.launcher.action.TILE_CHANGED"
private const val EXTRA_TILE = "sh.hnet.watch.launcher.extra.TILE"
private const val PERMISSION_SLOT_SOURCES = "sh.hnet.watch.launcher.permission.SLOT_SOURCES"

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

    /** The preview of a new notification, over whatever is in front. */
    lateinit var peeks: Peeks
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

    /** Apps' tiles, for the cards beside the face. */
    lateinit var tiles: WearTiles
        private set

    /** Whether the watch is on a wrist. */
    lateinit var wrist: Wrist
        private set

    /** The always-on screen: the face on a sleeping watch. */
    lateinit var ambient: AmbientDisplay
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

    private val _cards = MutableStateFlow<List<Card>>(emptyList())

    /** The cards beside the face, in their order; none until the watch is unlocked. */
    val cards: StateFlow<List<Card>> = _cards.asStateFlow()

    /** The activity in front when the screen went off. */
    private var topAtSleep: ComponentName? = null

    /** The task in front (getRunningTasks: deprecated for apps, a system app sees every task). */
    @Suppress("DEPRECATION")
    fun topTask(): ActivityManager.RunningTaskInfo? = try {
        // Not the always-on screen's own window (ambient/AmbientDreamService): it lies over whatever was in front
        // while the watch sleeps, and what was in front is what is asked for
        getSystemService(ActivityManager::class.java).getRunningTasks(2).firstOrNull { it.topActivity?.className != DREAM_ACTIVITY }
    } catch (e: Exception) {
        null
    }

    /**
     * The activity in front. An activity, not a package: the options page is the launcher's but runs over Settings,
     * and counts as another app (review).
     */
    private fun topActivity(): ComponentName? = topTask()?.topActivity

    private val homeActivity by lazy { ComponentName(this, HomeActivity::class.java) }

    /** The playback screen has something to show: what is played, or was paused a moment ago. */
    val playbackShown: Boolean get() = playback.info.value?.shownAt(SystemClock.elapsedRealtime()) == true

    /**
     * The playback screen stands in the face's place (watch link SPEC §4.2.5; owner, 18 Dec 2026): the option is on and
     * the playback that started wasn't left by the user. The options not read yet (the watch not unlocked since it
     * started): not shown.
     */
    fun playbackTakesFace(
        startedAt: Long = playback.startedAt.value,
        dismissedStart: Long = playback.dismissedStart.value,
        options: Map<LauncherOption, Boolean>? = optionValues.value,
        shown: Boolean = playbackShown,
    ): Boolean = options?.get(LauncherOption.PLAYBACK_AUTO_SHOW) == true && startedAt != 0L && startedAt != dismissedStart && shown

    private val _homeFront = MutableStateFlow(false)

    /** The home activity is in front (resumed), to follow. */
    val homeFront: StateFlow<Boolean> = _homeFront.asStateFlow()

    /**
     * What the home shows that the always-on screen can leave as it is: the face and nothing over it, neither a screen
     * nor a panel, or the playback screen; null: anything else (kept by the home activity; main thread). With
     * [homeInFront] it is what is on the screen.
     */
    var homeStays: Stays?
        get() = _homeStays.value
        set(value) {
            _homeStays.value = value
        }
    private val _homeStays = MutableStateFlow<Stays?>(null)

    /** The face is what is on the screen now. */
    val faceInFront: Boolean get() = homeInFront && homeStays == Stays.FACE

    /** [faceInFront], to follow. */
    val faceInFrontNow: Flow<Boolean> get() = combine(_homeFront, _homeStays) { front, stays -> front && stays == Stays.FACE }

    /** The home is in front with something that can stay, to follow: something else may come in front of it while the watch sleeps. */
    val homeStaysNow: Flow<Boolean> get() = combine(_homeFront, _homeStays) { front, stays -> front && stays != null }

    /** What is on the screen now that the always-on screen leaves as it is (ambient/AmbientDreamService); null: nothing such. */
    fun staysInFront(): Stays? = if (homeInFront) homeStays else Stays.WORKOUT.takeIf { workoutInFront(topActivity()) }

    /** [Stays.WORKOUT], to follow while the watch sleeps: looked at whenever a workout begins or ends, the home comes in front, and with each minute of the always-on screen. */
    val workoutInFrontNow: Flow<Boolean>
        get() {
            val workouts = notifications.items.map { items -> items.filter { it.workout }.map { it.packageName } }.distinctUntilChanged()
            return combine(workouts, ambient.now, _homeFront) { _, _, _ -> workoutInFront(topActivity()) }
        }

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
        tiles = WearTiles(this, scope)
        power = PowerActions(this)
        lock = LockState(this).also { it.start() }
        wrist = Wrist(this).also { it.start() }
        ambient = AmbientDisplay(this, scope, faceHost, wrist, lock, profile)
        peeks = Peeks(this).also { it.start() }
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
                // The watch is awake: whatever the always-on screen left behind is over (its dream says so first)
                ambient.woke()
                faceIfShown(target)
                // What the face's slots show is as of now
                faceHost.fillSlots()
            }
        }
        // The face's slots: filled when the face is ready and whenever its settings change, the battery's as it goes
        scope.launch { faceHost.look.collect { faceHost.fillSlots() } }
        // … and when the face comes back in front on a watch that is awake: what apps give may have changed under
        // another screen (the steps' goal set in Zdrowie), and nobody was asked meanwhile (review)
        scope.launch { faceInFrontNow.distinctUntilChanged().collect { front -> if (front) faceHost.fillSlots() } }
        scope.launch { status.status.map { it.batteryLevel }.distinctUntilChanged().collect { faceHost.setBatteryLevel(it) } }
        // A slot's text that follows the time carries the time zone it was made in (review)
        val zone = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = faceHost.fillSlots()
        }
        ContextCompat.registerReceiver(this, zone, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        // An app's source of data for faces has something new: Wear's sources say so to Wear's home, which on
        // SecondOS is the compatibility package (secondos-vendor), and it passes the word on – only it may
        val sources = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val component = IntentCompat.getParcelableExtra(intent, EXTRA_SOURCE, ComponentName::class.java) ?: return
                faceHost.sourceChanged(component, intent.getIntArrayExtra(EXTRA_SOURCE_SLOTS)) { faceInFront }
            }
        }
        ContextCompat.registerReceiver(this, sources, IntentFilter(ACTION_SLOT_SOURCE_CHANGED), PERMISSION_SLOT_SOURCES, null, ContextCompat.RECEIVER_EXPORTED)
        // The same way: an app's tile has something new
        val tileChanges = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                tiles.changed(IntentCompat.getParcelableExtra(intent, EXTRA_TILE, ComponentName::class.java) ?: return)
            }
        }
        ContextCompat.registerReceiver(this, tileChanges, IntentFilter(ACTION_TILE_CHANGED), PERMISSION_SLOT_SOURCES, null, ContextCompat.RECEIVER_EXPORTED)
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

    /** The face in front if that is what a waking with [target] shows. */
    private fun faceIfShown(target: WakeTarget) {
        // Only over the app the user left: an app that turned the screen on itself (an alarm, a call) or came up
        // while it was off stays in front
        val top = topActivity()
        lock.refresh()
        if (top == homeActivity || top != topAtSleep) return
        if (lock.status.value.locked || target == WakeTarget.FACE && !workoutInFront(top)) bringFace()
    }

    /**
     * [top] shows a workout under way: it stays in front however long the watch slept, as on Wear OS (owner, 22 Dec
     * 2026). Its app says so twice: with the ongoing notification, and by declaring that nothing is to cover this very
     * screen (`android:immersive`). Not by what the activity in front asks for at the moment: waking from the always-on
     * screen, that tells of the dream's own window (review).
     */
    private fun workoutInFront(top: ComponentName?): Boolean {
        if (top == null || notifications.items.value.none { it.workout && it.packageName == top.packageName }) return false
        return try {
            packageManager.getActivityInfo(top, 0).flags and ActivityInfo.FLAG_IMMERSIVE != 0
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * The watch wakes from its always-on screen, whose window still covers what was in front: the face comes up under
     * it now, if this waking shows the face, before the system's broadcast says the screen is on – the app left at
     * sleep isn't seen in between (review). The broadcast finds the face in front then, and does nothing more.
     */
    fun faceIfWakingShowsIt() {
        val target = wake.target()
        if (topActivity() != homeActivity) return faceIfShown(target)
        // The home itself was in front, with a card or a screen of its own: it puts that away
        lock.refresh()
        _homeWakes.tryEmit(target)
    }

    private val _homeWakes = MutableSharedFlow<WakeTarget>(extraBufferCapacity = 1)

    /** A waking told to the home while the always-on screen's window still covers it ([faceIfWakingShowsIt]). */
    val homeWakes: SharedFlow<WakeTarget> = _homeWakes.asSharedFlow()

    /**
     * The face in front, the launcher's screens above it closed ([HomeActivity.EXTRA_TO_FACE]). Not before the first run is over: until then Settings' first run is the home screen, and bringing the face would skip its steps (Settings LOGIKA-5a §3).
     */
    fun bringFace() {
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
        // The language may have changed: the A–Z order follows it, and the words in the face's slots
        apps.reload()
        faceHost.fillSlots()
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
        // The cards: Zdrowie's day and the player (choosing and ordering them comes with its design, LOGIKA §41)
        scope.launch {
            val health = ComponentName.unflattenFromString(getString(R.string.config_healthTile))
            apps.apps.collect { _cards.value = listOfNotNull(health?.takeIf(tiles::offered)?.let(Card::Tile), Card.Player) }
        }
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
