package sh.hnet.watch.launcher.settings

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import sh.hnet.watch.launcher.LauncherApplication

/**
 * The launcher's options for the bridge (`sh.hnet.watch.bridge`), behind the signature permission
 * `sh.hnet.watch.permission.OPTIONS` (bridge LOGIKA-2 §8): `call("get")` gives every option as a boolean under its
 * key; `call("set", key, extras{"value"})` changes one. Changes are announced on [URI]. No rows: `call` only.
 */
class OptionsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val options = (context?.applicationContext as? LauncherApplication)?.options ?: return null
        return when (method) {
            METHOD_GET -> Bundle().apply { runBlocking { options.now() }.forEach { (option, value) -> putBoolean(option.key, value) } }
            METHOD_SET -> {
                val option = arg?.let { LauncherOption.of(it) } ?: return null
                val value = extras?.getBoolean(EXTRA_VALUE) ?: return null
                runBlocking { options.set(option, value) }
                Bundle()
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
        const val EXTRA_VALUE = "value"
    }
}
