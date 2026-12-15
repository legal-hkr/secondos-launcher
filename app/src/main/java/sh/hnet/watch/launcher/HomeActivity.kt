package sh.hnet.watch.launcher

import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.ui.LauncherNav
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.PanelState
import sh.hnet.watch.launcher.ui.Route

private const val TAG = "HomeActivity"

/** The watch's home: the face at the root, the launcher's screens above it (SPEC §3). */
class HomeActivity : ComponentActivity() {
    private val backStack = mutableStateListOf<Route>(Route.Face)
    private val panels = PanelState()
    private val app get() = application as LauncherApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LauncherTheme {
                LauncherNav(
                    backStack = backStack,
                    panels = panels,
                    onEditFace = { face -> startActivity(app.faceHost.editIntent(face)) },
                )
            }
        }
        // Started by the crown's long press; not again when the activity is only recreated
        if (savedInstanceState == null && intent?.action == ACTION_VOICE_ASSIST) openPowerMenu()
        // Back on the face does nothing (the home must not finish); NavDisplay handles it above the face
        onBackPressedDispatcher.addCallback(this) {}
        lifecycleScope.launch {
            // The face draws only while it can be seen: the face itself, or the screen right above it, which
            // Back reveals it under while swiping (SPEC §3.2.1). Deeper screens are opaque all the way down.
            snapshotFlow { backStack.size <= 2 }.collect { showWallpaper ->
                if (showWallpaper) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                app.wake.wakes.collect { target -> if (target == WakeTarget.FACE) toFace() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        when {
            intent.action == ACTION_VOICE_ASSIST -> openPowerMenu()
            intent.getBooleanExtra(EXTRA_TO_FACE, false) -> toFace()
            intent.hasCategory(Intent.CATEGORY_HOME) -> {
                Log.i(TAG, "Home: focus ${hasWindowFocus()}, flags 0x${Integer.toHexString(intent.flags)}, screens ${backStack.size}, panel ${panels.panel}")
                // The crown's press arrives as Home (LOGIKA §7). Already on the launcher (focused, not brought
                // to front from behind another app, as Launcher3 tells it): on the face the app list, elsewhere
                // the face. From another app: the face.
                val alreadyHere = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
                if (alreadyHere && backStack.size == 1 && panels.panel == null) backStack.add(Route.Apps) else toFace()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.homeInFront = true
    }

    override fun onPause() {
        super.onPause()
        // Paused by the screen going off, the home is still what the watch shows when it wakes
        if (getSystemService(PowerManager::class.java).isInteractive) app.homeInFront = false
    }

    private fun toFace() {
        panels.dismiss()
        backStack.retainAll(listOf(Route.Face))
    }

    /** The crown's long press arrives as the voice assistant (SecondOS's overlay, LOGIKA §18): the power menu. */
    private fun openPowerMenu() {
        if (backStack.lastOrNull() != Route.PowerMenu) backStack.add(Route.PowerMenu)
    }

    companion object {
        /** Intent.ACTION_VOICE_ASSIST (not in the public SDK): the crown's long press, LOGIKA §18 */
        private const val ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST"

        /** Show the face (waking after 30 s, SPEC §3.8). */
        const val EXTRA_TO_FACE = "sh.hnet.watch.launcher.extra.TO_FACE"
    }
}
