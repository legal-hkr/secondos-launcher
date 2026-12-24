package sh.hnet.watch.launcher.ui

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedModifier
import androidx.wear.compose.foundation.padding
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.curvedText
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.device.MarksBand
import sh.hnet.watch.launcher.face.FaceState
import sh.hnet.watch.launcher.status.WatchStatus

/** The touch target of a mark that is a button (watch link SPEC §4.4). */
private val TARGET_WIDTH = 48.dp
private val TARGET_HEIGHT = 44.dp
private val MARK = 13.dp
private val MARK_SPACE = 5.dp

/** How far aside a mark's target lies when the other button stands next to it: they meet in the middle between the two. */
private val TARGET_ASIDE = (TARGET_WIDTH - MARK - MARK_SPACE) / 2

/** Battery level at or below which the low battery mark shows (SPEC §3.2.2). */
private const val LOW_BATTERY = 15

/** The width of the time's outline on the always-on screen. */
private val AMBIENT_OUTLINE = 1.5.dp

/**
 * The root: the face host (SPEC §3.2). A live face draws in the wallpaper layer under this transparent screen; the
 * own face and the failed state draw here. Only what is seen: it stands still under the row of cards, and [FaceTouch] is
 * the row's page over it.
 */
@Composable
fun FaceScreen(
    state: FaceState,
    status: WatchStatus,
    marksBand: MarksBand,
    chargingRingVisible: Boolean,
    /**
     * The watch is asleep with its screen always on (AmbientDisplay.active): the face alone, in its ambient look –
     * the own face in its own ([ambientNow] is its minute), nothing of the launcher's over a face that draws itself.
     */
    ambient: Boolean,
    ambientNow: LocalDateTime,
    /** Unread notifications: the dot (SPEC §3.2.2). */
    unread: Boolean,
    /** The watch is locked: the lock mark first (Settings SPEC §9 #8). */
    locked: Boolean,
    /** A workout is under way: its mark. */
    workout: Boolean,
    /** Something is playing: the playback mark (watch link SPEC §4.4). */
    playing: Boolean,
) {
    if (ambient) {
        // A face that runs draws itself, as the wallpaper; without one the launcher's own is the face
        if (state !is FaceState.Running) OwnFaceAmbient(ambientNow, status)
        return
    }
    // A screen reader finds it on the page it is touched on
    Box(Modifier.clearAndSetSemantics { }) { FaceAwake(state, status, marksBand, unread, locked, workout, playing) }
    ChargingRing(chargingRingVisible, status.batteryLevel)
}

/** The face awake, as it is seen and as it is touched: the launcher's own where none runs, and the marks. */
@Composable
private fun FaceAwake(
    state: FaceState,
    status: WatchStatus,
    marksBand: MarksBand,
    unread: Boolean,
    locked: Boolean,
    workout: Boolean,
    playing: Boolean,
    onWorkout: (() -> Unit)? = null,
    onPlayback: (() -> Unit)? = null,
) {
    when (state) {
        is FaceState.Running -> Unit
        is FaceState.Starting -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        FaceState.Own -> OwnFace(status)
        is FaceState.Failed -> {
            OwnFace(status)
            if (state.noteVisible) FailedNote()
        }
    }
    // A running face says where it has room for them
    val band = if (state is FaceState.Running) marksBand else MarksBand.TOP
    StatusMarks(status, locked, workout, playing, band, onWorkout, onPlayback)
    if (unread) UnreadDot(if (band == MarksBand.TOP) MarksBand.BOTTOM else MarksBand.TOP)
}

/**
 * The face's page in the row of cards: nothing to see, but everything there is to touch, and what a screen reader reads.
 * A long press opens the picker, a tap goes to the face.
 */
