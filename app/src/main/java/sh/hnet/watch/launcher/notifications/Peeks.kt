package sh.hnet.watch.launcher.notifications

import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.HomeActivity
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.system.topActivityImmersive
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.Peek
import sh.hnet.watch.launcher.ui.PeekWindow

private const val TAG = "Peeks"

/**
 * The preview of a new notification: its card at the bottom of the screen for four seconds, over whatever is there
 * (owner, 22 Dec 2026; LOGIKA §34, [PeekRule]). Over its own screens the launcher draws it itself (`LauncherNav`),
 * which also works on a locked watch, where Android shows no window of another kind over the face; over another app
 * it is a window of its own ([PeekWindow]). One notification at a time, the newest. Main thread.
 */
class Peeks(private val app: LauncherApplication) {
    private val power = app.getSystemService(PowerManager::class.java)
    private val window = PeekWindow(app)

    /** The last one that came while the watch slept. */
    private var waiting: Notifications.Peek? = null

    private val _current = MutableStateFlow<NotificationItem?>(null)

    /** The notification previewed now. */
    val current: StateFlow<NotificationItem?> = _current.asStateFlow()

    fun start() {
        val scope = app.scope
        scope.launch {
            app.notifications.peeks.collect { new ->
                if (awake()) {
                    // The newest is the one previewed: what came before it, asleep, isn't any more (review)
                    waiting = null
                    show(new.item)
                } else {
                    waiting = new
                }
            }
        }
        scope.launch {
            app.wake.wakes.collectLatest {
                val came = waiting?.at ?: return@collectLatest
                if (!PeekRule.afterWake(came, SystemClock.elapsedRealtime())) {
                    waiting = null
                    return@collectLatest
                }
                // It goes on waiting until it is shown: a newer one takes its place, another sleep keeps it (review)
                delay(PeekRule.SETTLE_MS)
                if (!awake()) return@collectLatest
                val new = waiting ?: return@collectLatest
                waiting = null
                if (app.notifications.items.value.none { it.key == new.item.key }) return@collectLatest
                // The watch may have locked while the screen was off: shown as it is now
                app.lock.refresh()
                show(new.item)
            }
        }
        scope.launch {
            _current.collectLatest { item ->
                if (item == null) return@collectLatest
                delay(PeekRule.SHOWN_MS)
                away()
            }
        }
        // Taken off the list – by its app, or on the phone: its preview goes too
        scope.launch {
            app.notifications.items.collect { items ->
                val shown = _current.value ?: return@collect
                if (items.none { it.key == shown.key }) away()
            }
        }
        scope.launch {
            combine(app.wake.screenOn, app.ambient.active) { on, ambient -> on && !ambient }.collect { awake ->
                if (awake) return@collect
                away()
                window.hide()
            }
        }
        // Where it is drawn follows what is in front; put away over an app, the card slides out and takes the window along
        scope.launch {
            combine(_current, app.homeFront) { item, home -> item to home }.collect { (item, home) ->
                when {
                    home -> window.hide()
                    item == null -> Unit
                    place() == PeekPlace.OVER_APP -> window.show { OverApp() }
                    else -> away()
                }
            }
        }
    }

    /** The preview goes: put away, opened, or in front is what nothing may cover. */
    fun away() {
        _current.value = null
    }

    private fun show(item: NotificationItem) {
        if (place() != PeekPlace.NOWHERE) _current.value = item
    }

    /** Asleep is told by the system before its broadcast says so: a home that pauses because the watch goes to sleep isn't another app in front. */
    private fun awake(): Boolean = power.isInteractive && app.wake.screenOn.value && !app.ambient.active.value

    private fun place(): PeekPlace = PeekRule.place(awake(), app.homeInFront, app.lock.status.value.locked, ::topActivityImmersive)

    /** The notification's screen, opened from over another app: Back there leads to that app again ([HomeActivity]). */
    private fun open(item: NotificationItem) {
        away()
        val intent = Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.EXTRA_NOTIFICATION, item.key)
        app.topTask()?.let { intent.putExtra(HomeActivity.EXTRA_OVER_TASK, it.taskId) }
        try {
            app.startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Notification not opened", e)
        }
    }

    @Composable
    private fun OverApp() {
        LauncherTheme {
            val item by current.collectAsStateWithLifecycle()
            val items by app.notifications.items.collectAsStateWithLifecycle()
            val status by app.status.status.collectAsStateWithLifecycle()
            val connected by app.phone.connected.collectAsStateWithLifecycle()
            Peek(
                item = item,
                asNow = { shown -> items.firstOrNull { it.key == shown.key } ?: shown },
                appIcon = app.apps::packageIcon,
                phoneAway = connected == false,
                reducedMotion = status.batterySaver,
                onAway = ::away,
                onOpen = ::open,
                onGone = window::hide,
            )
        }
    }
}
