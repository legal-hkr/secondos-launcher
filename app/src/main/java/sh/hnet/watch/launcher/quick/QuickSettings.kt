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

/** A radio's state as the quick settings show it (SPEC §3.6.2). */
enum class RadioState { OFF, TURNING_ON, ON, CONNECTED }

data class QuickState(
    val wifi: RadioState = RadioState.OFF,
    val bluetooth: RadioState = RadioState.OFF,
    val airplaneMode: Boolean = false,
    val batterySaver: Boolean = false,
    /** Battery saver can't be turned on while charging (the system turns it off on the charger). */
    val charging: Boolean = false,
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

/** A paired Bluetooth device in the Bluetooth screen (SPEC §3.6.5). */
data class PairedDevice(val address: String, val name: String, val kind: DeviceKind, val connected: Boolean)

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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> readNetworks()
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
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
        readWifi(null)
        readBluetooth()
        readAirplaneMode()
        _state.update { it.copy(batterySaver = power.isPowerSaveMode, charging = isCharging()) }
    }

    // Wi-Fi

    @Suppress("DEPRECATION") // NetworkInfo: the Android 11 way to the Wi-Fi network's state
    private fun readWifi(network: NetworkInfo?) {
        val radio = when (wifi.wifiState) {
            WifiManager.WIFI_STATE_ENABLING -> RadioState.TURNING_ON
            WifiManager.WIFI_STATE_ENABLED -> {
                val info = network ?: connectivity.allNetworks.mapNotNull { connectivity.getNetworkInfo(it) }
                    .firstOrNull { it.type == ConnectivityManager.TYPE_WIFI }
                when (info?.detailedState) {
                    NetworkInfo.DetailedState.CONNECTED -> RadioState.CONNECTED
                    NetworkInfo.DetailedState.CONNECTING, NetworkInfo.DetailedState.AUTHENTICATING,
                    NetworkInfo.DetailedState.OBTAINING_IPADDR -> RadioState.TURNING_ON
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
        wifi.setWifiEnabled(enabled)
    }

    /** Starts a scan; results arrive with SCAN_RESULTS_AVAILABLE_ACTION (the Wi-Fi screen, LOGIKA §14). */
    @Suppress("DEPRECATION") // startScan: throttled for apps since API 28, allowed for NETWORK_SETTINGS holders
    fun scan() {
        wifi.startScan()
        readNetworks()
    }

    @Suppress("DEPRECATION", "UNCHECKED_CAST") // WifiConfiguration, connectionInfo: Android 11's system API
    private fun readNetworks() {
        if (!wifi.isWifiEnabled) {
            _networks.value = emptyList()
            return
        }
        val saved = (callSystemApi(wifi, "getPrivilegedConfiguredNetworks", emptyArray()) as? List<WifiConfiguration>).orEmpty()
            .associateBy { it.SSID.trim('"') }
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
                    savedId = saved[ssid]?.networkId,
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
        "SAE" in capabilities && "PSK" !in capabilities -> SECURITY_SAE
        "PSK" in capabilities -> SECURITY_PSK
        "WEP" in capabilities -> SECURITY_WEP
        else -> null
    }

    /** Connects to a saved or open network (networks with a password are joined in Settings, SPEC §3.6.4). */
    @Suppress("DEPRECATION") // WifiConfiguration: the only way to describe a network to connect to on Android 11
    fun connect(network: WifiNetwork) {
        // WifiManager.ActionListener is a system API type (the listener passed is null)
        @SuppressLint("PrivateApi")
        val listener = Class.forName("android.net.wifi.WifiManager\$ActionListener")
        connectingSsid = network.ssid
        val id = network.savedId
        if (id != null) {
            callSystemApi(wifi, "connect", arrayOf(INT, listener), id, null)
        } else if (network.open || network.owe) {
            val config = WifiConfiguration().apply {
                SSID = "\"${network.ssid}\""
                if (network.owe) setSecurityParams(WifiConfiguration.SECURITY_TYPE_OWE) else allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            }
            callSystemApi(wifi, "connect", arrayOf(WifiConfiguration::class.java, listener), config, null)
        }
        readNetworks()
    }

    // Bluetooth

    private fun readBluetooth() {
        val adapter = bluetooth
        val radio = when (adapter?.state) {
            BluetoothAdapter.STATE_TURNING_ON -> RadioState.TURNING_ON
            BluetoothAdapter.STATE_ON -> if (adapter.bondedDevices.orEmpty().any { isConnected(it) }) RadioState.CONNECTED else RadioState.ON
            else -> RadioState.OFF
        }
        _state.update { it.copy(bluetooth = radio) }
    }

    @Suppress("DEPRECATION") // enable/disable: deprecated for apps since API 33, the system's way on Android 11
    fun setBluetooth(enabled: Boolean) {
        val adapter = bluetooth ?: return
        if (enabled) adapter.enable() else adapter.disable()
    }

    fun readDevices() {
        val adapter = bluetooth
        if (adapter == null || adapter.state != BluetoothAdapter.STATE_ON) {
            _devices.value = emptyList()
            return
        }
        _devices.value = adapter.bondedDevices.orEmpty()
            .map { PairedDevice(it.address, it.name ?: it.address, kind(it), isConnected(it)) }
            .sortedWith(compareByDescending<PairedDevice> { it.connected }.thenBy { it.name.lowercase() })
    }

    /** Connects or disconnects all the device's enabled profiles (BluetoothAdapter system API, Android 11). */
    fun toggleConnection(device: PairedDevice) {
        val adapter = bluetooth ?: return
        val target = adapter.getRemoteDevice(device.address)
        val name = if (device.connected) "disconnectAllEnabledProfiles" else "connectAllEnabledProfiles"
        callSystemApi(adapter, name, arrayOf(BluetoothDevice::class.java), target)
    }

    /** BluetoothDevice.isConnected (system API). */
    private fun isConnected(device: BluetoothDevice): Boolean = callSystemApi(device, "isConnected", emptyArray()) as? Boolean ?: false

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

    /** ConnectivityManager.setAirplaneMode (system API). Android's behavior: Wi-Fi and Bluetooth can come back on. */
    fun setAirplaneMode(enabled: Boolean) {
        callSystemApi(connectivity, "setAirplaneMode", arrayOf(BOOLEAN), enabled)
    }

    /** PowerManager.setPowerSaveModeEnabled (system API). */
    fun setBatterySaver(enabled: Boolean) {
        callSystemApi(power, "setPowerSaveModeEnabled", arrayOf(BOOLEAN), enabled)
    }

    private fun isCharging(): Boolean {
        val battery = ContextCompat.registerReceiver(context, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }
}

/** Android 11's `WifiConfiguration.SECURITY_TYPE_*` values Settings' `WIFI_CONNECT` takes (Settings SPEC §3.2.3). */
private const val SECURITY_WEP = 1
private const val SECURITY_PSK = 2
private const val SECURITY_SAE = 4
