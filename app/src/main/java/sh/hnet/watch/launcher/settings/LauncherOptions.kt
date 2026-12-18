package sh.hnet.watch.launcher.settings

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.optionsStore by preferencesDataStore("options")

/**
 * The launcher's options that the phone can set too (bridge LOGIKA-2 §8): the launcher keeps them; the bridge reads
 * and changes them through [OptionsProvider]. Each is a switch with its default. More join with the launcher's own
 * options page (SPEC §3.9) and the bridge's stages (the playback screen's auto-show, stage 3).
 */
enum class LauncherOption(val key: String, val default: Boolean) {
    /** Waking on wrist raise (SPEC §3.8). */
    WRIST_RAISE("wrist_raise", true),

    /** Waking by a touch on the screen (LOGIKA §24, D59): on by default, as the panel already wakes on touch. */
    TAP_TO_WAKE("tap_to_wake", true),

    /** The playback screen appears by itself when the playback starts (watch link SPEC §4.2.5). */
    PLAYBACK_AUTO_SHOW("media_auto_show", true),
    ;

    internal val preference: Preferences.Key<Boolean> get() = booleanPreferencesKey(key)

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

class LauncherOptions(private val context: Context) {
    val values: Flow<Map<LauncherOption, Boolean>> = context.optionsStore.data.map { prefs ->
        LauncherOption.entries.associateWith { prefs[it.preference] ?: it.default }
    }

    suspend fun now(): Map<LauncherOption, Boolean> = values.first()

    suspend fun set(option: LauncherOption, value: Boolean) {
        context.optionsStore.edit { it[option.preference] = value }
        // The bridge follows the change, from the watch or from the phone
        context.contentResolver.notifyChange(OptionsProvider.URI, null)
    }

    companion object {
        const val AUTHORITY = "sh.hnet.watch.launcher.options"
    }
}

/** The provider's address, for change notifications. */
internal val optionsUri: Uri = "content://${LauncherOptions.AUTHORITY}/".toUri()
