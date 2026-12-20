package sh.hnet.watch.launcher.device

import android.net.Uri
import androidx.core.net.toUri

/**
 * The names of the bridge's interface the launcher uses (`sh.hnet.watch.bridge`, its `LinkContract`: the provider
 * Settings uses too, behind the signature permission `sh.hnet.watch.permission.BRIDGE`). A change there is a change
 * here.
 */
object BridgeContract {
    val AUTHORITY: Uri = "content://sh.hnet.watch.bridge.link".toUri()
    val STATE: Uri = "content://sh.hnet.watch.bridge.link/state".toUri()
    const val METHOD_STATE = "state"
    const val KEY_CONNECTED = "connected"
    const val KEY_PAIRED = "paired"

    /** The phone's quick replies in order: a string array under [VALUE]. */
    const val METHOD_QUICK_REPLIES = "quick_replies"
    const val VALUE = "value"

    // The result code of a phone notification's action intent, once the phone has answered
    const val ACTION_DONE = 1

    /** The action opens a screen: the phone shows a notification that opens it. */
    const val ACTION_OPEN_ON_PHONE = 2
    const val ACTION_FAILED = 3
}
