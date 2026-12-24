package sh.hnet.watch.launcher.ui

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconToggleButton
import androidx.wear.compose.material3.IconToggleButtonDefaults
import androidx.wear.compose.material3.LevelIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeSource
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.touchTargetAwareSize
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.media.Playback
import sh.hnet.watch.launcher.media.PlaybackInfo
import java.util.Locale
import kotlin.math.abs

/**
 * The playback screen (watch link SPEC §4.2, boards W07, W08): what the phone – or a player on the watch – plays,
 * over its cover under Wear M3's own image scrim: where it comes from, the title and the artist, previous, play or
 * pause and next, the time, and the progress along the edge. The crown changes the volume; while it turns, the
 * volume's indicator stands in for the progress. No seeking (§4.2.4).
 *
 * @param controlsEnabled False without the phone (its line says so in the artist's place) and once the playback ended
 * @param shown It is what the lit screen shows. Kept ready out of sight, as the player's card beside the face is, it counts nothing and nothing moves on it
 * @param dimmed The always-on screen's minute while the watch sleeps with this on it; null: the watch is awake
 */
@Composable
fun PlaybackScreen(info: PlaybackInfo, playback: Playback, phoneAway: Boolean, controlsEnabled: Boolean, shown: Boolean, dimmed: LocalDateTime? = null) {
    if (dimmed != null) {
        // What is played as of this minute: a new track shows with the next one, when the screen is drawn anyway
        val latest by rememberUpdatedState(info)
        val away by rememberUpdatedState(phoneAway)
        val minute = remember(dimmed) { latest to away }
        DimmedPlayback(minute.first, minute.second, dimmed)
        return
    }
    // The time and the arc move once a second while playing, on whole seconds of the position (§4.2.1): no frame-by-frame drawing
    val lifecycle = LocalLifecycleOwner.current
    val now by produceState(SystemClock.elapsedRealtime(), info, shown, lifecycle) {
        // Another app in front: nothing is drawn any more, and this would count on (review)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = SystemClock.elapsedRealtime()
            // Nothing to count without a length (a stream shows no time), nor at the end, where the position stands still
            while (info.playing && shown && info.duration > 0) {
                val position = info.positionAt(value)
                if (position >= info.duration) break
                delay(((1000 - position % 1000) / info.speed).toLong().coerceIn(50, 1000))
                value = SystemClock.elapsedRealtime()
            }
        }
    }
    // Never before the state itself: the first frame after a change still has the clock of the one before (review)
    val position = info.positionAt(now.coerceAtLeast(info.positionAt))
    val latest by rememberUpdatedState(info)

    // The crown: the volume, one step a notch's worth; its indicator shows while turning and for a moment after (§4.2.3)
    var turned by remember { mutableFloatStateOf(0f) }
    var volumeTouched by remember { mutableLongStateOf(0L) }
    var volumeShown by remember { mutableStateOf(false) }
    LaunchedEffect(volumeTouched) {
        if (volumeTouched == 0L) return@LaunchedEffect
        volumeShown = true
        delay(VOLUME_SHOWN_MS)
        volumeShown = false
    }
    val canSetVolume = controlsEnabled && info.volumeMax > 0

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onRotaryScrollEvent { event ->
                if (canSetVolume) {
                    turned += event.verticalScrollPixels
                    if (abs(turned) >= ROTARY_STEP_PX) {
                        playback.adjustVolume(up = turned > 0)
                        turned = 0f
                        volumeTouched = SystemClock.elapsedRealtime()
                    }
                }
                true
            }
            // Only while it is the screen – or, as the player's card, the page – that is shown
            .requestFocusOnHierarchyActive()
            .focusable(),
    ) {
        Cover(info, Modifier.blackRim())
        // Its own, not a scaffold's: that one stands still over the pages while they are turned
        TimeText()
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            // The lines of text keep clear of the round edge; the controls take the screen's width, which they need
            // (owner's test: inside the same margins the row didn't fit, and the last button was squeezed off centre)
            Source(info)
            // A title too long for its line scrolls, as in the family's Music app (owner, 18 Dec 2026; the SPEC's §4.2.1 had an ellipsis)
            Text(info.title.orEmpty(), Modifier.padding(horizontal = TEXT_MARGIN).titleMarquee(moves = shown), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1)
            Artist(info, phoneAway)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // A missing action disables its button; it keeps its place, so play/pause stays centred (§4.2.2)
                IconButton(onClick = playback::previous, enabled = controlsEnabled && info.canPrevious) {
                    Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = stringResource(R.string.playback_previous))
                }
                PlayPauseButton(info, playback, controlsEnabled, IconToggleButtonDefaults.LargeSize, large = true, moves = shown)
                IconButton(onClick = playback::next, enabled = controlsEnabled && info.canNext) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = stringResource(R.string.playback_next))
                }
            }
            Spacer(Modifier.height(4.dp))
            // A stream without a length shows no time, as it shows no arc: what a radio's app gives for a position is
            // no time of anything (owner's test; the SPEC's §4.2.2 had the elapsed time alone). The line keeps its
            // place, so the controls stand where they always do
            Text(
                if (info.duration > 0) stringResource(R.string.playback_time, playbackTime(position), playbackTime(info.duration)) else "",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (volumeShown && info.volumeMax > 0) {
            val description = stringResource(R.string.playback_volume)
            LevelIndicator(value = { latest.volume / latest.volumeMax.coerceAtLeast(1).toFloat() }, modifier = Modifier.align(Alignment.CenterStart).semantics { contentDescription = description })
        } else if (info.duration > 0) {
            // From 28° to 332° of the circle, clockwise from the top: TimeText's place stays free (§4.2.1)
            // The component reads its progress in a function it keeps from its first composition: what that reads must
            // be state, or the arc never moves again (owner's test: it "lived a life of its own")
            CircularProgressIndicator(
                progress = { latest.positionAt(now.coerceAtLeast(latest.positionAt)).toFloat() / latest.duration.coerceAtLeast(1) },
                modifier = Modifier.fillMaxSize(),
                startAngle = PROGRESS_START,
                endAngle = PROGRESS_END,
                strokeWidth = 5.dp,
            )
        }
    }
}

