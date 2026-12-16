package sh.hnet.watch.launcher.system

import android.provider.Settings

/** Settings whose keys Android 11 keeps hidden, from the framework (checked by the compiler). */
object SettingKeys {
    /** Automatic brightness's adjustment, −1 to 1 (`System`; `DisplayPowerController` follows it): Settings' Display and quick settings move it alike (Settings SPEC §3.3, §9 #5). */
    const val AUTO_BRIGHTNESS_ADJUSTMENT = Settings.System.SCREEN_AUTO_BRIGHTNESS_ADJ
}
