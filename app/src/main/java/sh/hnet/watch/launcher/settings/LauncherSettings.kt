package sh.hnet.watch.launcher.settings

import android.content.ComponentName
import android.content.Context
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.wear.watchface.style.UserStyleData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import sh.hnet.watch.launcher.device.ButtonPosition
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.face.FaceId

private val Context.dataStore by preferencesDataStore("launcher")

private val CURRENT_FACE = stringPreferencesKey("current_face")

/** Faces shown in the picker, on a watch whose profile names its default faces. */
private val VISIBLE_FACES = stringSetPreferencesKey("visible_faces")

/** Faces hidden from the picker, on a watch without a profile (every face shows by default, new ones too). */
private val HIDDEN_FACES = stringSetPreferencesKey("hidden_faces")

/** The cards beside the face in their order, a key a line (CardOrder); absent – nobody has changed them. */
private val CARDS = stringPreferencesKey("cards")

private const val STYLE_PREFIX = "face_style:"

private fun styleKey(face: FaceId.Live) = stringPreferencesKey(STYLE_PREFIX + face.encode())

/** The app a button opens (SPEC §3.9): its main activity's component; absent – "Brak", nothing. */
private fun buttonKey(position: ButtonPosition) = stringPreferencesKey("button:${position.name.lowercase()}")

/** Which faces the picker shows (SPEC §3.4.1). */
data class FaceVisibility(private val visible: Set<FaceId>?, private val hidden: Set<FaceId>) {
    fun isVisible(face: FaceId) = visible?.contains(face) ?: (face !in hidden)
}

/** The launcher's settings (stage 1: the current face, the faces in the picker, each face's style). */
class LauncherSettings(private val context: Context, private val profile: DeviceProfile) {

    /** The face chosen last, or null before the first choice (then the profile's default). */
    val currentFace: Flow<FaceId?> = context.dataStore.data.map { prefs -> prefs[CURRENT_FACE]?.let { FaceId.decode(it) } }

    val faceVisibility: Flow<FaceVisibility> = context.dataStore.data.map { prefs ->
        if (profile.showsAllFacesByDefault) {
            FaceVisibility(null, prefs[HIDDEN_FACES].decodeFaces())
        } else {
            FaceVisibility(prefs[VISIBLE_FACES]?.decodeFaces() ?: profile.defaultFaces.toSet(), emptySet())
        }
    }

    suspend fun currentFaceNow(): FaceId? = currentFace.first()

    /** Each button's app (LOGIKA §22); a button without one does nothing. */
    val buttons: Flow<Map<ButtonPosition, ComponentName>> = context.dataStore.data.map { prefs ->
        ButtonPosition.entries.mapNotNull { position ->
            prefs[buttonKey(position)]?.let { ComponentName.unflattenFromString(it) }?.let { position to it }
        }.toMap()
    }

    suspend fun setButton(position: ButtonPosition, app: ComponentName?) {
        context.dataStore.edit { prefs ->
            if (app == null) prefs.remove(buttonKey(position)) else prefs[buttonKey(position)] = app.flattenToString()
        }
        // The bridge follows the change, from the watch or from the phone (as the options' own, LauncherOptions.set)
        context.contentResolver.notifyChange(optionsUri, null)
    }

    /** The cards beside the face, by their keys, as they were last chosen; null before the first change. */
    suspend fun cards(): List<String>? = context.dataStore.data.first()[CARDS]?.lines()?.filter { it.isNotEmpty() }

    suspend fun setCards(keys: List<String>) {
        context.dataStore.edit { it[CARDS] = keys.joinToString("\n") }
    }

    suspend fun setCurrentFace(face: FaceId) {
        context.dataStore.edit { it[CURRENT_FACE] = face.encode() }
    }

    suspend fun setFaceVisible(face: FaceId, visible: Boolean) {
        context.dataStore.edit { prefs ->
            if (profile.showsAllFacesByDefault) {
                val hidden = prefs[HIDDEN_FACES].decodeFaces()
                prefs[HIDDEN_FACES] = (if (visible) hidden - face else hidden + face).encodeFaces()
            } else {
                val shown = prefs[VISIBLE_FACES]?.decodeFaces() ?: profile.defaultFaces.toSet()
                prefs[VISIBLE_FACES] = (if (visible) shown + face else shown - face).encodeFaces()
            }
        }
    }

    /**
     * A face's style as its editor last committed it. The host keeps it: once a host passes a style, a face built
     * with androidx.wear.watchface stops keeping its own (WatchFaceService.initStyleAndComplications).
     */
    suspend fun faceStyle(face: FaceId.Live): UserStyleData? =
        context.dataStore.data.first()[styleKey(face)]?.let { decodeStyle(it) }

    suspend fun setFaceStyle(face: FaceId.Live, style: UserStyleData) {
        context.dataStore.edit { it[styleKey(face)] = encodeStyle(style) }
    }

    /** No style is kept for [face] any more: it starts with its own choices, as one nobody has changed. */
    suspend fun clearFaceStyle(face: FaceId.Live) {
        context.dataStore.edit { it.remove(styleKey(face)) }
    }

    /** The styles kept, each by its face: of every face a person has changed, whichever is on the watch – what a backup of the watch takes. */
    suspend fun faceStyles(): Map<FaceId.Live, UserStyleData> = buildMap {
        context.dataStore.data.first().asMap().forEach { (key, value) ->
            if (!key.name.startsWith(STYLE_PREFIX)) return@forEach
            val face = FaceId.decode(key.name.removePrefix(STYLE_PREFIX)) as? FaceId.Live ?: return@forEach
            (value as? String)?.let(::decodeStyle)?.let { put(face, it) }
        }
    }

    private fun Set<String>?.decodeFaces(): Set<FaceId> = this?.mapNotNull { FaceId.decode(it) }?.toSet() ?: emptySet()

    private fun Set<FaceId>.encodeFaces(): Set<String> = map { it.encode() }.toSet()

    /** "key:value" pairs joined by commas, each part in Base64 (style ids and values are arbitrary). */
    private fun encodeStyle(style: UserStyleData): String =
        style.userStyleMap.entries.joinToString(",") { (key, value) -> "${b64(key.toByteArray())}:${b64(value)}" }

    private fun decodeStyle(value: String): UserStyleData? = runCatching {
        UserStyleData(
            value.split(',').filter { it.isNotEmpty() }.associate { pair ->
                val (key, data) = pair.split(':', limit = 2)
                String(unb64(key)) to unb64(data)
            },
        )
    }.getOrNull()

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun unb64(text: String) = Base64.decode(text, Base64.NO_WRAP)
}