/** The player's card while nothing is played (owner's D183, as the page beside a workout in Zdrowie). */
@Composable
fun NothingPlayed() {
    TimeText()
    Column(Modifier.fillMaxSize().padding(horizontal = TEXT_MARGIN), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.label_nothing_playing), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** The cover, if there is one, under Wear M3's own scrim over a picture, the one its image cards draw: no values of ours (SPEC §5.2). */
@Composable
private fun Cover(info: PlaybackInfo, modifier: Modifier = Modifier) {
    val cover = info.cover ?: return
    val image = remember(cover) { BitmapPainter(cover.asImageBitmap()) }
    Image(CardDefaults.containerPainter(image = image, contentScale = ContentScale.Crop), contentDescription = null, modifier = modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
}

/** The cover's edge, left black: the progress arc is as smooth as its edge is thin, and a bright cover shone through it there (owner, 24 Dec 2026). */
private fun Modifier.blackRim(): Modifier = drawWithContent {
    drawContent()
    // Half of the line lies outside the circle
    drawCircle(Color.Black, style = Stroke(COVER_RIM.toPx() * 2))
}

/** Where it comes from: with a cover the phone's mark, without one the app's own icon, when there is one, and the app's name. */
@Composable
private fun Source(info: PlaybackInfo, style: TextStyle = MaterialTheme.typography.labelSmall) {
    Row(Modifier.padding(horizontal = TEXT_MARGIN), verticalAlignment = Alignment.CenterVertically) {
        val icon = info.appIcon.takeIf { info.cover == null }
        if (icon != null) {
            Image(remember(icon) { icon.asImageBitmap() }, contentDescription = null, modifier = Modifier.size(14.dp))
        } else if (info.fromPhone) {
            Icon(painterResource(R.drawable.ic_mobile), contentDescription = stringResource(R.string.label_from_phone), modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        info.appName?.let {
            Text(it, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/** The artist, or that the phone isn't connected. */
@Composable
private fun Artist(info: PlaybackInfo, phoneAway: Boolean, style: TextStyle = MaterialTheme.typography.bodySmall) {
    val text = if (phoneAway && info.fromPhone) stringResource(R.string.phone_not_connected) else info.artist ?: info.album
    Text(text.orEmpty(), Modifier.padding(horizontal = TEXT_MARGIN), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
}

/**
 * The playback screen on the always-on screen at [now] (design SPEC §4.5 of Zdrowie's revision 6, board HR22): the
 * cover, the time and what is played, all where they are on the screen on – the controls and the line of the time only
 * keep their room –, in the usual weight and without anything that moves. All but the clock shifts a little each
 * minute, so that nothing is lit for long in one place – not at first: as the screen dims nothing moves (owner, 23
 * Dec 2026).
 */
@Composable
private fun DimmedPlayback(info: PlaybackInfo, phoneAway: Boolean, now: LocalDateTime) {
    val began = remember { now.truncatedTo(ChronoUnit.MINUTES) }
    // The clock may be set back in between
    val (x, y) = SHIFTS[ChronoUnit.MINUTES.between(began, now).mod(SHIFTS.size)]
    val shifted = Modifier.offset(x, y)
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm"
    // The minute of the frame, not the system's: its own broadcast doesn't come to a sleeping watch
    val time = object : TimeSource {
        @Composable
        override fun currentTime(): String = now.format(DateTimeFormatter.ofPattern(pattern))
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Cover(info, shifted)
        TimeText(timeSource = time)
        Column(shifted.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Source(info, MaterialTheme.typography.labelSmall.regular())
            // One too long for its line begins where it does on the screen on, not in the middle of what the ellipsis leaves
            Text(
                info.title.orEmpty(),
                Modifier.padding(horizontal = TEXT_MARGIN),
                style = MaterialTheme.typography.titleMedium.regular(),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Artist(info, phoneAway, MaterialTheme.typography.bodySmall.regular())
            Spacer(Modifier.height(4.dp + IconToggleButtonDefaults.LargeSize + 4.dp))
            Text("", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Words on the always-on screen: at their usual size, not in bold – fewer points lit. */
private fun TextStyle.regular(): TextStyle = copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal)

/** Where the picture stands, minute by minute since the screen dimmed: first its own place, then around it, up to 2 dp away. */
private val SHIFTS = listOf(0.dp to 0.dp, 2.dp to 0.dp, 2.dp to 2.dp, 0.dp to 2.dp, (-2).dp to 2.dp, (-2).dp to 0.dp, (-2).dp to (-2).dp, 0.dp to (-2).dp, 2.dp to (-2).dp)

/**
 * Play or pause (SPEC §4.2.6): Wear M3's toggle, a circle while playing and the theme's medium shape while paused – as
 * the family's Music app –, in the primary colour either way. While the playback starts up, the indeterminate
 * indicator in place of the icon – unless it is out of sight ([moves] false), where it would ask for every frame.
 */
@Composable
private fun PlayPauseButton(info: PlaybackInfo, playback: Playback, enabled: Boolean, size: androidx.compose.ui.unit.Dp, large: Boolean, moves: Boolean = true) {
    val playing = info.playing || info.buffering
    val label = stringResource(if (playing) R.string.playback_pause else R.string.playback_play)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    IconToggleButton(
        checked = playing,
        onCheckedChange = { if (playing) playback.pause() else playback.play() },
        modifier = Modifier.touchTargetAwareSize(size).semantics { contentDescription = label },
        enabled = enabled && if (playing) info.canPause else info.canPlay,
        colors = IconToggleButtonDefaults.colors(checkedContainerColor = primary, checkedContentColor = onPrimary, uncheckedContainerColor = primary, uncheckedContentColor = onPrimary),
        shapes = IconToggleButtonDefaults.variantAnimatedShapes(uncheckedShape = MaterialTheme.shapes.medium, checkedShape = CircleShape),
    ) {
        val iconSize = if (large) IconToggleButtonDefaults.LargeIconSize else IconToggleButtonDefaults.SmallIconSize
        if (info.buffering && moves) {
            CircularProgressIndicator(Modifier.size(iconSize))
        } else {
            Icon(painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(iconSize))
        }
    }
}

/**
 * The media card (SPEC §4.3), first in the notification list while something plays or was paused a moment ago: the
 * cover, the artist and the title, and play or pause. A tap opens the playback screen.
 */
@Composable
fun MediaCard(info: PlaybackInfo, playback: Playback, controlsEnabled: Boolean, modifier: Modifier, transformation: SurfaceTransformation?, onOpen: () -> Unit) {
    Card(onClick = onOpen, modifier = modifier, transformation = transformation) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val picture = info.cover ?: info.appIcon
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                if (picture != null) {
                    Image(remember(picture) { picture.asImageBitmap() }, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Icon(painterResource(R.drawable.ic_music_note), contentDescription = null)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((info.artist ?: info.album ?: info.appName).orEmpty(), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (info.fromPhone) {
                        Spacer(Modifier.width(4.dp))
                        Icon(painterResource(R.drawable.ic_mobile), contentDescription = stringResource(R.string.label_from_phone), modifier = Modifier.size(12.dp))
                    }
                }
                Text(info.title.orEmpty(), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            }
            PlayPauseButton(info, playback, controlsEnabled, IconToggleButtonDefaults.SmallSize, large = false)
        }
    }
}

/**
 * A title's scrolling when it is too long for its line, with both ends fading out over [TITLE_FADE] instead of being
 * cut – the family's, from Music's player (`titleMarquee`): the fade at the start lies in the margin before the text,
 * so a title at rest stays whole. A title that fits its line doesn't scroll and isn't faded, and nothing is drawn
 * again while it rests. [moves]: false while nobody sees it – a title that scrolls asks for every frame, its pauses
 * and a page out of sight included.
 */
@Composable
private fun Modifier.titleMarquee(moves: Boolean): Modifier {
    // A title that fits doesn't scroll, so its ends stay sharp. Written while measuring and read while drawing only.
    var scrolls by remember { mutableStateOf(false) }
    return this
        .layout { measurable, constraints ->
            val width = TITLE_FADE.roundToPx()
            val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + width))
            // The marquee is as wide as its text up to the width offered, so one that fills it has more text than room
            scrolls = placeable.width >= constraints.maxWidth + width
            layout(placeable.width - width, placeable.height) { placeable.place(-width, 0) }
        }
        .graphicsLayer { compositingStrategy = if (scrolls) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent {
            drawContent()
            if (!scrolls) return@drawWithContent
            val width = TITLE_FADE.toPx()
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = width),
                size = Size(width, size.height),
                blendMode = BlendMode.DstIn,
            )
            drawRect(
                Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - width, endX = size.width),
                topLeft = Offset(size.width - width, 0f),
                size = Size(width, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        .basicMarquee(iterations = if (moves) Int.MAX_VALUE else 0, repeatDelayMillis = TITLE_PAUSE_MS, initialDelayMillis = TITLE_PAUSE_MS)
        .padding(start = TITLE_FADE)
}

/** How long a scrolling title rests at its start, before the first pass and between passes: time to read it (Music's). */
private const val TITLE_PAUSE_MS = 5000
private val TITLE_FADE = 12.dp

/** "2:12", over an hour "1:02:10" (SPEC §4.2.1): minutes without a leading zero. */
private fun playbackTime(millis: Long): String {
    val seconds = millis / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
}

private val TEXT_MARGIN = 28.dp

/** A notch's worth of the crown's turn, as the brightness screen's. */
private const val ROTARY_STEP_PX = 48f
private const val VOLUME_SHOWN_MS = 2_000L

private val COVER_RIM = 1.dp

// Wear measures angles from three o'clock: 28° and 332° from the top
private const val PROGRESS_START = 270f + 28f
private const val PROGRESS_END = 270f + 332f - 360f
