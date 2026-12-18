package sh.hnet.watch.launcher.device

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether the phone is connected, as the bridge says it ([BridgeContract]), and the phone's quick replies. The launcher needs it for the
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
            context.contentResolver.registerContentObserver(BridgeContract.STATE, false, observer)
        } catch (e: SecurityException) {
            // No bridge in this image: no provider to observe
            Log.w(TAG, "Bridge not observed")
            return
        }
        scope.launch(Dispatchers.IO) {
            for (read in reads) {
                _connected.value = try {
                    context.contentResolver.call(BridgeContract.AUTHORITY, BridgeContract.METHOD_STATE, null, null)?.getBoolean(BridgeContract.KEY_CONNECTED)
                } catch (e: Exception) {
                    // The bridge is restarting, or isn't there
                    null
                }
            }
        }
        reads.trySend(Unit)
    }

    /** The phone's quick replies, as the bridge last got them: read when a reply's screen opens. Empty without the bridge or a phone. */
    suspend fun quickReplies(): List<String> = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.call(BridgeContract.AUTHORITY, BridgeContract.METHOD_QUICK_REPLIES, null, null)?.getStringArray(BridgeContract.VALUE)?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private companion object {
        const val TAG = "PhoneConnection"
    }
}
