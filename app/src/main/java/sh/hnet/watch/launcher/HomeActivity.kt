package sh.hnet.watch.launcher

import android.content.Intent
import android.os.Bundle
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
import sh.hnet.watch.launcher.device.ButtonPosition
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.lock.UnlockGate
import sh.hnet.watch.launcher.ui.LauncherNav
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.PanelState
import sh.hnet.watch.launcher.ui.Route

/** The watch's home: the face at the root, the launcher's screens above it (SPEC §3). */
class HomeActivity : ComponentActivity() {
    private val backStack = mutableStateListOf<Route>(Route.Face)
    private val panels = PanelState()
    private val app get() = application as LauncherApplication
    // The system services exist only once the activity is attached
    private val gate by lazy { UnlockGate.of(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The face shows on a locked watch, occluding the keyguard; the watch stays locked (LOGIKA-4 §5). What needs
        // the PIN asks for it through the gate (D35).
        setShowWhenLocked(true)
        setContent {
            LauncherTheme {
                LauncherNav(
                    backStack = backStack,
                    panels = panels,
                    gate = gate,
                )
            }
        }
        // Started by the crown's long press or Settings' "Zasilanie"; not again when the activity is only recreated
        if (savedInstanceState == null && intent?.action in POWER_MENU_ACTIONS) openPowerMenu()
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_UNLOCK, false) == true) gate.afterUnlock { }
        if (savedInstanceState == null && intent?.hasExtra(EXTRA_BUTTON) == true) openButtonApp(intent.getStringExtra(EXTRA_BUTTON))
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
            intent.action in POWER_MENU_ACTIONS -> openPowerMenu()
            intent.getBooleanExtra(EXTRA_TO_FACE, false) -> toFace()
            // A button with an app on a locked watch: only the PIN, then the face (owner, 17 Dec 2026)
            intent.getBooleanExtra(EXTRA_UNLOCK, false) -> {
                toFace()
                gate.afterUnlock { }
            }
            intent.hasExtra(EXTRA_BUTTON) -> openButtonApp(intent.getStringExtra(EXTRA_BUTTON))
            intent.hasCategory(Intent.CATEGORY_HOME) -> {
                // The crown's press arrives as Home (LOGIKA §7). Already on the launcher (focused, not brought
                // to front from behind another app, as Launcher3 tells it): on the face the app list, elsewhere
                // the face. From another app: the face.
                val alreadyHere = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
                if (alreadyHere && backStack.size == 1 && panels.panel == null) openApps() else toFace()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.homeInFront = true
        app.lock.refresh()
    }

    override fun onPause() {
        super.onPause()
        app.homeInFront = false
    }

    /**
     * The app list. On a watch that needs the PIN the press only asks for it, and after it the watch stays on the face
     * (owner, 17 Dec 2026: unlocking does nothing else); kept unlocked on the wrist, the list opens past the keyguard.
     */
    private fun openApps() {
        if (app.lock.status.value.locked) {
            gate.afterUnlock { }
            return
        }
        gate.run { if (backStack.size == 1 && backStack.last() == Route.Face) backStack.add(Route.Apps) }
    }

    /**
     * A button's app with the keyguard up but the watch trusted on the wrist ([ButtonReceiver]): the keyguard goes first
     * (no PIN with trust), then the app opens – as the app list does. Only the button's own app, read here.
     */
    private fun openButtonApp(name: String?) {
        val position = ButtonPosition.entries.firstOrNull { it.name == name } ?: return
        val component = app.buttons.value[position] ?: return
        val entry = app.apps.apps.value.firstOrNull { it.component == component } ?: return
        gate.run { app.apps.open(entry, null) }
    }

    private fun toFace() {
        panels.dismiss()
        backStack.retainAll(listOf(Route.Face))
    }

    /** The power menu: the crown's long press arrives as the voice assistant (SecondOS's overlay, LOGIKA §18), Settings' "Zasilanie" as [ACTION_POWER_MENU]. */
    private fun openPowerMenu() {
        if (backStack.lastOrNull() != Route.PowerMenu) backStack.add(Route.PowerMenu)
    }

    companion object {
        /** Intent.ACTION_VOICE_ASSIST (not in the public SDK): the crown's long press, LOGIKA §18 */
        private const val ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST"

        /** The power menu for Settings' "Zasilanie" (Settings SPEC §9, change #7): the `.PowerMenu` alias, under a signature permission. */
        private const val ACTION_POWER_MENU = "sh.hnet.watch.launcher.action.POWER_MENU"

        private val POWER_MENU_ACTIONS = setOf(ACTION_VOICE_ASSIST, ACTION_POWER_MENU)

        /** Show the face (waking after 30 s, SPEC §3.8). */
        const val EXTRA_TO_FACE = "sh.hnet.watch.launcher.extra.TO_FACE"

        /** A button's app ([ButtonPosition] name) to open past a trusted keyguard (LOGIKA §22). */
        const val EXTRA_BUTTON = "sh.hnet.watch.launcher.extra.BUTTON"

        /** Ask for the PIN and stay on the face (a button with an app on a locked watch, LOGIKA §22). */
        const val EXTRA_UNLOCK = "sh.hnet.watch.launcher.extra.UNLOCK"
    }
}
