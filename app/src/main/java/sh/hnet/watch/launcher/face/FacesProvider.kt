package sh.hnet.watch.launcher.face

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.UserManager
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.watch.launcher.LauncherApplication

/**
 * The watch's faces for the phone link's bridge (`sh.hnet.watch.bridge`), behind the signature permission
 * `sh.hnet.watch.permission.FACES` (bridge LOGIKA-5 §8): what the face picker and "All faces" do on the watch, for
 * the phone to do. `call` only, no rows; nothing is said (null) before the watch is unlocked and the face host has
 * chosen its face (the launcher's settings are locked until then).
 *
 * - [METHOD_GET]: every face installed, a [Bundle] each in [EXTRA_FACES] – its [ID], [NAME], its [PICTURE]'s hash,
 *   whether the picker shows it ([VISIBLE]), whether it has settings to edit ([EDITABLE]) and whether it didn't start
 *   when last chosen ([FAILED]); the system's own face says so ([SYSTEM]) –, the [CURRENT] face's id (empty when that face is gone) and its [PHASE];
 * - [METHOD_SET]: the face named by the argument becomes the current one, as chosen in the picker, and is shown in
 *   the picker if it was hidden; not while the running face's own editor is open on the watch;
 * - [METHOD_VISIBLE]: the face named by the argument is shown in the picker or not ([VISIBLE] in the extras); the
 *   current face can't be hidden;
 * - [METHOD_PICTURE]: the picture named by the hash in the argument, as [BYTES] (WebP);
 * - [METHOD_STYLE]: the settings of the face named by the argument and their values ([FaceStyles]) – for the face
 *   that runs and has said them; an empty answer for any other;
 * - [METHOD_SET_STYLE]: the running face takes the [EXTRA_VALUES] of the extras at once, and keeps them; not while
 *   its own editor is open on the watch;
 * - [METHOD_PREVIEW]: the running face drawn with the [EXTRA_VALUES] of the extras in place of its own, nothing
 *   applied; the picture's hash in [PICTURE];
 * - [METHOD_KEPT_STYLES]: the styles kept for the faces installed, a [Bundle] each in [EXTRA_STYLES] – the face's
 *   [ID] and its [EXTRA_VALUES] as the face holds them ([FaceStyles.keptValues]) –, of every face a person has
 *   changed, whichever is on the watch: what a backup of the watch takes;
 * - [METHOD_SET_KEPT_STYLE]: the style kept for the face named by the argument becomes the [EXTRA_VALUES] of the
 *   extras – none of them: no style is kept, the face's own choices again. The running face takes it at once (not
 *   while its own editor is open on the watch), any other when it is next chosen.
 *
 * A change of any of it is told on [URI].
 */
class FacesProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = context?.applicationContext as? LauncherApplication ?: return null
        // There once the watch is unlocked – and the app itself has started: a call may come before that (review)
        val pictures = app.facePictures ?: return null
        if (!app.getSystemService(UserManager::class.java).isUserUnlocked) return null
        return when (method) {
            METHOD_GET -> {
                val state = app.faceHost.state.value
                if (state.pending) return null
                val visibility = runBlocking { app.settings.faceVisibility.first() }
                val failed = app.faceHost.failed.value
                // What the running face has said of its settings: whether it has any is known, not guessed from its editor
                val schema = app.faceHost.schema.value
                val faces = installedFaces(app)
                pictures.of(app.apps.reading)
                Bundle().apply {
                    putParcelableArrayList(
                        EXTRA_FACES,
                        ArrayList(
                            faces.map { face ->
                                Bundle().apply {
                                    putString(ID, face.id.encode())
                                    putString(NAME, face.name)
                                    pictures.hash(face.id)?.let { putString(PICTURE, it) }
                                    putBoolean(VISIBLE, visibility.isVisible(face.id))
                                    putBoolean(EDITABLE, if (schema?.first == face.id) FaceStyles.editable(schema.second) else face.hasEditor)
                                    putBoolean(FAILED, face.id in failed)
                                    putBoolean(SYSTEM, face.id == FaceId.Own)
                                }
                            },
                        ),
                    )
                    // A face that is gone while it was the current one (the own face draws in its place): no face is
                    putString(CURRENT, state.face.takeIf { face -> faces.any { it.id == face } }?.encode().orEmpty())
                    putString(
                        PHASE,
                        when (state) {
                            is FaceState.Running, FaceState.Own -> PHASE_RUNNING
                            is FaceState.Starting -> PHASE_STARTING
                            is FaceState.Failed -> PHASE_FAILED
                        },
                    )
                }
            }
            METHOD_SET -> {
                val face = installed(app, arg) ?: return null
                // The running face's editor is open on the watch: it would lose its face under its hands (review)
                if (app.faceHost.editing) return null
                // A face chosen from the phone is one of the user's faces: a hidden one is shown in the picker from now
                // on (faces SPEC §5.4; the watch's own picker can't choose a hidden face at all)
                runBlocking { if (!app.settings.faceVisibility.first().isVisible(face)) app.settings.setFaceVisible(face, true) }
                // The face host is the main thread's. The answer waits for the host to take the choice, so that the
                // faces read right after it say what was chosen – and for a face tried again, no longer that it
                // failed the time before (review)
                app.scope.launch { app.faceHost.select(face) }
                runBlocking { withTimeoutOrNull(TAKEN_MS) { app.faceHost.state.first { it.face == face && it !is FaceState.Failed } } }
                Bundle()
            }
            METHOD_VISIBLE -> {
                val face = installed(app, arg) ?: return null
                val visible = extras?.takeIf { it.containsKey(VISIBLE) }?.getBoolean(VISIBLE) ?: return null
                // As on the watch: the current face stays in the picker
                if (!visible && face == app.faceHost.state.value.face) return null
                runBlocking { app.settings.setFaceVisible(face, visible) }
                Bundle()
            }
            METHOD_PICTURE -> arg?.let { hash ->
                pictures.of(app.apps.reading)
                pictures.bytes(hash) ?: run {
                    // Asked right after the launcher started, before any reading of the faces: the pictures are made now
                    installedFaces(app).forEach { pictures.hash(it.id) }
                    pictures.bytes(hash)
                }
            }?.let { bytes -> Bundle().apply { putByteArray(BYTES, bytes) } }
            METHOD_STYLE -> {
                val face = installed(app, arg) as? FaceId.Live ?: return null
                val schema = app.faceHost.schema.value?.takeIf { it.first == face }?.second ?: return Bundle()
                val style = runBlocking { withTimeoutOrNull(STYLE_MS) { withContext(Dispatchers.Main) { app.faceHost.style(face) } } } ?: return Bundle()
                Bundle().apply {
                    // The settings are there, if none a person can change, once the face has said them: without them the answer has none
                    putParcelableArrayList(EXTRA_SETTINGS, FaceStyles.settings(schema) { key, icon -> pictures.icon(schema, key, icon) })
                    putParcelableArrayList(EXTRA_VALUES, FaceStyles.values(style))
                }
            }
            METHOD_SET_STYLE -> {
                val face = installed(app, arg) as? FaceId.Live ?: return null
                val values = extras?.let { BundleCompat.getParcelableArrayList(it, EXTRA_VALUES, Bundle::class.java) } ?: return null
                // The face host is the main thread's; the face is asked off it, in the host's own time – the answer waits
                // for the face to have taken the style, but not for ever (review)
                val set = runBlocking {
                    withTimeoutOrNull(STYLE_MS) {
                        withContext(Dispatchers.Main) { app.faceHost.style(face)?.let { FaceStyles.apply(it, values) }?.let { app.faceHost.setStyle(face, it) } }?.await()
                    }
                }
                if (set == true) Bundle() else null
            }
            METHOD_PREVIEW -> {
                val face = installed(app, arg) as? FaceId.Live ?: return null
                val values = extras?.let { BundleCompat.getParcelableArrayList(it, EXTRA_VALUES, Bundle::class.java) } ?: return null
                val bitmap = runBlocking {
                    withTimeoutOrNull(STYLE_MS) {
                        withContext(Dispatchers.Main) { app.faceHost.style(face)?.let { FaceStyles.apply(it, values) }?.let { app.faceHost.renderStyled(face, it) } }
                    }
                } ?: return null
                Bundle().apply { putString(PICTURE, pictures.preview(bitmap)) }
            }
            METHOD_KEPT_STYLES -> {
                val installed = installedFaces(app).map { it.id }.toSet()
                val kept = runBlocking { app.settings.faceStyles() }
                Bundle().apply {
                    putParcelableArrayList(
                        EXTRA_STYLES,
                        ArrayList(
                            kept.filterKeys { it in installed }.map { (face, style) ->
                                Bundle().apply {
                                    putString(ID, face.encode())
                                    putParcelableArrayList(EXTRA_VALUES, FaceStyles.keptValues(style))
                                }
                            },
                        ),
                    )
                }
            }
            METHOD_SET_KEPT_STYLE -> {
                val face = installed(app, arg) as? FaceId.Live ?: return null
                val values = extras?.let { BundleCompat.getParcelableArrayList(it, EXTRA_VALUES, Bundle::class.java) } ?: return null
                val style = FaceStyles.keptStyle(values) ?: return null
                // No more together than the launcher can tell again: a style that would pass it isn't kept (review)
                val others = runBlocking { app.settings.faceStyles() }.filterKeys { it != face }.values.sumOf(FaceStyles::keptSize)
                if (others + FaceStyles.keptSize(style) > FaceStyles.KEPT_TOTAL) return null
                // As a change of the running face's style: the host's own job, waited for, but not for ever
                val set = runBlocking {
                    withTimeoutOrNull(STYLE_MS) { withContext(Dispatchers.Main) { app.faceHost.setKeptStyle(face, style.takeIf { it.userStyleMap.isNotEmpty() }) }.await() }
                }
                if (set == true) Bundle() else null
            }
            else -> null
        }
    }

    /** The face [id] names, if it is installed. */
    private fun installed(app: LauncherApplication, id: String?): FaceId? =
        id?.let(FaceId::decode)?.takeIf { face -> installedFaces(app).any { it.id == face } }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "sh.hnet.watch.launcher.faces"
        const val METHOD_GET = "get"
        const val METHOD_SET = "set"
        const val METHOD_VISIBLE = "visible"
        const val METHOD_PICTURE = "picture"
        const val METHOD_STYLE = "style"
        const val METHOD_SET_STYLE = "set_style"
        const val METHOD_PREVIEW = "preview"
        const val METHOD_KEPT_STYLES = "kept_styles"
        const val METHOD_SET_KEPT_STYLE = "set_kept_style"
        const val EXTRA_STYLES = "styles"
        const val EXTRA_SETTINGS = "settings"
        const val EXTRA_VALUES = "values"
        const val EXTRA_FACES = "faces"
        const val ID = "id"
        const val NAME = "name"
        const val PICTURE = "picture"
        const val VISIBLE = "visible"
        const val EDITABLE = "editable"
        const val FAILED = "failed"
        const val SYSTEM = "system"
        const val CURRENT = "current"
        const val PHASE = "phase"
        const val PHASE_RUNNING = "running"
        const val PHASE_STARTING = "starting"
        const val PHASE_FAILED = "failed"
        const val BYTES = "bytes"

        /** How long a choice of the current face waits for the face host to take it. */
        private const val TAKEN_MS = 1000L

        /** How long the running face has to take a style or to draw itself in one. */
        private const val STYLE_MS = 4000L
        val URI: Uri = "content://$AUTHORITY/".toUri()
    }
}
