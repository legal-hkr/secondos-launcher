package sh.hnet.watch.launcher.ambient

import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.device.Wrist
import sh.hnet.watch.launcher.face.FaceHost
import sh.hnet.watch.launcher.lock.LockState
import sh.hnet.watch.launcher.system.SettingKeys

private const val TAG = "AmbientDisplay"

/** The longest the watch is kept awake for one frame: whatever goes wrong, it sleeps again. */
private const val AWAKE_MS = 5000L

/** How far from the minute its alarm may fire where the exact moment isn't allowed (Android 12 and later). */
private const val WINDOW_MS = 5000L

/**
 * The always-on screen ("Zawsze włączony ekran"; LOGIKA §28–§29): while the watch sleeps the face stays on the screen
 * in its ambient look, dim, and draws once a minute. Android's own arrangement for it: the watch dozes, the launcher's
 * dream ([AmbientDreamService]) asks for the screen's low-power state, and between two minutes the processor sleeps
 * with the screen holding its picture.
 *
 * The dream is the [Screen]. What is done when is [AmbientCourse]; this is the Android side of it: the face
 * ([FaceHost.setAmbient], [FaceHost.tick]), an alarm that wakes the watch at each minute, a wake lock for the moment a
 * frame takes – the face draws in its own process, after the alarm is over –, the light sensor for the brightness (the
 * watch's own curve for it, from its profile), the wrist. Everything here runs on the main thread.
 *
 * Known: an alarm can't be set nearer than five seconds, so a watch that goes to sleep in a minute's last seconds shows
 * the minute before for that long.
 */