@Composable
fun FaceTouch(
    state: FaceState,
    status: WatchStatus,
    marksBand: MarksBand,
    /** The face is on top (no screen over it): it takes taps and long presses. */
    interactive: Boolean,
    /** No screen above the face: a drag on it opens a panel. Not keyed on the panel itself, so the drag that
     *  opens one goes on following the finger (the panel appears above it mid-gesture). */
    dragEnabled: Boolean,
    ambient: Boolean,
    unread: Boolean,
    locked: Boolean,
    /** Something is playing: its mark opens the player (watch link SPEC §4.4). */
    playing: Boolean,
    onPlayback: () -> Unit,
    /** Opens the workout under way: its mark; null while there is none. */
    onWorkout: (() -> Unit)?,
    onLongPress: () -> Unit,
    /** A tap on a watch that needs the PIN: it asks for the PIN instead of reaching the face (owner, 17 Dec 2026). */
    onLockedTap: () -> Unit,
    /**
     * A swipe to the side there, towards the next card or the one before the face: nothing moves on a locked watch, the
     * PIN is asked for at once (owner's D189).
     */
    onLockedSwipe: (next: Boolean) -> Unit,
    /** A tap at a point of the face: true when it was on a slot the host gives data to and the host has answered it; the face doesn't get it then. */
    onSlotTap: (x: Int, y: Int) -> Boolean,
    /** A vertical drag starts on the face: down opens quick settings, up notifications (SPEC §3.1). */
    onDragStart: (down: Boolean) -> Unit,
    onDrag: (dy: Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    // The face holds the focus while it's on top, so the crown's rotation reaches the launcher (PanelState.onRotary)
    val focus = remember { FocusRequester() }
    LaunchedEffect(interactive) { if (interactive) focus.requestFocus() }
    val currentDragStart by rememberUpdatedState(onDragStart)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentDragEnd by rememberUpdatedState(onDragEnd)
    val currentSlotTap by rememberUpdatedState(onSlotTap)
    val currentLockedSwipe by rememberUpdatedState(onLockedSwipe)
    val layoutDirection = LocalLayoutDirection.current
    val wallpaperManager = WallpaperManager.getInstance(LocalContext.current)
    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .pointerInput(dragEnabled) {
                if (!dragEnabled) return@pointerInput
                // The direction is known only after the touch slop: the first move says which panel opens
                var started = false
                try {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            started = false
                            currentDragEnd()
                        },
                        onDragCancel = {
                            started = false
                            currentDragEnd()
                        },
                    ) { change, dy ->
                        change.consume()
                        // Exactly at the touch slop: no way to either side yet
                        if (dy == 0f) return@detectVerticalDragGestures
                        if (!started) {
                            started = true
                            currentDragStart(dy > 0)
                        }
                        currentDrag(dy)
                    }
                } finally {
                    // Cancelled from outside (the key changed): the panel settles rather than stays half-open
                    if (started) currentDragEnd()
                }
            }
            .pointerInput(interactive, locked, layoutDirection) {
                if (!interactive || !locked) return@pointerInput
                var asked = false
                detectHorizontalDragGestures(onDragStart = { asked = false }) { change, dx ->
                    change.consume()
                    // Exactly at the touch slop there is no direction yet
                    if (!asked && dx != 0f) {
                        asked = true
                        currentLockedSwipe(if (layoutDirection == LayoutDirection.Rtl) dx > 0 else dx < 0)
                    }
                }
            }
            .pointerInput(interactive, locked) {
                if (!interactive) return@pointerInput
                detectTapGestures(
                    onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress()
                    },
                    onTap = { position ->
                        if (locked) {
                            onLockedTap()
                            return@detectTapGestures
                        }
                        if (currentSlotTap(position.x.toInt(), position.y.toInt())) return@detectTapGestures
                        // Faces react to taps through the wallpaper commands (androidx's engine handles COMMAND_TAP)
                        view.windowToken?.let { token ->
                            wallpaperManager.sendWallpaperCommand(token, WallpaperManager.COMMAND_TAP, position.x.toInt(), position.y.toInt(), 0, null)
                        }
                    },
                )
            },
    ) {
        if (!ambient) {
            // On a locked watch a tap anywhere asks for the PIN: the mark is only a mark there
            val open = interactive && !locked
            // Laid out as what is seen (FaceScreen), and not drawn once more
            Box(Modifier.drawWithContent { }) {
                FaceAwake(state, status, marksBand, unread, locked, onWorkout != null, playing, onWorkout.takeIf { open }, onPlayback.takeIf { open })
            }
        }
    }
}

