package sh.hnet.watch.launcher.device

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Whether the watch is on a wrist: Android's own off-body sensor, in the variant that wakes the watch – a watch taken
 * off while it sleeps says so at once. It tells when that changes, and once when it is first listened to. A watch
 * without the sensor counts as worn.
 */
class Wrist(context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)

    /** Null until the sensor has spoken. */
    @Volatile
    var worn: Boolean? = null
        private set

    /** Called when the watch is put on or taken off (main thread). */
    var changed: (worn: Boolean) -> Unit = {}

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val now = event.values[0] != 0f
            if (now == worn) return
            worn = now
            changed(now)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    /** From the launcher's start on: its process lives as long as the watch runs, so there is no stop. */
    fun start() {
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true) ?: return
        sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }
}
