package sh.hnet.watch.launcher.system

import android.app.ActivityTaskManager
import android.app.StatusBarManager
import android.app.WallpaperManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ComponentName
import android.content.Context
import android.hardware.input.InputManager
import android.net.ConnectivityManager
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice

private const val TAG = "SecondOSLauncher"

/*
 * The launcher's calls to Android 11's system and hidden API (owner's D16): typed, checked by the compiler against the
 * framework's headers, held under the permissions the launcher has as a privileged app signed with the platform key.
 * Each keeps the behavior it had: the face's wallpaper and the power menu's actions throw when refused (their callers
 * report it); quick settings' switches log it and report false (what they would switch stays as it is).
 */

/** A call whose refusal is logged and reported as false. */
private inline fun attempt(what: String, call: () -> Unit): Boolean = try {
    call()
    true
} catch (e: RuntimeException) {
    Log.e(TAG, "$what failed", e)
    false
}

/** The screen on, as by the wrist's gesture or the charger (`PowerManager.wakeUp`, hidden; `DEVICE_POWER`). */
object Wake {
    fun byGesture(power: PowerManager) = power.wakeUp(SystemClock.uptimeMillis(), PowerManager.WAKE_REASON_GESTURE, "sh.hnet.watch.launcher:wrist")

    fun byCharger(power: PowerManager) = power.wakeUp(SystemClock.uptimeMillis(), PowerManager.WAKE_REASON_PLUGGED_IN, "sh.hnet.watch.launcher:charger")
}

/** Power off without Android's own confirmation (`PowerManager.shutdown`, hidden; `REBOOT`): the power menu asked already. Throws when refused. */
fun shutdown(power: PowerManager) = power.shutdown(false, null, false)

/** Battery saver (system API, `DEVICE_POWER`). */
fun setBatterySaver(power: PowerManager, on: Boolean): Boolean = attempt("setPowerSaveModeEnabled") { power.setPowerSaveModeEnabled(on) }

/** Airplane mode (system API, `NETWORK_AIRPLANE_MODE`); Android's own behavior: Wi-Fi and Bluetooth can come back on. */
fun setAirplaneMode(connectivity: ConnectivityManager, on: Boolean): Boolean = attempt("setAirplaneMode") { connectivity.setAirplaneMode(on) }

/** A live wallpaper as the wallpaper (system API, `SET_WALLPAPER_COMPONENT`): how the face is hosted. Throws when refused. */
fun setWallpaper(context: Context, component: ComponentName) {
    WallpaperManager.getInstance(context).setWallpaperComponent(component)
}

/**
 * Turns off what AOSP's SystemUI would show over the watch (LOGIKA §11, variant B): its shade, icons and clock; with them quick settings, system icons and the notification shade (`StatusBarManager.disable`/`disable2`, hidden; `STATUS_BAR`). The flags last as long as the launcher's process, which is persistent.
 */
fun disableSystemBars(context: Context): Boolean = attempt("StatusBarManager.disable") {
    val manager = context.getSystemService(StatusBarManager::class.java) ?: return false
    manager.disable(
        // Not DISABLE_NOTIFICATION_ALERTS: with it Android plays no sound or vibration for any notification
        // (`NotificationManagerService.disableNotificationEffects`); heads-up is off by `def_heads_up_enabled`
        StatusBarManager.DISABLE_EXPAND or StatusBarManager.DISABLE_NOTIFICATION_ICONS or StatusBarManager.DISABLE_SYSTEM_INFO or StatusBarManager.DISABLE_CLOCK,
    )
    manager.disable2(StatusBarManager.DISABLE2_QUICK_SETTINGS or StatusBarManager.DISABLE2_SYSTEM_ICONS or StatusBarManager.DISABLE2_NOTIFICATION_SHADE)
}

/**
 * The activity in front asks not to be interrupted (`android:immersive`, `Activity.setImmersive`): Android's own mark
 * for it, which Wear OS honors too (`IActivityTaskManager.isTopActivityImmersive`, hidden; no permission).
 */
fun topActivityImmersive(): Boolean = try {
    ActivityTaskManager.getService().isTopActivityImmersive
} catch (e: RemoteException) {
    Log.e(TAG, "isTopActivityImmersive failed", e)
    false
}

/** Wi-Fi as quick settings use it (system API, `NETWORK_SETTINGS`): the saved networks and joining one. */
@Suppress("DEPRECATION") // WifiConfiguration: deprecated from API 29 for apps; Android 11's only description of a network to join
object Wifi {
    /** The saved networks, passwords included (`getPrivilegedConfiguredNetworks`). */
    fun saved(wifi: WifiManager): List<WifiConfiguration> = try {
        wifi.privilegedConfiguredNetworks.orEmpty()
    } catch (e: RuntimeException) {
        Log.e(TAG, "getPrivilegedConfiguredNetworks failed", e)
        emptyList()
    }

    /** Joins a saved network; no answer is awaited (the state broadcasts follow). */
    fun connect(wifi: WifiManager, networkId: Int): Boolean = attempt("connect") { wifi.connect(networkId, null) }

    /** Joins an open network, or an OWE ("Enhanced Open") one. */
    fun connectOpen(wifi: WifiManager, ssid: String, owe: Boolean): Boolean = attempt("connect") {
        val config = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (owe) setSecurityParams(WifiConfiguration.SECURITY_TYPE_OWE) else allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
        }
        wifi.connect(config, null)
    }

    /** `WifiConfiguration.SECURITY_TYPE_*` of the networks Settings' `WIFI_CONNECT` joins with a password (Settings SPEC §3.2.3). */
    const val SECURITY_WEP = WifiConfiguration.SECURITY_TYPE_WEP
    const val SECURITY_PSK = WifiConfiguration.SECURITY_TYPE_PSK
    const val SECURITY_SAE = WifiConfiguration.SECURITY_TYPE_SAE
}

/** Bluetooth devices' connection (system API, `BLUETOOTH_PRIVILEGED`). */
object Bluetooth {
    fun isConnected(device: BluetoothDevice): Boolean = device.isConnected

    /** Connects or disconnects every enabled profile of the device. */
    fun setConnected(adapter: BluetoothAdapter, device: BluetoothDevice, connected: Boolean): Boolean = attempt("connectAllEnabledProfiles") {
        if (connected) adapter.connectAllEnabledProfiles(device) else adapter.disconnectAllEnabledProfiles(device)
    }
}

/**
 * The built-in touchscreen as an input device, on and off – how Wear OS turns off waking by a touch (its
 * WearTouchMediator, LOGIKA §24): `InputManager.enableInputDevice`/`disableInputDevice` (hidden; `DISABLE_INPUT_DEVICE`,
 * signature). A disabled device sends nothing, so a touch neither wakes the screen nor reaches an app.
 */
object TouchInput {
    /** The built-in touchscreens' ids (`InputDevice.isExternal`, hidden). */
    fun builtIn(input: InputManager): List<Int> = input.inputDeviceIds.filter { id ->
        input.getInputDevice(id)?.let { !it.isExternal && it.supportsSource(InputDevice.SOURCE_TOUCHSCREEN) } == true
    }

    fun setEnabled(input: InputManager, id: Int, enabled: Boolean): Boolean = attempt(if (enabled) "enableInputDevice" else "disableInputDevice") {
        if (enabled) input.enableInputDevice(id) else input.disableInputDevice(id)
    }
}
