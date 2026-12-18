package sh.hnet.watch.launcher.device

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the phone is connected, as the bridge says it (`sh.hnet.watch.bridge`, its `LinkContract`: the provider
 * Settings uses too, behind the signature permission `sh.hnet.watch.permission.BRIDGE`). The launcher needs it for the
 * phone's notifications: without the link they stay listed under "Telefon – brak połączenia" (SPEC §3.7.7). Without
 * the bridge in the image, or before a phone is paired: not connected, and nothing shows it.
 */
class PhoneConnection(private val context: Context, private val scope: CoroutineScope) {
    private val _connected = MutableStateFlow<Boolean?>(null)

    /** Null until the bridge has answered. */
    val connected: StateFlow<Boolean?> = _connected.asStateFlow()

    // One reader, the latest request winning: two reads can't finish out of order (review)
    private val reads = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reads.trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(STATE, false, observer)
        } catch (e: SecurityException) {
            // No bridge in this image: no provider to observe
            Log.w(TAG, "Bridge not observed")
            return
        }
        scope.launch(Dispatchers.IO) {
            for (read in reads) {
                _connected.value = try {
                    context.contentResolver.call(AUTHORITY_URI, METHOD_STATE, null, null)?.getBoolean(KEY_CONNECTED)
                } catch (e: Exception) {
                    // The bridge is restarting, or isn't there
                    null
                }
            }
        }
        reads.trySend(Unit)
    }

    private companion object {
        const val TAG = "PhoneConnection"

        // The bridge's LinkContract, the names used here
        val AUTHORITY_URI: Uri = "content://sh.hnet.watch.bridge.link".toUri()
        val STATE: Uri = "content://sh.hnet.watch.bridge.link/state".toUri()
        const val METHOD_STATE = "state"
        const val KEY_CONNECTED = "connected"
    }
}