/** The launcher's own face (SPEC §3.3): date, time, battery; recomposed each minute. */
@Composable
fun OwnFace(status: WatchStatus, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                now = LocalDateTime.now()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        now = LocalDateTime.now()
        onDispose { context.unregisterReceiver(receiver) }
    }
    val locale = LocalConfiguration.current.locales[0]
    val date = ownFaceDate(now, locale)
    val hours = ownFaceHours(now, locale)
    val minutes = ownFaceMinutes(now, locale)
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().background(colors.background),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(date, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = colors.primary)) { append(hours) }
                append(":")
                append(minutes)
            },
            style = MaterialTheme.typography.numeralExtraLarge.copy(fontFeatureSettings = "tnum"),
            color = colors.onBackground,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(batteryIcon(status.batteryLevel)), contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.onSurfaceVariant)
            Text(percent(status.batteryLevel, locale), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun ownFaceDate(now: LocalDateTime, locale: Locale): String = remember(now.toLocalDate(), locale) {
    now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEMMMd"), locale))
}

@Composable
private fun ownFaceHours(now: LocalDateTime, locale: Locale): String =
    now.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(LocalContext.current)) "HH" else "h", locale))

private fun ownFaceMinutes(now: LocalDateTime, locale: Locale): String = now.format(DateTimeFormatter.ofPattern("mm", locale))

/**
 * The launcher's own face on the always-on screen (SPEC §3.3: "outlines only, no primary"): the same three lines, the
 * time as its outline – few lit pixels, and none lit for long in one place –, nothing in the accent color. [now] is
 * the always-on screen's own minute (AmbientDisplay.now): nothing here follows the system's clock by itself.
 */
