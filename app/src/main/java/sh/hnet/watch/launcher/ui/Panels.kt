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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The panels over the face (LOGIKA §12): quick settings from the top, notifications from the bottom. */
enum class Panel { QUICK, NOTIFICATIONS }

/** A release faster than this (px/s, towards opening or closing) decides the panel's side whatever its position. */
private const val FLING_VELOCITY = 1000f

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
    fun settle(scope: CoroutineScope, spec: AnimationSpec<Float>?) {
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
