package sh.hnet.watch.launcher.settings

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.apps.AppEntry
import sh.hnet.watch.launcher.apps.AppRepository
import sh.hnet.watch.launcher.device.ButtonPosition
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/**
 * The launcher's options for the phone link's bridge (`sh.hnet.watch.bridge`), behind the signature permission
 * `sh.hnet.watch.permission.OPTIONS` (bridge LOGIKA-2 §8, LOGIKA-5): the same contract as Settings' own
 * (`sh.hnet.watch.settings.options`). `call` only, no rows:
 *
 * - [METHOD_GET]: every option, a [Bundle] each in [EXTRA_OPTIONS] with its [KEY] and its value – [BOOL] for a
 *   switch, [STRING] for a button's app (its component, flattened; empty for none). A button's app is one of its
 *   [CHOICES]: a bundle each with the [VALUE], the app's [LABEL] and its [ICON]'s hash – "none" first, then the app
 *   list's apps in its order, as the launcher's own screen lists them;
 * - [METHOD_SET]: the option named by the argument takes the [BOOL] or the [STRING] in the extras;
 * - [METHOD_PICTURE]: the picture a choice named by the hash in the argument, as [BYTES] (WebP);
 * - [METHOD_WATCH]: what tells that an option changed – [URI], in [EXTRA_URIS].
 */
class OptionsProvider : ContentProvider() {
    private val pictures by lazy { AppPictures((context!!.applicationContext as LauncherApplication).apps) }

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = context?.applicationContext as? LauncherApplication ?: return null
        return when (method) {
            METHOD_GET -> Bundle().apply {
                val list = ArrayList<Bundle>()
                runBlocking { app.options.now() }.forEach { (option, value) ->
                    list += Bundle().apply {
                        putString(KEY, option.key)
                        putBoolean(BOOL, value)
                    }
                }
                // The buttons' apps (SPEC §3.9): "none", then the app list's apps
                val apps = app.apps.apps.value
                val choices = ArrayList<Bundle>()
                choices += Bundle().apply { putString(VALUE, "") }
                pictures.of(app.apps.reading)
                apps.forEach { entry ->
                    choices += Bundle().apply {
                        putString(VALUE, entry.component.flattenToString())
                        putString(LABEL, entry.label)
                        pictures.hash(entry)?.let { putString(ICON, it) }
                    }
                }
                val buttons = runBlocking { app.settings.buttons.first() }
                ButtonPosition.entries.forEach { position ->
                    list += Bundle().apply {
                        putString(KEY, key(position))
                        // An app no longer installed counts as none (LOGIKA §22)
                        putString(STRING, buttons[position]?.takeIf { component -> apps.any { it.component == component } }?.flattenToString().orEmpty())
                        putParcelableArrayList(CHOICES, choices)
                    }
                }
                putParcelableArrayList(EXTRA_OPTIONS, list)
            }
            METHOD_SET -> {
                val position = ButtonPosition.entries.firstOrNull { key(it) == arg }
                if (position != null) {
                    val value = extras?.getString(STRING) ?: return null
                    // One of the choices: no app, or an app of the list
                    val component = if (value.isEmpty()) null else ComponentName.unflattenFromString(value)?.takeIf { wanted -> app.apps.apps.value.any { it.component == wanted } } ?: return null
                    runBlocking { app.settings.setButton(position, component) }
                    return Bundle()
                }
                val option = arg?.let { LauncherOption.of(it) } ?: return null
                if (extras?.containsKey(BOOL) != true) return null
                runBlocking { app.options.set(option, extras.getBoolean(BOOL)) }
                Bundle()
            }
            METHOD_PICTURE -> arg?.let { hash ->
                // Asked right after the launcher started, before any reading of the options: the pictures are made now
                pictures.of(app.apps.reading)
                pictures.bytes(hash) ?: run {
                    app.apps.apps.value.forEach(pictures::hash)
                    pictures.bytes(hash)
                }
            }?.let { bytes -> Bundle().apply { putByteArray(BYTES, bytes) } }
            METHOD_WATCH -> Bundle().apply {
                putParcelableArrayList(EXTRA_URIS, arrayListOf(URI))
                putStringArrayList(EXTRA_ACTIONS, ArrayList())
            }
            else -> null
        }
    }

    private fun key(position: ButtonPosition) = "button_" + position.name.lowercase()

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        val URI: Uri = optionsUri
        const val METHOD_GET = "get"
        const val METHOD_SET = "set"
        const val METHOD_PICTURE = "picture"
        const val METHOD_WATCH = "watch"
        const val EXTRA_OPTIONS = "options"
        const val EXTRA_URIS = "uris"
        const val EXTRA_ACTIONS = "actions"
        const val KEY = "key"
        const val BOOL = "bool"
        const val STRING = "string"
        const val CHOICES = "choices"
        const val VALUE = "value"
        const val LABEL = "label"
        const val ICON = "icon"
        const val BYTES = "bytes"
    }
}

/**
 * The apps' icons as the phone gets them, named by their hash: small pictures made once for a reading of the app list
 * and kept until the next (an app installed, updated or gone). Called on the provider's threads.
 */
private class AppPictures(private val apps: AppRepository) {
    private class Picture(val hash: String, val bytes: ByteArray)

    private var made = -1
    private val byApp = HashMap<ComponentName, Picture?>()

    /** The pictures are those of the app list's [reading]: another one than the last starts over. */
    @Synchronized
    fun of(reading: Int) {
        if (made != reading) {
            made = reading
            byApp.clear()
        }
    }

    /** The hash of [app]'s icon, or null for an app without one to draw (not tried again for this reading). */
    @Synchronized
    fun hash(app: AppEntry): String? {
        if (app.component !in byApp) byApp[app.component] = make(app)
        return byApp[app.component]?.hash
    }

    @Synchronized
    fun bytes(hash: String): ByteArray? = byApp.values.firstOrNull { it?.hash == hash }?.bytes

    private fun make(app: AppEntry): Picture? = try {
        val bitmap = apps.icon(app)?.toBitmap(PICTURE_PX, PICTURE_PX) ?: return null
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, PICTURE_QUALITY, it) }.toByteArray()
        Picture(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, bytes)
    } catch (e: RuntimeException) {
        // An icon that can't be drawn: the app is listed without one
        null
    }

    private companion object {
        /** Near what a phone's list draws an app's icon at (40 dp: 105–140 px on today's screens); a few kilobytes each over the link. */
        const val PICTURE_PX = 128
        const val PICTURE_QUALITY = 90
    }
}