@Composable
fun OwnFaceAmbient(now: LocalDateTime, status: WatchStatus, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    val outline = with(LocalDensity.current) { Stroke(width = AMBIENT_OUTLINE.toPx(), join = StrokeJoin.Round) }
    Column(
        modifier.fillMaxSize().background(Color.Black),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(ownFaceDate(now, locale), style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
        Text(
            ownFaceHours(now, locale) + ":" + ownFaceMinutes(now, locale),
            style = MaterialTheme.typography.numeralExtraLarge.copy(fontFeatureSettings = "tnum", drawStyle = outline),
            color = colors.onBackground,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(batteryIcon(status.batteryLevel)), contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.onSurfaceVariant)
            Text(percent(status.batteryLevel, locale), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

/**
 * "Face not working" curved at the bottom (SPEC §3.2.3), without the face's name: with it, the arc's end, the part
 * that matters, was the one cut off. Within its arc, ended with an ellipsis, and above the unread dot.
 */
@Composable
private fun FailedNote() {
    val text = stringResource(R.string.msg_face_failed)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.arcSmall
    CurvedLayout(Modifier.fillMaxSize(), anchor = 90f) {
        curvedText(
            text,
            style = style,
            color = color,
            maxSweepAngle = FAILED_NOTE_SWEEP,
            overflow = TextOverflow.Ellipsis,
            modifier = CurvedModifier.padding(outer = FAILED_NOTE_EDGE, inner = 0.dp, before = 0.dp, after = 0.dp),
        )
    }
}

/**
 * At most three marks by priority, in one row in the top or bottom band (SPEC §3.2.2); a locked watch's first. The
 * marks of a workout under way ([onWorkout]) and of playback ([onPlayback]; watch link SPEC §4.4) are buttons too:
 * their touch targets, larger than the marks, lie over the face and take the tap before it.
 */
@Composable
private fun StatusMarks(status: WatchStatus, locked: Boolean, workout: Boolean, playing: Boolean, band: MarksBand, onWorkout: (() -> Unit)?, onPlayback: (() -> Unit)?) {
    val marks = buildList {
        if (locked) add(Mark.Locked)
        if (status.charging) add(Mark.Charging)
        if (!status.charging && status.batteryLevel <= LOW_BATTERY) add(Mark.Low)
        if (workout) add(Mark.Workout)
        if (playing) add(Mark.Playback)
        if (status.airplaneMode) add(Mark.Airplane)
        if (status.doNotDisturb) add(Mark.DoNotDisturb)
        if (status.batterySaver) add(Mark.BatterySaver)
    }.take(3)
    if (marks.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0]
    val color = MaterialTheme.colorScheme.onBackground
    Box(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
        Row(
            Modifier.align(if (band == MarksBand.TOP) Alignment.TopCenter else Alignment.BottomCenter),
            horizontalArrangement = Arrangement.spacedBy(MARK_SPACE),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            marks.forEach { mark ->
                val description = when (mark) {
                    Mark.Charging -> stringResource(R.string.content_description_charging, percent(status.batteryLevel, locale))
                    else -> stringResource(mark.description)
                }
                val onClick = when (mark) {
                    Mark.Workout -> onWorkout
                    Mark.Playback -> onPlayback
                    else -> null
                }
                if (onClick != null) {
                    // Two buttons side by side: each target reaches away from the other, up to the middle between the marks
                    val aside = when {
                        Mark.Workout !in marks || Mark.Playback !in marks -> 0.dp
                        mark == Mark.Workout -> -TARGET_ASIDE
                        else -> TARGET_ASIDE
                    }
                    // The mark keeps its place in the row; the target around it is laid out past the row's bounds
                    Box(Modifier.size(MARK).wrapContentSize(unbounded = true)) {
                        Box(
                            Modifier
                                .offset(x = aside)
                                .size(TARGET_WIDTH, TARGET_HEIGHT)
                                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
                                .semantics { contentDescription = description },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(mark.icon), contentDescription = null, modifier = Modifier.offset(x = -aside).size(MARK), tint = color)
                        }
                    }
                } else {
                    Icon(painterResource(mark.icon), contentDescription = description, modifier = Modifier.size(MARK), tint = color)
                }
                if (mark == Mark.Charging) {
                    Text(percent(status.batteryLevel, locale), style = MaterialTheme.typography.labelSmall, color = color)
                }
            }
        }
    }
}

private enum class Mark(@param:DrawableRes val icon: Int, val description: Int) {
    Locked(R.drawable.ic_lock, R.string.content_description_locked),
    Charging(R.drawable.ic_bolt, R.string.content_description_charging),
    Low(R.drawable.ic_battery_alert, R.string.content_description_battery_low),
    Workout(R.drawable.ic_directions_run, R.string.workout_mark),
    Playback(R.drawable.ic_play_arrow, R.string.playback_mark),
    Airplane(R.drawable.ic_flight, R.string.content_description_airplane),
    DoNotDisturb(R.drawable.ic_do_not_disturb_on, R.string.content_description_dnd),
    BatterySaver(R.drawable.ic_energy_savings_leaf, R.string.content_description_battery_saver),
}

/** A 6 dp dot in primary, its center 9 dp from the edge, opposite the marks (SPEC §3.2.2). */
@Composable
private fun UnreadDot(band: MarksBand) {
    val description = stringResource(R.string.content_description_unread)
    Box(Modifier.fillMaxSize().padding(vertical = 6.dp)) {
        Box(
            Modifier
                .align(if (band == MarksBand.TOP) Alignment.TopCenter else Alignment.BottomCenter)
                .size(6.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .semantics { contentDescription = description },
        )
    }
}

/** The charging ring over the face for 3 s after the charger is connected (SPEC §3.2.4). */
@Composable
private fun ChargingRing(visible: Boolean, level: Int) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
    ) {
        CircularProgressIndicator(
            progress = { level / 100f },
            modifier = Modifier.fillMaxSize(),
            colors = ProgressIndicatorDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainer),
        )
    }
}

private fun percent(level: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(level / 100.0)

@DrawableRes
internal fun batteryIcon(level: Int): Int = when {
    level >= 95 -> R.drawable.ic_battery_full
    level >= 80 -> R.drawable.ic_battery_6_bar
    level >= 65 -> R.drawable.ic_battery_5_bar
    level >= 50 -> R.drawable.ic_battery_4_bar
    level >= 35 -> R.drawable.ic_battery_3_bar
    level >= 20 -> R.drawable.ic_battery_2_bar
    level >= 5 -> R.drawable.ic_battery_1_bar
    else -> R.drawable.ic_battery_0_bar
}

/** The failed face's note: the bottom of the screen has nothing beside it, as the lock screen's message (design: about 110°). */
private const val FAILED_NOTE_SWEEP = 110f

/** The note's distance from the edge: clear of the unread dot, 6 dp from the edge and 6 dp in size (UnreadDot). */
private val FAILED_NOTE_EDGE = 14.dp
