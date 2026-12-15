package sh.hnet.watch.launcher.ui

import android.os.SystemClock
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The panels over the face (LOGIKA §12): quick settings from the top, notifications from the bottom. */
enum class Panel { QUICK, NOTIFICATIONS }

/** A release faster than this (px/s, towards opening or closing) decides the panel's side whatever its position. */
private const val FLING_VELOCITY = 1000f

/** Crown rotation that starts a panel from the face (about one notch), and the pause that settles it. */
private const val ROTARY_THRESHOLD_PX = 48f
private const val ROTARY_SETTLE_MS = 150L

/** A pause after which a turn on the face starts counting from zero again. */
private const val ROTARY_IDLE_MS = 400L

/** Drag samples taken into the release's velocity. */
private const val VELOCITY_WINDOW_MS = 100L

/**
 * A panel following the finger over the face: [progress] 0 closed – 1 open, moved by drags and settled on release
 * with the motion scheme's spring. Crown press and Back take it away at once ([dismiss]).
 */
@Stable
class PanelState {
    var panel by mutableStateOf<Panel?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set

    private var job: Job? = null
    private val samples = ArrayDeque<Pair<Long, Float>>()

    /** A drag starts on the face: [opening] is the panel it opens, unless one is already there. */
    fun start(opening: Panel) {
        job?.cancel()
        samples.clear()
        if (panel == null) {
            panel = opening
            progress = 0f
        }
    }

    /** The finger moved by [dy] px (screen coordinates: down is positive). */
    fun dragBy(dy: Float, height: Float) {
        val current = panel ?: return
        job?.cancel()
        val towardsOpen = if (current == Panel.QUICK) dy else -dy
        progress = (progress + towardsOpen / height).coerceIn(0f, 1f)
        val now = SystemClock.uptimeMillis()
        samples.addLast(now to towardsOpen)
        while (samples.isNotEmpty() && now - samples.first().first > VELOCITY_WINDOW_MS) samples.removeFirst()
    }

    /** The finger lifted: open or closed by the velocity, else by the position. */
    /** Returns the side it settles to: 1 open, 0 closed. */
    fun settle(scope: CoroutineScope, spec: AnimationSpec<Float>?): Float {
        // Only the last 100 ms before the release count (a held finger has no velocity); the first sample's move
        // happened before the span starts, so it's left out
        val now = SystemClock.uptimeMillis()
        while (samples.isNotEmpty() && now - samples.first().first > VELOCITY_WINDOW_MS) samples.removeFirst()
        val span = (samples.lastOrNull()?.first ?: 0L) - (samples.firstOrNull()?.first ?: 0L)
        val velocity = if (span > 0) samples.drop(1).sumOf { it.second.toDouble() }.toFloat() * 1000f / span else 0f
        samples.clear()
        val target = when {
            velocity > FLING_VELOCITY -> 1f
            velocity < -FLING_VELOCITY -> 0f
            progress > 0.5f -> 1f
            else -> 0f
        }
        animateTo(scope, target, spec)
        return target
    }

    /** The notification list is scrolled to its top (set by the notification panel while it's there). */
    var listAtTop: () -> Boolean = { true }

    private var rotaryTurned = 0f
    private var rotaryLastAt = 0L
    private var rotaryJob: Job? = null

    /**
     * The crown's rotation over the face (owner's decision, 15 Dec 2026): one vertical strip, quick settings above
     * the face, notifications below. Up opens quick settings and down closes them; down opens notifications and
     * goes on scrolling their list in the same turn; up scrolls the list back and at its top closes the panel. The
     * panel follows the rotation as it follows a finger and settles when the crown stops. On the face a panel
     * starts only after a clear turn (about one notch), so a brush of the crown opens nothing. [pixels] as
     * Compose reports them: positive is down. False: the event is the list's.
     */
    fun onRotary(pixels: Float, height: Float, scope: CoroutineScope, spec: AnimationSpec<Float>?, onOpened: () -> Unit): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - rotaryLastAt > ROTARY_IDLE_MS) rotaryTurned = 0f
        rotaryLastAt = now
        val current = panel
        val wasOpen = progress >= 1f
        when {
            current == null -> {
                rotaryTurned += pixels
                if (abs(rotaryTurned) < ROTARY_THRESHOLD_PX) return true
                start(if (rotaryTurned > 0f) Panel.NOTIFICATIONS else Panel.QUICK)
                dragBy(-rotaryTurned, height)
                rotaryTurned = 0f
            }
            // Open: down, and up while the list isn't at its top, scroll the list
            current == Panel.NOTIFICATIONS && progress >= 1f && (pixels > 0f || !listAtTop()) -> return false
            else -> dragBy(-pixels, height)
        }
        rotaryJob?.cancel()
        rotaryJob = scope.launch {
            delay(ROTARY_SETTLE_MS)
            // The tap of opening, once: not again for turns on a panel already open
            if (settle(scope, spec) == 1f && !wasOpen) onOpened()
        }
        return true
    }

    fun close(scope: CoroutineScope, spec: AnimationSpec<Float>?) = animateTo(scope, 0f, spec)

    /** Gone at once (the crown's press, waking to the face). */
    fun dismiss() {
        job?.cancel()
        panel = null
        progress = 0f
    }

    /** [spec] null: the lighter variant without motion (battery saver, SPEC §3.11). */
    private fun animateTo(scope: CoroutineScope, target: Float, spec: AnimationSpec<Float>?) {
        job?.cancel()
        job = scope.launch {
            if (spec == null) progress = target else animate(progress, target, animationSpec = spec) { value, _ -> progress = value }
            if (target == 0f) panel = null
        }
    }

    /**
     * The notification list's pull past its top closes the panel; pushing back up while it's partly closed opens
     * it again; the release settles it.
     */
    fun closeConnection(scope: CoroutineScope, height: Float, spec: AnimationSpec<Float>?) = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || progress >= 1f || available.y >= 0f) return Offset.Zero
            dragBy(available.y, height)
            return Offset(0f, available.y)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
            dragBy(available.y, height)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (progress >= 1f) return Velocity.Zero
            settle(scope, spec)
            return available
        }
    }
}
