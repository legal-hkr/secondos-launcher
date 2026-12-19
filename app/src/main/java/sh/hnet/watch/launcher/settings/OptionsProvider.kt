package sh.hnet.watch.launcher.settings

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.launcher.LauncherApplication

/**
 * The launcher's options for the phone link's bridge (`sh.hnet.watch.bridge`), behind the signature permission
 * `sh.hnet.watch.permission.OPTIONS` (bridge LOGIKA-2 §8, LOGIKA-5): the same contract as Settings' own
 * (`sh.hnet.watch.settings.options`). `call` only, no rows:
 *
 * - [METHOD_GET]: every option, a [Bundle] each in [EXTRA_OPTIONS] with its [KEY] and its value under [BOOL];
 * - [METHOD_SET]: the option named by the argument takes the [BOOL] in the extras;
 * - [METHOD_WATCH]: what tells that an option changed – [URI], in [EXTRA_URIS].
 */
class OptionsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val options = (context?.applicationContext as? LauncherApplication)?.options ?: return null
        return when (method) {
            METHOD_GET -> Bundle().apply {
                putParcelableArrayList(EXTRA_OPTIONS, runBlocking { options.now() }.entries.mapTo(ArrayList()) { (option, value) ->
                    Bundle().apply {
                        putString(KEY, option.key)
                        putBoolean(BOOL, value)
                    }
                })
            }
            METHOD_SET -> {
                val option = arg?.let { LauncherOption.of(it) } ?: return null
                if (extras?.containsKey(BOOL) != true) return null
                runBlocking { options.set(option, extras.getBoolean(BOOL)) }
                Bundle()
            }
            METHOD_WATCH -> Bundle().apply {
                putParcelableArrayList(EXTRA_URIS, arrayListOf(URI))
                putStringArrayList(EXTRA_ACTIONS, ArrayList())
            }
            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        val URI: Uri = optionsUri
        const val METHOD_GET = "get"
        const val METHOD_SET = "set"
        const val METHOD_WATCH = "watch"
        const val EXTRA_OPTIONS = "options"
        const val EXTRA_URIS = "uris"
        const val EXTRA_ACTIONS = "actions"
        const val KEY = "key"
        const val BOOL = "bool"
    }
}
