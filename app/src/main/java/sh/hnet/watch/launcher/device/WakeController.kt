package sh.hnet.watch.launcher.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.watch.launcher.system.Wake

private const val TAG = "WakeController"

/** Asleep at least this long, the watch wakes to the face (SPEC §3.8); shorter, to where it was. */
private const val BACK_TO_FACE_AFTER_MS = 30_000L

/** What the launcher does when the screen comes on. */
enum class WakeTarget { FACE, WHERE_IT_WAS }

/**
 * Waking and sleep (SPEC §3.8, LOGIKA §9): the wrist tilt wake-up sensor wakes the screen while it is off, the
 * charger wakes it for the charging ring, and each waking says whether to go back to the face.
 */
class WakeController(private val context: Context, private val profile: DeviceProfile) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var screenOffAt = 0L

    /** When the screen was last said to be on (uptime, ms); 0: on since the launcher started. */
    @Volatile
    private var screenOnAt = 0L

    private val _screenOn = MutableStateFlow(power.isInteractive)
    val screenOn: StateFlow<Boolean> = _screenOn.asStateFlow()

    private val _wakes = MutableSharedFlow<WakeTarget>(extraBufferCapacity = 1)
    /** One event per waking of the screen. */
    val wakes: SharedFlow<WakeTarget> = _wakes.asSharedFlow()

    private val _chargerConnected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** The charger was connected (the charging ring shows, SPEC §3.2.4). */
    val chargerConnected: SharedFlow<Unit> = _chargerConnected.asSharedFlow()

    private val wristListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!power.isInteractive) {
                Log.i(TAG, "Wrist raised: waking")
                Wake.byGesture(power)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffAt = SystemClock.elapsedRealtime()
                    _screenOn.value = false
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOnAt = SystemClock.uptimeMillis()
                    _screenOn.value = true
                    _wakes.tryEmit(target())
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    if (!power.isInteractive) Wake.byCharger(power)
                    _chargerConnected.tryEmit(Unit)
                }
            }
        }
    }

    /**
     * Whether a key that went down at [downTime] (uptime, ms) was pressed on a sleeping watch – the press that wakes
     * it: the screen isn't said to be on yet, or was said so only after the key went down. The second half matters:
     * the press and the news of the waking reach the launcher in either order (review).
     */
    fun pressedAsleep(downTime: Long): Boolean = !_screenOn.value || downTime <= screenOnAt

    /**
     * What a waking now shows (SPEC §3.8): after a sleep of thirty seconds or more the face, sooner the screen that
     * was in front. Also for whoever knows of the waking before the system's broadcast says it (the always-on
     * screen's dream).
     */
    fun target(): WakeTarget =
        if (screenOffAt == 0L || SystemClock.elapsedRealtime() - screenOffAt >= BACK_TO_FACE_AFTER_MS) WakeTarget.FACE else WakeTarget.WHERE_IT_WAS

    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        setWristRaise(true)
    }

    /** Wake on wrist raise (an option from stage 3, on by default). */
    fun setWristRaise(enabled: Boolean) {
        val type = profile.wristTiltSensorType ?: return
        val sensor = sensors.getDefaultSensor(type, true)
        if (sensor == null) {
            Log.w(TAG, "No wrist tilt sensor (type $type)")
            return
        }
        if (enabled) {
            // A wake-up sensor: its events wake the processor while the screen is off
            sensors.registerListener(wristListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        } else {
            sensors.unregisterListener(wristListener)
        }
    }
}