class AmbientDisplay(
    private val context: Context,
    private val scope: CoroutineScope,
    private val faceHost: FaceHost,
    private val wrist: Wrist,
    private val lock: LockState,
    private val profile: DeviceProfile,
) : AmbientCourse.Out {
    /** The dream, as far as the screen goes. */
    interface Screen {
        /** The screen in its low-power state, the one it can be drawn to, at [brightness] (1–255). */
        fun draw(brightness: Int)

        /** The screen keeps its picture and may be left alone, at [brightness]. */
        fun rest(brightness: Int)

        /** The screen off, the watch still asleep. */
        fun off()
    }

    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val lightSensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val handler = Handler(Looper.getMainLooper())
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sh.hnet.watch.launcher:ambient").apply { setReferenceCounted(false) }

    private val course = AmbientCourse(this, ::shows) { AmbientRule.brightness(lux, profile.ambientLevels, profile.ambientBrightness) }

    private val _now = MutableStateFlow(LocalDateTime.now())

    /**
     * The minute the always-on screen shows, for what the launcher draws there itself (its own face): moved with each
     * frame – the system's minute broadcast doesn't wake a sleeping watch.
     */
    val now: StateFlow<LocalDateTime> = _now.asStateFlow()

    private val _active = MutableStateFlow(false)

    /**
     * The face is in its ambient look, the watch asleep with its screen always on (or, later in that sleep, off):
     * for the home screen, which is what shows the face where no window was put over it – it draws nothing of its
     * own over the face then, and its own face in the ambient look.
     */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** The dream whose sleep this is; null between two. */
    private var screen: Screen? = null
    private var resting: Job? = null
    private var measuring = false

    /** The light as last measured in this sleep; null: not yet. */
    private var lux: Float? = null

    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            lux = event.values[0]
            course.measured()
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    private val minute = AlarmManager.OnAlarmListener { course.minute() }

    /** The clock or its zone was set while the face shows the time: a frame now, and the next at the new minute. */
    private val clockSet = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            course.minute()
        }
    }

    /**
     * Whether the face stays on the screen now, as the watch goes to sleep ([AmbientRule.shows]). A watch with a PIN
     * that isn't trusted on the wrist locks as it sleeps – a moment after this is asked – and counts as locked.
     */
    fun shows(): Boolean = users.isUserUnlocked && AmbientRule.shows(
        alwaysOn = Settings.Secure.getInt(context.contentResolver, SettingKeys.ALWAYS_ON, 0) == 1,
        // Not known yet: as worn – a watch that has just started is on its way to a wrist
        worn = wrist.worn != false,
        batterySaver = power.isPowerSaveMode,
        locked = keyguard.isKeyguardLocked || lock.locksWithScreen,
    )

    /** The watch went to sleep with the face to stay – or, [byApp], the app's screen that is in front: [screen] shows it from now until [end]. */
    fun begin(screen: Screen, byApp: Boolean = false) {
        val before = this.screen
        // Another dream's sleep that was never ended: over now, so this one begins anew and its screen is told what
        // to do – a dream that isn't would leave the screen on
        if (before != null && before !== screen) course.end()
        if (before == null) {
            lux = null
            wrist.changed = { worn -> if (!worn) course.off() }
            ContextCompat.registerReceiver(
                context,
                clockSet,
                IntentFilter().apply {
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        this.screen = screen
        course.begin(byApp)
    }

    /** The app's screen that [screen] left in front is over: the face stays from now on; whoever says so brings it in front. */
    fun face(screen: Screen) {
        if (this.screen === screen) course.face()
    }

    /**
     * The watch wakes, or [screen]'s dream is over for another reason: the face as it is when awake again. Said as
     * soon as the waking is known and again when the dream's window is gone; only the first counts.
     */
    fun end(screen: Screen) {
        if (this.screen !== screen) return
        course.end()
        this.screen = null
        wrist.changed = {}
        context.unregisterReceiver(clockSet)
    }

    /**
     * What [screen]'s sleep left on the screen can't stay: the face stayed there without a window over it, and
     * something came in front of it. The screen goes off until the watch wakes.
     */
    fun lost(screen: Screen) {
        if (this.screen === screen) course.off()
    }

    /**
     * The system says the watch woke: nothing of a sleep is left, whoever failed to say so – the dream normally has,
     * first. Only on a watch that is awake now: the news of one waking can arrive when the watch is asleep again,
     * and must not end that sleep's screen.
     */
    fun woke() {
        if (!power.isInteractive) return
        val screen = screen
        if (screen != null) {
            end(screen)
        } else if (_active.value) {
            Log.w(TAG, "Still ambient at waking")
            course.end()
        }
    }

    override fun draw(brightness: Int) {
        screen?.draw(brightness)
    }

    override fun rest(brightness: Int) {
        screen?.rest(brightness)
    }

    override fun off() {
        screen?.off()
    }

    override fun faceAmbient(on: Boolean) {
        _active.value = on
        faceHost.setAmbient(on)
    }

    override fun faceFrame() = faceHost.tick()

    override fun clock() {
        _now.value = LocalDateTime.now()
    }

    override fun awake(on: Boolean) {
        if (on) awake.acquire(AWAKE_MS) else if (awake.isHeld) awake.release()
    }

    /**
     * Not the sensor that wakes the watch, and listened to only around a frame: the sensor then starts anew for
     * whoever listens next – the system's automatic brightness, as the watch wakes – instead of handing over what it
     * read a minute ago (review).
     */
    override fun light(on: Boolean) {
        val sensor = lightSensor ?: return
        if (on == measuring) return
        measuring = on
        if (on) sensors.registerListener(lightListener, sensor, SensorManager.SENSOR_DELAY_NORMAL) else sensors.unregisterListener(lightListener)
    }

    override fun restAfter(ms: Long) {
        resting?.cancel()
        resting = scope.launch {
            delay(ms)
            course.rested()
        }
    }

    /** An alarm that wakes the watch, exact: the minute is what the screen is for. */
    override fun atNextMinute() {
        val at = SystemClock.elapsedRealtime() + AmbientRule.untilNextMinute(System.currentTimeMillis())
        try {
            // From Android 12 on the exact moment takes a permission that can be taken away: without it, within a
            // few seconds of it
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
                alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, WINDOW_MS, TAG, minute, handler)
            } else {
                alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, TAG, minute, handler)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Minute alarm not set", e)
        }
    }

    override fun cancel() {
        resting?.cancel()
        resting = null
        alarms.cancel(minute)
    }
}
