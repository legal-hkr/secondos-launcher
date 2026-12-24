package sh.hnet.watch.launcher.quick

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import sh.hnet.watch.launcher.system.Bluetooth
import sh.hnet.watch.launcher.system.Wifi
import sh.hnet.watch.launcher.system.setAirplaneMode
import sh.hnet.watch.launcher.system.setBatterySaver

/** A radio's state as the quick settings show it (SPEC §3.6.2): turning on or off from the tap until Android has it ([PendingSwitch]); Wi-Fi connecting to a network once on. */
enum class RadioState {
    OFF, TURNING_ON, TURNING_OFF, ON, CONNECTING, CONNECTED;

    /** The switch's position. */
    val on: Boolean get() = this != OFF && this != TURNING_OFF

    /** Android still turning it on or off: the switch waits, inactive. */
    val switching: Boolean get() = this == TURNING_ON || this == TURNING_OFF

    /** On and settled: its networks or devices can be listed. */
    val ready: Boolean get() = this == ON || this == CONNECTING || this == CONNECTED
}

data class QuickState(
    val wifi: RadioState = RadioState.OFF,
    val bluetooth: RadioState = RadioState.OFF,
    val airplaneMode: Boolean = false,
    val batterySaver: Boolean = false,
    /** Battery saver can't be turned on while charging (the system turns it off on the charger). */
    val charging: Boolean = false,
    /** Brightness is automatic (Settings' switch): there is no level to set then. */
    val automaticBrightness: Boolean = false,
)

/** A Wi-Fi network in the Wi-Fi screen (SPEC §3.6.4). */
data class WifiNetwork(
    val ssid: String,
    /** Signal level 0..3. */
    val level: Int,
    val connected: Boolean,
    val connecting: Boolean,
    /** Saved: its network id, null when not saved. */
    val savedId: Int?,
    val open: Boolean,
    /** OWE ("Enhanced Open"): encrypted without a password, joined here as an open one. */
    val owe: Boolean,
    /** For a network joined with a password in Settings (Settings SPEC §3.2.3): its `WifiConfiguration.SECURITY_TYPE_*`; null when open or not supported (enterprise). */
    val security: Int?,
)

/** A paired Bluetooth device in the Bluetooth screen (SPEC §3.6.5); [changingTo]: connecting (true) or disconnecting (false) since a tap, until Android has it. */
data class PairedDevice(val address: String, val name: String, val kind: DeviceKind, val connected: Boolean, val changingTo: Boolean? = null)

enum class DeviceKind { HEADPHONES, HEART_RATE, SPEAKER, WATCH, PHONE, OTHER }

/**
 * The quick settings' state and switches (LOGIKA §13–§14), from the system's broadcasts and observers, switched
 * with Android 11's system APIs. Several are deprecated for ordinary apps since API 29 (Wi-Fi switching, scanning,
 * WifiConfiguration) but are the only way on Android 11 and work for system apps; their uses say so.
 */
