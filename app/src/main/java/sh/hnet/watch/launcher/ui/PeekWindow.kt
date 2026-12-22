package sh.hnet.watch.launcher.ui

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

private const val TAG = "PeekWindow"

/**
 * The window a notification is previewed in over another app: at the screen's bottom edge, as large as the card and
 * no larger – what is touched beside it, the crown and Back stay the app's. Android puts it over apps and under the
 * keyboard, and shows none of it on a locked watch.
 */
class PeekWindow(private val context: Context) {
    // One for the launcher's lifetime: Android counts the contexts made for windows
    private val windowContext by lazy {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }
    private val windows by lazy { windowContext.getSystemService(WindowManager::class.java) }
    private var view: ComposeView? = null
    private var owner: WindowOwner? = null

    val up: Boolean get() = view != null

    /** The window with [content] in it; nothing while it is up already. */
    fun show(content: @Composable () -> Unit) {
        if (up) return
        val owner = WindowOwner()
        val view = ComposeView(windowContext).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent(content)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            fitInsetsTypes = 0
            title = "NotificationPeek"
        }
        owner.start()
        try {
            windows.addView(view, params)
            this.view = view
            this.owner = owner
        } catch (e: RuntimeException) {
            // Refused by the system: the notification is on the list all the same
            owner.stop()
            Log.w(TAG, "No preview over the app", e)
        }
    }

    fun hide() {
        val view = view ?: return
        this.view = null
        owner?.stop()
        owner = null
        // Not at once: the word to go comes from the window's own drawing, at the end of the card's way out
        windows.removeView(view)
    }
}
