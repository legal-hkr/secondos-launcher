package sh.hnet.watch.launcher

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.ambient.Stays
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.device.WakeTarget
import sh.hnet.watch.launcher.lock.UnlockGate
import sh.hnet.watch.launcher.system.SettingKeys
import sh.hnet.watch.launcher.ui.CardsState
import sh.hnet.watch.launcher.ui.Greeting
import sh.hnet.watch.launcher.ui.LauncherNav
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.PanelState
import sh.hnet.watch.launcher.ui.Route
import sh.hnet.watch.launcher.ui.open

/** The watch's home: the face at the root, the launcher's screens above it (SPEC §3). */
class HomeActivity : ComponentActivity() {
    private val backStack = mutableStateListOf<Route>(Route.Face)
    private val panels = PanelState()
    private val cards = CardsState()

    // Opened for the power menu while the first run isn't over (Settings' first run is the home screen then): nothing but the menu, and gone with it
    private var onlyPowerMenu = false

    // Up only for a notification opened from its preview over another app ([EXTRA_NOTIFICATION]): that app's task, in front again once the notification is done with
    private var overTask by mutableStateOf<Int?>(null)

    // The greeting after the first run is up ([EXTRA_WELCOME])
    private var welcome by mutableStateOf(false)
    private val app get() = application as LauncherApplication
    // The system services exist only once the activity is attached
    private val gate by lazy { UnlockGate.of(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        dropUnreadable(intent)
        super.onCreate(savedInstanceState)
        // The face shows on a locked watch (showWhenLocked, in the manifest), occluding the keyguard; the watch stays
        // locked (LOGIKA-4 §5). What needs the PIN asks for it through the gate (D35).
        setContent {
            LauncherTheme {
                LauncherNav(
                    backStack = backStack,
                    panels = panels,
                    cards = cards,
                    gate = gate,
                    overApp = overTask != null,
                    onBackToApp = ::backToApp,
                )
                if (welcome) Greeting { welcome = false }
            }
        }
        // Started by the crown's long press or Settings' "Zasilanie"; not again when the activity is only recreated
        if (savedInstanceState == null && intent?.action in POWER_MENU_ACTIONS) openPowerMenu()
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_UNLOCK, false) == true) gate.afterUnlock { }
        greet(intent)
        // Back on the face does nothing (the home must not finish); NavDisplay handles it above the face
        onBackPressedDispatcher.addCallback(this) {}
        lifecycleScope.launch {
            // The face draws only while it can be seen: the face itself, or the screen right above it, which
            // Back reveals it under while swiping (SPEC §3.2.1). Deeper screens are opaque all the way down, and so is a
            // card in the face's place: a live face takes most of a processor's core for nothing under it. The edit mode
            // that fades out does it over the face, however many screens it has.
            snapshotFlow { (backStack.size <= 2 || cards.closing) && cards.faceSeen }.collect { showWallpaper ->
                if (showWallpaper) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                }
            }
        }
        lifecycleScope.launch {
            snapshotFlow { Route.PowerMenu in backStack }.collect { open -> if (onlyPowerMenu && !open) finish() }
        }
        lifecycleScope.launch {
            // For the always-on screen: whether the face is all there is to see here, or the playback screen
            snapshotFlow {
                when {
                    welcome || panels.panel != null -> null
                    backStack.lastOrNull() == Route.Playback -> Stays.PLAYBACK
                    backStack.singleOrNull() != Route.Face -> null
                    // The player's card is that screen too, while there is something to show on it
                    cards.card == Card.Player && cards.playerShown -> Stays.PLAYBACK
                    cards.onFace -> Stays.FACE
                    else -> null
                }
            }.collect { app.homeStays = it }
        }
        lifecycleScope.launch {
            // No cards on a locked watch: what they show is behind the PIN
            combine(app.cards, app.lock.status) { all, lock -> if (lock.locked) emptyList() else all }.collect(cards::set)
        }
        lifecycleScope.launch {
            // The home shows on a locked watch: as the watch locks, its screens above the face close, or they would be
            // read without the PIN (LOGIKA-4 §5). Also under another app: a call or an alarm that rings over the lock
            // stays in front, and leads back to the face (review: to the notification that was open)
            app.lock.status.map { it.locked }.distinctUntilChanged().drop(1).collect { locked -> if (locked) toFace() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                // After a sleep the watch wakes on the face – or on the playback screen, if that is what it fell asleep
                // with and something is played: kept where it was, as the always-on screen showed it, however it came
                // there (owner, 24 Dec 2026), and not put away and brought back (owner's test: it grew over the face at
                // every wake). Told first by the always-on screen, under whose window it is done unseen, then by the system
                merge(app.homeWakes, app.wake.wakes).collect { target -> if (target == WakeTarget.FACE) toFace(keepPlayback = (Route.Playback in backStack || cards.card == Card.Player) && !app.lock.status.value.locked && app.playbackShown) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        dropUnreadable(intent)
        super.onNewIntent(intent)
        // The greeting is two seconds with nothing else: the crown's press (Home) waits it out
        if (welcome) return
        when {
            intent.action in POWER_MENU_ACTIONS -> openPowerMenu()
            intent.getBooleanExtra(EXTRA_TO_FACE, false) -> toFace()
            intent.hasExtra(EXTRA_NOTIFICATION) -> openOverApp(intent)
            intent.hasExtra(EXTRA_CARD) -> {
                overTask = null
                panels.dismiss()
                backStack.retainAll(listOf(Route.Face))
                // Locked meanwhile: unlocking opens nothing by itself
                if (app.lock.status.value.locked) return
                val card = app.cards.value.firstOrNull { it.key == intent.getStringExtra(EXTRA_CARD) } ?: return
                if (card != Card.Player) app.playback.dismissStart()
                lifecycleScope.launch { cards.show(card) }
            }
            greet(intent) -> toFace()
            // A button with an app on a locked watch: only the PIN, then the face (owner, 17 Dec 2026)
            intent.getBooleanExtra(EXTRA_UNLOCK, false) -> {
                toFace()
                gate.afterUnlock { }
            }
            intent.hasCategory(Intent.CATEGORY_HOME) -> {
                // The crown's press arrives as Home (LOGIKA §7). Already on the launcher (focused, not brought
                // to front from behind another app, as Launcher3 tells it): on the face the app list, elsewhere
                // the face. From another app: the face.
                val alreadyHere = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
                // The crown leads to the launcher, whatever it was up for (review: a pop-up may still have been waited for)
                overTask = null
                // Left by the user with the crown, also under a screen that lies over it: the player doesn't show by
                // itself again before the next start
                if (alreadyHere && (Route.Playback in backStack || cards.card == Card.Player)) app.playback.dismissStart()
                when {
                    alreadyHere && Route.Tiles in backStack -> {
                        cards.closing = true
                        lifecycleScope.launch { cards.toFace() }
                    }
                    !alreadyHere || backStack.size > 1 || panels.panel != null -> toFace()
                    cards.card != null -> lifecycleScope.launch { cards.leave() }
                    else -> openApps()
                }
            }
        }
    }

    /**
     * Whoever starts the home may put anything into [intent]: extras of a class this app doesn't have can't be read, and
     * end it at the first look (review). They go, the rest of the intent counts.
     */
    private fun dropUnreadable(intent: Intent?) {
        try {
            intent?.extras?.size()
        } catch (e: RuntimeException) {
            Log.w("Launcher", "Extras not read: ${e.javaClass.simpleName}")
            intent?.replaceExtras(null as Bundle?)
        }
    }

    override fun onStart() {
        super.onStart()
        // Before anything is drawn: a tile whose time is over isn't seen as the watch wakes
        app.tiles.dropStale()
    }

    override fun onResume() {
        super.onResume()
        app.homeInFront = true
        app.lock.refresh()
    }

    override fun onStop() {
        super.onStop()
        // Not seen any more (the screen off, another app): the greeting doesn't wait to finish over something else
        welcome = false
    }

    override fun onPause() {
        super.onPause()
        app.homeInFront = false
        // Nothing stands in the middle of a turn behind another app or on a sleeping watch
        lifecycleScope.launch { cards.rest() }
    }

    override fun onDestroy() {
        app.homeStays = null
        super.onDestroy()
    }

    /**
     * The app list. On a locked watch the press only asks for the PIN, and after it the watch stays on the face (owner,
     * 17 Dec 2026: unlocking does nothing else).
     */
    private fun openApps() {
        app.lock.refresh()
        if (app.lock.status.value.locked) {
            gate.afterUnlock { }
            return
        }
        if (backStack.size == 1) backStack.open(Route.Apps)
    }

    /**
     * The greeting, if [intent] asks for it: once on a watch's data – the home is made again with the intent it was
     * started with (its state isn't kept), and that must not greet again.
     */
    private fun greet(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(EXTRA_WELCOME, false) != true) return false
        val prefs = getSharedPreferences("home", MODE_PRIVATE)
        if (prefs.getBoolean(KEY_GREETED, false)) return false
        prefs.edit { putBoolean(KEY_GREETED, true) }
        welcome = true
        return true
    }

    private fun openOverApp(intent: Intent) {
        toFace()
        val key = intent.getStringExtra(EXTRA_NOTIFICATION) ?: return
        gate.run {
            backStack.open(Route.Notification(key))
            overTask = intent.getIntExtra(EXTRA_OVER_TASK, -1).takeIf { it != -1 }
        }
    }

    /**
     * The app the notification was previewed over in front again: its task brought there, not the home put behind –
     * that would be behind every app, and Back in this one would lead to another instead of the face (review). Gone
     * meanwhile: the face stays.
     */
    private fun backToApp() {
        val task = overTask ?: return
        overTask = null
        try {
            getSystemService(ActivityManager::class.java).moveTaskToFront(task, 0)
        } catch (e: RuntimeException) {
            Log.w("Launcher", "App not brought back", e)
        }
    }

    private fun toFace(keepPlayback: Boolean = false) {
        overTask = null
        panels.dismiss()
        cards.closing = false
        backStack.retainAll { it == Route.Face || keepPlayback && it == Route.Playback }
        if (!(keepPlayback && cards.card == Card.Player)) lifecycleScope.launch { cards.toFace() }
    }

    /** The power menu: the crown's long press arrives as the voice assistant (SecondOS's overlay, LOGIKA §18), Settings' "Zasilanie" as [ACTION_POWER_MENU]. */
    private fun openPowerMenu() {
        onlyPowerMenu = Settings.Secure.getInt(contentResolver, SettingKeys.USER_SETUP_COMPLETE, 0) == 0
        backStack.open(Route.PowerMenu)
    }

    companion object {
        /** Intent.ACTION_VOICE_ASSIST (not in the public SDK): the crown's long press, LOGIKA §18 */
        private const val ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST"

        /** The power menu for Settings' "Zasilanie" (Settings SPEC §9, change #7): the `.PowerMenu` alias, under a signature permission. */
        private const val ACTION_POWER_MENU = "sh.hnet.watch.launcher.action.POWER_MENU"

        private val POWER_MENU_ACTIONS = setOf(ACTION_VOICE_ASSIST, ACTION_POWER_MENU)

        /** Show the face (waking after 30 s, SPEC §3.8). */
        const val EXTRA_TO_FACE = "sh.hnet.watch.launcher.extra.TO_FACE"

        /** Show the notification with this key, previewed over another app ([sh.hnet.watch.launcher.notifications.Peeks]). */
        const val EXTRA_NOTIFICATION = "sh.hnet.watch.launcher.extra.NOTIFICATION"

        /** With [EXTRA_NOTIFICATION]: the task of the app it was previewed over. */
        const val EXTRA_OVER_TASK = "sh.hnet.watch.launcher.extra.OVER_TASK"

        /** Show the card with this key ([Card.key]): one tapped in the edit mode that Settings opened ([OptionsActivity]). */
        const val EXTRA_CARD = "sh.hnet.watch.launcher.extra.CARD"

        private const val KEY_GREETED = "greeted"

        /** Greet over the face: Settings' first run ends with it on the home intent (watch link SPEC §3.6). */
        const val EXTRA_WELCOME = "sh.hnet.watch.launcher.extra.WELCOME"

        /** Ask for the PIN and stay on the face (a button with an app on a locked watch, LOGIKA §22). */
        const val EXTRA_UNLOCK = "sh.hnet.watch.launcher.extra.UNLOCK"
    }
}