// A system app on Android 11: its permissions are granted at install (Bluetooth's runtime permissions came in API 31;
// NETWORK_SETTINGS lets scan results through without the location permission), so there is nothing to check
@SuppressLint("MissingPermission")
class QuickSettings(private val context: Context) {
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val bluetooth: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java).adapter
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    val brightness = Brightness(context)

    private val _state = MutableStateFlow(QuickState())
    val state: StateFlow<QuickState> = _state.asStateFlow()

    private val _networks = MutableStateFlow<List<WifiNetwork>>(emptyList())
    val networks: StateFlow<List<WifiNetwork>> = _networks.asStateFlow()

    private val _devices = MutableStateFlow<List<PairedDevice>>(emptyList())
    val devices: StateFlow<List<PairedDevice>> = _devices.asStateFlow()

    private var connectingSsid: String? = null

    private val wifiPower = PendingSwitch(SWITCH_TIMEOUT_MS) {
        readWifi(null)
        readNetworks()
    }
    private val bluetoothPower = PendingSwitch(SWITCH_TIMEOUT_MS) {
        readBluetooth()
        readDevices()
    }
    private val connection = PendingSwitch(CONNECT_TIMEOUT_MS) { readDevices() }
    private var connectionAddress: String? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                // Android looks for networks all day: only for whoever has their list open, which begins with a look of its own ([scan])
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> if (_networks.subscriptionCount.value > 0) readNetworks()
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val turning = setOf(WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING)
                    if (intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1) in turning || intent.getIntExtra(WifiManager.EXTRA_PREVIOUS_WIFI_STATE, -1) in turning) wifiPower.began()
                    readWifi(null)
                    readNetworks()
                }
                WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                    // The state in the intent itself: ConnectivityManager may not have caught up yet (NetworkInfo:
                    // deprecated for apps, what this Android 11 broadcast carries)
                    @Suppress("DEPRECATION")
                    readWifi(IntentCompat.getParcelableExtra(intent, WifiManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java))
                    readNetworks()
                }
                BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                        val turning = setOf(BluetoothAdapter.STATE_TURNING_ON, BluetoothAdapter.STATE_TURNING_OFF)
                        if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) in turning || intent.getIntExtra(BluetoothAdapter.EXTRA_PREVIOUS_STATE, -1) in turning) bluetoothPower.began()
                    }
                    readBluetooth()
                    readDevices()
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> _state.update { it.copy(batterySaver = power.isPowerSaveMode) }
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> _state.update { it.copy(charging = intent.action == Intent.ACTION_POWER_CONNECTED) }
            }
        }
    }

    private val airplaneObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readAirplaneMode()
    }

    private val brightnessObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readBrightnessMode()
    }

    fun start() {
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        // Exported: Bluetooth's broadcasts come from the Bluetooth app (its own uid), which a not-exported receiver
        // registered through ContextCompat on Android 11 (a permission only the launcher and the system hold) never
        // gets; all of these actions are protected, only the system may send them
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, airplaneObserver)
        context.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, brightnessObserver)
        readWifi(null)
        readBluetooth()
        readAirplaneMode()
        readBrightnessMode()
        _state.update { it.copy(batterySaver = power.isPowerSaveMode, charging = isCharging()) }
    }

    // Wi-Fi

    @Suppress("DEPRECATION") // NetworkInfo: the Android 11 way to the Wi-Fi network's state
    private fun readWifi(network: NetworkInfo?) {
        val changingTo = when (wifi.wifiState) {
            WifiManager.WIFI_STATE_ENABLING -> true
            WifiManager.WIFI_STATE_DISABLING -> false
            else -> null
        }
        wifiPower.report(if (changingTo != null) null else wifi.isWifiEnabled)
        // The way asked for here, else Android's own (a change from Settings)
        val toward = wifiPower.target ?: changingTo
        val radio = when {
            toward != null -> if (toward) RadioState.TURNING_ON else RadioState.TURNING_OFF
            wifi.wifiState == WifiManager.WIFI_STATE_ENABLED -> {
                val info = network ?: connectivity.allNetworks.mapNotNull { connectivity.getNetworkInfo(it) }
                    .firstOrNull { it.type == ConnectivityManager.TYPE_WIFI }
                when (info?.detailedState) {
                    NetworkInfo.DetailedState.CONNECTED -> RadioState.CONNECTED
                    NetworkInfo.DetailedState.CONNECTING, NetworkInfo.DetailedState.AUTHENTICATING,
                    NetworkInfo.DetailedState.OBTAINING_IPADDR -> RadioState.CONNECTING
                    // Connecting failed: "Connecting…" goes (a disconnection alone may be the old network's, on the
                    // way to the new one)
                    NetworkInfo.DetailedState.FAILED, NetworkInfo.DetailedState.BLOCKED -> {
                        connectingSsid = null
                        RadioState.ON
                    }
                    else -> RadioState.ON
                }
            }
            else -> RadioState.OFF
        }
        if (radio == RadioState.CONNECTED) connectingSsid = null
        _state.update { it.copy(wifi = radio) }
    }

    @Suppress("DEPRECATION") // setWifiEnabled: deprecated for apps since API 29, the system's way on Android 11
    fun setWifi(enabled: Boolean) {
        wifiPower.ask(enabled)
        if (!wifi.setWifiEnabled(enabled)) wifiPower.drop()
        readWifi(null)
    }

    /** Starts a scan; results arrive with SCAN_RESULTS_AVAILABLE_ACTION (the Wi-Fi screen, LOGIKA §14). */
    @Suppress("DEPRECATION") // startScan: throttled for apps since API 28, allowed for NETWORK_SETTINGS holders
    fun scan() {
        wifi.startScan()
        readNetworks()
    }

    @Suppress("DEPRECATION") // connectionInfo: deprecated from API 31, Android 11's way
    private fun readNetworks() {
        if (!wifi.isWifiEnabled) {
            _networks.value = emptyList()
            return
        }
        val saved = Wifi.saved(wifi).associate { it.SSID.trim('"') to it.networkId }
        val connectedSsid = wifi.connectionInfo?.ssid?.trim('"')?.takeIf { _state.value.wifi == RadioState.CONNECTED }
        val results: List<ScanResult> = wifi.scanResults
        _networks.value = results
            .filter { it.SSID.isNotEmpty() }
            .groupBy { it.SSID }
            .map { (ssid, sameName) ->
                val best = sameName.maxBy { it.level }
                WifiNetwork(
                    ssid = ssid,
                    level = WifiManager.calculateSignalLevel(best.level, 4).coerceIn(0, 3),
                    connected = ssid == connectedSsid,
                    connecting = ssid == connectingSsid && ssid != connectedSsid,
                    savedId = saved[ssid],
                    // Open: no security at all (OWE, "enhanced open", is encrypted: `owe`)
                    open = listOf("WEP", "PSK", "EAP", "SAE", "OWE").none { best.capabilities.contains(it) },
                    security = passwordSecurity(best.capabilities),
                    owe = "OWE" in best.capabilities && listOf("PSK", "SAE", "EAP", "WEP").none { best.capabilities.contains(it) },
                )
            }
            // Connected, saved, open, others; each by signal (SPEC §3.6.4)
            .sortedWith(compareByDescending<WifiNetwork> { it.connected }.thenByDescending { it.savedId != null }.thenByDescending { it.open }.thenByDescending { it.level })
    }

    /** Android 11's `WifiConfiguration.SECURITY_TYPE_*` of a network joined with a password: WPA3 only, WPA2 (and the WPA2/WPA3 transition), WEP; enterprise and the rest: none. */
    private fun passwordSecurity(capabilities: String): Int? = when {
        "EAP" in capabilities -> null
        "SAE" in capabilities && "PSK" !in capabilities -> Wifi.SECURITY_SAE
        "PSK" in capabilities -> Wifi.SECURITY_PSK
        "WEP" in capabilities -> Wifi.SECURITY_WEP
        else -> null
    }

    /** Connects to a saved or open network (networks with a password are joined in Settings, SPEC §3.6.4). */
    fun connect(network: WifiNetwork) {
        connectingSsid = network.ssid
        val id = network.savedId
        if (id != null) {
            Wifi.connect(wifi, id)
        } else if (network.open || network.owe) {
            Wifi.connectOpen(wifi, network.ssid, network.owe)
        }
        readNetworks()
    }

    // Bluetooth

    private fun readBluetooth() {
        val adapter = bluetooth
        val changingTo = when (adapter?.state) {
            BluetoothAdapter.STATE_TURNING_ON -> true
            BluetoothAdapter.STATE_TURNING_OFF -> false
            else -> null
        }
        bluetoothPower.report(if (changingTo != null) null else adapter?.isEnabled == true)
        val toward = bluetoothPower.target ?: changingTo
        val radio = when {
            toward != null -> if (toward) RadioState.TURNING_ON else RadioState.TURNING_OFF
            adapter?.state == BluetoothAdapter.STATE_ON -> if (adapter.bondedDevices.orEmpty().any { isConnected(it) }) RadioState.CONNECTED else RadioState.ON
            else -> RadioState.OFF
        }
        _state.update { it.copy(bluetooth = radio) }
    }

    @Suppress("DEPRECATION") // enable/disable: deprecated for apps since API 33, the system's way on Android 11
    fun setBluetooth(enabled: Boolean) {
        val adapter = bluetooth ?: return
        bluetoothPower.ask(enabled)
        if (!(if (enabled) adapter.enable() else adapter.disable())) bluetoothPower.drop()
        readBluetooth()
    }

    fun readDevices() {
        val adapter = bluetooth
        if (adapter == null || adapter.state != BluetoothAdapter.STATE_ON) {
            _devices.value = emptyList()
            return
        }
        _devices.value = adapter.bondedDevices.orEmpty()
            .map {
                val connected = isConnected(it)
                val changingTo = if (it.address == connectionAddress) {
                    connection.report(connected)
                    connection.target
                } else {
                    null
                }
                PairedDevice(it.address, it.name ?: it.address, kind(it), connected, changingTo)
            }
            .sortedWith(compareByDescending<PairedDevice> { it.connected }.thenBy { it.name.lowercase() })
    }

    /** Connects or disconnects all the device's enabled profiles (BluetoothAdapter system API, Android 11); "Łączenie…" until it is (owner, 16 Dec 2026). */
    fun toggleConnection(device: PairedDevice) {
        val adapter = bluetooth ?: return
        connectionAddress = device.address
        connection.ask(!device.connected)
        // Refused at once (review): no "Łączenie…" for nothing
        if (!Bluetooth.setConnected(adapter, adapter.getRemoteDevice(device.address), !device.connected)) connection.drop()
        readDevices()
    }

    private fun isConnected(device: BluetoothDevice): Boolean = Bluetooth.isConnected(device)

    private fun kind(device: BluetoothDevice): DeviceKind {
        val cls = device.bluetoothClass ?: return DeviceKind.OTHER
        return when (cls.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> when (cls.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO -> DeviceKind.SPEAKER
                else -> DeviceKind.HEADPHONES
            }
            BluetoothClass.Device.Major.HEALTH -> DeviceKind.HEART_RATE
            BluetoothClass.Device.Major.WEARABLE -> DeviceKind.WATCH
            BluetoothClass.Device.Major.PHONE -> DeviceKind.PHONE
            else -> DeviceKind.OTHER
        }
    }

    // Airplane mode, battery saver

    private fun readAirplaneMode() {
        val on = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        _state.update { it.copy(airplaneMode = on) }
    }

    private fun readBrightnessMode() {
        val automatic = brightness.automatic
        _state.update { it.copy(automaticBrightness = automatic) }
    }

    /** Airplane mode; Android's behavior: Wi-Fi and Bluetooth can come back on. */
    fun setAirplaneMode(enabled: Boolean) {
        setAirplaneMode(connectivity, enabled)
    }

    /** Battery saver. */
    fun setBatterySaver(enabled: Boolean) {
        setBatterySaver(power, enabled)
    }

    private fun isCharging(): Boolean {
        val battery = ContextCompat.registerReceiver(context, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    private companion object {
        /** Wi-Fi and Bluetooth turn on or off within seconds; a change that never began is given up after this. */
        const val SWITCH_TIMEOUT_MS = 20_000L

        /** A device that doesn't answer (out of reach, or with no audio profile, as a phone): given up after this. */
        const val CONNECT_TIMEOUT_MS = 15_000L
    }
}
