package sh.hnet.watch.launcher.system

import android.provider.Settings

/** Settings whose keys Android 11 keeps hidden, from the framework (checked by the compiler). */
object SettingKeys {
    /** Automatic brightness's adjustment, −1 to 1 (`System`; `DisplayPowerController` follows it): Settings' Display and quick settings move it alike (Settings SPEC §3.3, §9 #5). */
    const val AUTO_BRIGHTNESS_ADJUSTMENT = Settings.System.SCREEN_AUTO_BRIGHTNESS_ADJ

    /** Notifications on a locked watch at all (`Secure`, 0/1; SystemUI reads it with the default 1). */
    const val LOCK_SCREEN_SHOW_NOTIFICATIONS = Settings.Secure.LOCK_SCREEN_SHOW_NOTIFICATIONS

    /** Private notifications' content on a locked watch (`Secure`, 0/1; Settings' "Powiadomienia", default 0 on SecondOS). */
    const val LOCK_SCREEN_ALLOW_PRIVATE_NOTIFICATIONS = Settings.Secure.LOCK_SCREEN_ALLOW_PRIVATE_NOTIFICATIONS

    /** Silent notifications (importance below default) on a locked watch (`Secure`, 0/1; SystemUI's default 1). */
    const val LOCK_SCREEN_SHOW_SILENT_NOTIFICATIONS = Settings.Secure.LOCK_SCREEN_SHOW_SILENT_NOTIFICATIONS

    /** The first run is over (`Secure`, 0/1): Settings' first run is the home screen until then (Settings LOGIKA-5a). */
    const val USER_SETUP_COMPLETE = Settings.Secure.USER_SETUP_COMPLETE
}
