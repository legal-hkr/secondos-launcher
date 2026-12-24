package sh.hnet.watch.launcher.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.cards.CardInfo
import sh.hnet.watch.launcher.cards.TileDrawing
import sh.hnet.watch.launcher.cards.TileLook
import sh.hnet.watch.launcher.cards.Waiting
import sh.hnet.watch.launcher.cards.WearTile
import sh.hnet.watch.launcher.cards.isSign

/**
 * An app's tile as a card, as its app laid it out ([WearTile]). [looked]: it is what is on the screen – the app is
 * asked only then. Until there is something to show, what the launcher says in its place ([Unanswered]); [info]: what
 * the tile is called there. [still]: no motion (battery saver).
 */
@Composable
fun TileCard(tile: WearTile, info: CardInfo?, looked: Boolean, still: Boolean) {
    // The home's own state counts as well: once it is stopped nothing is composed any more, and [looked] stays as it was
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(tile, looked, lifecycle) { if (looked) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { tile.follow() } }
    val look by tile.look.collectAsState()
    Crossfade(look != null, animationSpec = if (still) snap() else MaterialTheme.motionScheme.defaultEffectsSpec(), label = "tile") { answered ->
        val now = look
        if (!answered) Unanswered(tile, info) else if (now != null) TilePicture(tile, now, looked)
    }
}

/** [tile] as [look] has it; [looked]: it may move, and follows the time. */
@Composable
fun TilePicture(tile: WearTile, look: TileLook, looked: Boolean) {
    val context = LocalContext.current
    val drawing = remember(tile, context) { TileDrawing(context, tile.component.packageName, tile::tapped, tile::undrawable) }
    DisposableEffect(drawing) { onDispose(drawing::close) }
    // Drawn as the view is made, not in an effect after it: the pager measures the page next to the one on the screen
    // ahead of placing it, and what is added to a view between the two keeps no size
    AndroidView(factory = { drawing.frame }, modifier = Modifier.fillMaxSize(), update = { drawing.draw(look) })
    LifecycleResumeEffect(drawing, looked) {
        if (looked) drawing.looked(true)
        onPauseOrDispose { if (looked) drawing.looked(false) }
    }
}

/**
 * A tile whose app has given nothing to show yet (tiles SPEC §3, board T06), the same for every app: its icon and name
 * at once, soon that it is being waited for, and in the end that it doesn't work, with the way to ask once more.
 */
@Composable
private fun Unanswered(tile: WearTile, info: CardInfo?) {
    val waiting by tile.waiting.collectAsState()
    val failed = waiting == Waiting.FAILED
    Box(Modifier.fillMaxSize()) {
        TilePlaceholder(info, waiting)
        if (failed) {
            EdgeButton(onClick = tile::retry, modifier = Modifier.align(Alignment.BottomCenter), colors = ButtonDefaults.filledTonalButtonColors()) {
                BasicText(
                    text = stringResource(R.string.button_try_again),
                    style = LocalTextStyle.current.merge(color = LocalContentColor.current, textAlign = TextAlign.Center),
                    // The button has room for two lines; at a large font they are set smaller until they fit it
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = LocalTextStyle.current.fontSize, stepSize = 0.5.sp),
                )
            }
        }
    }
}

/** The icon and the name in a tile's place ([Unanswered]), also where the tile is shown small. */
@Composable
fun TilePlaceholder(info: CardInfo?, waiting: Waiting) {
    val failed = waiting == Waiting.FAILED
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = if (failed) FAILED_TOP else ASKED_TOP).size(RING), contentAlignment = Alignment.Center) {
            Box(Modifier.size(CIRCLE).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                CardIcon(info, Modifier.size(ICON), color = MaterialTheme.colorScheme.onSurfaceVariant.takeIf { failed })
            }
            if (waiting == Waiting.LATE) {
                val description = stringResource(R.string.content_description_loading)
                CircularProgressIndicator(Modifier.fillMaxSize().semantics { contentDescription = description })
            }
        }
        // Over the button they stand on it, however large the font is
        val place = if (failed) Modifier.align(Alignment.BottomCenter).padding(bottom = FAILED_BOTTOM) else Modifier.align(Alignment.TopCenter).padding(top = NAME_BELOW)
        Column(place.padding(horizontal = SIDE), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(info?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (failed) Text(stringResource(R.string.label_face_not_working), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 1)
        }
    }
}

/** A card's own icon, in its own colors, or in [color] alone. */
@Composable
fun CardIcon(info: CardInfo?, modifier: Modifier, color: Color? = null) {
    if (info?.card == Card.Player) {
        Icon(painterResource(R.drawable.ic_music_note), contentDescription = null, modifier = modifier, tint = color ?: LocalContentColor.current)
        return
    }
    val packages = LocalContext.current.packageManager
    val icon = remember(info?.service) { info?.service?.loadIcon(packages) } ?: return
    val drawn = remember(icon) { icon.toBitmap(ICON_PX, ICON_PX) }
    val image = remember(drawn) { drawn.asImageBitmap() }
    val isSign = remember(drawn) { drawn.isSign }
    val filter = when {
        color == null -> null
        isSign -> ColorFilter.tint(color)
        // A picture: gray
        else -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }
    Image(image, contentDescription = null, modifier = modifier, colorFilter = filter)
}

// Board T06, in dp from the top of the screen
private val RING = 80.dp
private val CIRCLE = 56.dp
private val ICON = 30.dp
private val ASKED_TOP = 39.dp
private val FAILED_TOP = 24.dp
private val NAME_BELOW = 123.dp
private val FAILED_BOTTOM = 64.dp
private val SIDE = 24.dp

/** An icon's picture, in pixels: enough for the largest it is shown at. */
private const val ICON_PX = 96
