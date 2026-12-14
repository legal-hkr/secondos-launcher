package sh.hnet.watch.launcher.status

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the status marks show (SPEC §3.2.2). */
data class WatchStatus(
    /** Battery level, 0–100. */
    val batteryLevel: Int = 100,
    val charging: Boolean = false,
    val airplaneMode: Boolean = false,
    val doNotDisturb: Boolean = false,
    val batterySaver: Boolean = false,
)

/** The watch's state for the marks, kept current by the system's broadcasts and observers (no polling). */
class StatusRepository(private val context: Context) {
    private val _status = MutableStateFlow(WatchStatus())
    val status: StateFlow<WatchStatus> = _status.asStateFlow()

    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> onBattery(intent)
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> readDoNotDisturb()
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> readBatterySaver()
            }
        }
    }

    private val airplaneObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readAirplaneMode()
    }

    /** Starts listening; the launcher's process lives as long as the watch runs, so there is no stop. */
    fun start() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        // Sticky battery broadcast: the current state comes back at once
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)?.let { onBattery(it) }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, airplaneObserver)
        readAirplaneMode()
        readDoNotDisturb()
        readBatterySaver()
    }

    private fun onBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        _status.update { it.copy(batteryLevel = if (level >= 0 && scale > 0) level * 100 / scale else it.batteryLevel, charging = plugged) }
    }

    private fun readAirplaneMode() {
        val on = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        _status.update { it.copy(airplaneMode = on) }
    }

    private fun readDoNotDisturb() {
        val filter = notifications.currentInterruptionFilter
        _status.update { it.copy(doNotDisturb = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) }
    }

    private fun readBatterySaver() {
        _status.update { it.copy(batterySaver = power.isPowerSaveMode) }
    }
}
