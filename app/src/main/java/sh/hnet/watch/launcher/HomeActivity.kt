package sh.hnet.watch.launcher

import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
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
import sh.hnet.watch.launcher.ui.Route

/** The watch's home: the face at the root, the launcher's screens above it (SPEC §3). */
class HomeActivity : ComponentActivity() {
    private val backStack = mutableStateListOf<Route>(Route.Face)
    private val app get() = application as LauncherApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LauncherTheme {
                LauncherNav(
                    backStack = backStack,
                    onEditFace = { face -> startActivity(app.faceHost.editIntent(face)) },
                )
            }
        }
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
            intent.getBooleanExtra(EXTRA_TO_FACE, false) -> toFace()
            intent.hasCategory(Intent.CATEGORY_HOME) -> {
                // The crown's press arrives as Home (LOGIKA §7). Already on the launcher (focused, not brought
                // to front from behind another app, as Launcher3 tells it): on the face the app list, elsewhere
                // the face. From another app: the face.
                val alreadyHere = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
                if (alreadyHere && backStack.size == 1) backStack.add(Route.Apps) else toFace()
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
        backStack.retainAll(listOf(Route.Face))
    }

    companion object {
        /** Show the face (waking after 30 s, SPEC §3.8). */
        const val EXTRA_TO_FACE = "sh.hnet.watch.launcher.extra.TO_FACE"
    }
}
