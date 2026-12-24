package sh.hnet.watch.launcher.ui

import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.wear.compose.foundation.hierarchicalFocusGroup
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ButtonGroup
import androidx.wear.compose.material3.ButtonGroupScope
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.HorizontalPageIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.cards.Card
import sh.hnet.watch.launcher.cards.CardInfo
import sh.hnet.watch.launcher.cards.Waiting

// Boards T02 and T03, in dp of the 208 dp screen
private val SCREEN = 208.dp
private const val FULL = 208f
private const val TILE = 96f
private const val NEIGHBOR = 72f
private const val PASSED = 104f

/** The middle of the tile, down from the top. */
private const val TILE_Y = 72f

/** Half the screen from one tile to the next: a neighbor stands half beyond the edge. */
private const val APART = 104f
private val NAME_TOP = 122.dp
private val NAME_HEIGHT = 23.dp
private val BUTTONS_TOP = 145.dp
private val BUTTON_WIDTH = 44.dp
private val BUTTON_HEIGHT = 36.dp
private val BUTTON_SPACE = 4.dp
private val BUTTON_ICON = 20.dp
private val SIDE = 24.dp

/** The add sign, as large as the board has it once its circle is as small as a tile. */
private val ADD_ICON = 87.dp

/**
 * The edit mode (tiles SPEC §4.2, §4.3, boards T02, T03): the tile in the middle, small, with its neighbors in sight, its
 * name and what can be done with it. Every change counts at once.
 *
 * The pager under it has the names and the buttons; the tiles are drawn apart from it, by where it stands: they are
 * nearer to each other than its pages, and move by themselves when their order changes.
 *
 * [onReady]: the tile it was opened from has become small, nothing under this screen is seen any more. [onOpen]: a tap
 * on a tile, which has grown to the whole screen by then. [onAdd]: the page after the last tile. [still]: nothing grows
 * (battery saver) – whoever shows this screen has it come over the tile as [TilesEdit.grown] says, and go.
 */
@Composable
fun TilesScreen(app: LauncherApplication, edit: TilesEdit, still: Boolean, onReady: () -> Unit, onOpen: (Card) -> Unit, onAdd: () -> Unit) {
    val offered by app.cardChoice.offered.collectAsState()
    val chosen by app.cardChoice.cards.collectAsState()
    LaunchedEffect(offered, chosen) { edit.renew() }
    val infos = remember(offered) { offered.associateBy(CardInfo::card) }
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current

    val grown = edit.grown
    var leaving by remember { mutableStateOf<Card?>(null) }
    var opening by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(Unit) {
        if (edit.opened != null) grown.animateTo(0f, if (still) motion.fastEffectsSpec() else motion.defaultSpatialSpec())
        edit.ready()
        onReady()
    }
    fun open(card: Card) {
        if (leaving != null || edit.opened != null) return
        leaving = card
        opening = scope.launch {
            if (!still) grown.animateTo(1f, motion.defaultSpatialSpec())
            onOpen(card)
        }
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            // Something else came in front while the tile grew: that was the later word, and the tile goes back
            if (opening?.isActive == true) {
                opening?.cancel()
                opening = scope.launch {
                    grown.animateTo(0f, motion.defaultSpatialSpec())
                    leaving = null
                }
            }
        }
    }

    val change = edit.motion
    LaunchedEffect(change) {
        if (change == null) return@LaunchedEffect
        if (change.kind == TilesEdit.Motion.Kind.REMOVED) change.left.animateTo(0f, motion.fastEffectsSpec())
        change.way.animateTo(0f, if (change.kind == TilesEdit.Motion.Kind.MOVED) motion.fastSpatialSpec() else motion.defaultSpatialSpec())
        edit.done(change)
    }

    // What is in sight, and what may come into it: no more tiles than that are drawn, and only their apps are asked
    val near by remember(edit) {
        derivedStateOf {
            val page = edit.pages.currentPage
            (edit.cards + Card.Add).filter { val index = edit.index(it); index >= 0 && abs(index - page) <= 2 } + listOfNotNull(edit.motion?.card?.takeIf { edit.index(it) < 0 })
        }
    }
    // As the watch wakes too: what was over by then isn't shown any more
    LifecycleResumeEffect(near) {
        near.forEach { if (it is Card.Tile) app.tiles.of(it.component).ahead() }
        onPauseOrDispose { }
    }

    val large = leaving ?: edit.opened
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        for (card in near) key(card.key) {
            SmallTile(
                edit,
                card,
                large = card == large && !still,
                // The other tiles make way for the one that grows
                grown = { if (still) 0f else grown.value },
            ) { if (card == Card.Add) AddCircle() else CardPicture(app, card, infos[card]) }
        }
        val words = Modifier.graphicsLayer { alpha = if (still) 1f else (1f - grown.value * 2f).coerceIn(0f, 1f) }
        HorizontalPager(
            state = edit.pages,
            modifier = words,
            key = { page -> (edit.cards.getOrNull(page) ?: Card.Add).key },
            rotaryScrollableBehavior = RotaryScrollableDefaults.snapBehavior(edit.pages),
        ) { page ->
            val card = edit.cards.getOrNull(page)
            if (card == null) {
                AddPage(edit.spare, onAdd)
            } else {
                TilePage(
                    edit,
                    card,
                    name = infos[card]?.name.orEmpty(),
                    onOpen = { open(card) },
                    // Not while a tile grows, when nobody sees the buttons any more
                    onMove = move@{ by ->
                        if (large != null) return@move
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        edit.move(card, by, still)
                    },
                    // Nor two at one double tap: the next tile stands there before it is seen
                    onRemove = remove@{
                        if (large != null || edit.motion?.kind == TilesEdit.Motion.Kind.REMOVED) return@remove
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        edit.remove(card, still)
                    },
                )
            }
        }
        Box(Modifier.fillMaxSize().then(words)) {
            TimeText()
            if (edit.count > 1) HorizontalPageIndicator(edit.pages, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** A tile as the edit mode has it, where the row stands now: [content], drawn as large as the screen, made small. [large]: the one that grows from here to the screen's size, or comes from there. */
@Composable
private fun BoxScope.SmallTile(edit: TilesEdit, card: Card, large: Boolean, grown: () -> Float, content: @Composable () -> Unit) {
    val ring = MaterialTheme.colorScheme.outlineVariant
    val toEnd = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f

    /** How large it is, in dp. */
    fun size(): Float {
        val motion = edit.motion
        val aside = abs(edit.place(card) ?: 0f).coerceAtMost(1f)
        val small = when {
            motion?.card != card -> lerp(TILE, NEIGHBOR, aside)
            motion.kind == TilesEdit.Motion.Kind.MOVED -> lerp(TILE, PASSED, sin(PI.toFloat() * motion.way.value.coerceIn(0f, 1f)))
            motion.kind == TilesEdit.Motion.Kind.ADDED -> TILE * lerp(1f, 0.8f, motion.way.value)
            else -> lerp(TILE, NEIGHBOR, aside) * lerp(0.5f, 1f, motion.left.value)
        }
        return if (large) lerp(small, FULL, grown()) else small
    }
    Box(
        Modifier
            .align(Alignment.Center)
            // The nearer to the middle, the higher: a tile that is passed lies over those that pass it
            .zIndex(-abs((edit.index(card) - edit.pages.currentPage).toFloat()))
            .requiredSize(SCREEN)
            .graphicsLayer {
                val place = edit.place(card)
                if (place == null) {
                    alpha = 0f
                    return@graphicsLayer
                }
                val grows = grown()
                val x = if (large) lerp(place, 0f, grows) else place + sign(place) * grows
                translationX = toEnd * x * APART * density
                translationY = (TILE_Y - FULL / 2) * (if (large) 1f - grows else 1f) * density
                scaleX = size() / FULL
                scaleY = scaleX
                val dimmed = lerp(1f, 0.5f, abs(place).coerceAtMost(1f))
                alpha = (if (large) lerp(dimmed, 1f, grows) else dimmed * (1f - grows)).coerceIn(0f, 1f) * (edit.motion?.takeIf { it.card == card }?.left?.value ?: 1f)
                shape = CircleShape
                clip = true
            }
            .drawWithContent {
                drawContent()
                if (card == Card.Add) return@drawWithContent
                val width = 2.dp.toPx() * FULL / size()
                drawCircle(ring, radius = (this.size.minDimension - width) / 2, alpha = if (large) (1f - grown()).coerceIn(0f, 1f) else 1f, style = Stroke(width))
            }
            // Only to be seen: what it is and what a tap does, the page over it says
            .clearAndSetSemantics { }
            .hierarchicalFocusGroup(active = false),
    ) { content() }
}

/** A card as it was last seen, as large as the screen: nothing on it moves or counts. */
@Composable
private fun CardPicture(app: LauncherApplication, card: Card, info: CardInfo?) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (card) {
            Card.Player -> {
                val playing by app.playback.info.collectAsState()
                val connected by app.phone.connected.collectAsState()
                when (val now = playing) {
                    null -> NothingPlayed()
                    else -> {
                        val away = connected == false
                        PlaybackScreen(now, app.playback, phoneAway = away, controlsEnabled = !(away && now.fromPhone), shown = false)
                    }
                }
            }
            is Card.Tile -> {
                val tile = app.tiles.of(card.component)
                val look by tile.look.collectAsState()
                when (val now = look) {
                    null -> TilePlaceholder(info, Waiting.ASKED)
                    else -> TilePicture(tile, now, looked = false)
                }
            }
            Card.Add -> Unit
        }
    }
}

/** The name of [card] and its buttons; over its picture, what a tap on it does. */
@Composable
private fun TilePage(edit: TilesEdit, card: Card, name: String, onOpen: () -> Unit, onMove: (by: Int) -> Unit, onRemove: () -> Unit) {
    val index = edit.index(card)
    val description = stringResource(R.string.content_description_tile_position, name, index + 1, edit.cards.size)
    Box(Modifier.fillMaxSize()) {
        TileTouch(description, onOpen)
        TileName(name, Modifier.graphicsLayer { alpha = 1f - abs(edit.place(card) ?: 1f).coerceAtMost(1f) })
        ButtonGroup(
            Modifier.align(Alignment.TopCenter).padding(top = BUTTONS_TOP).width(BUTTON_WIDTH * 3 + BUTTON_SPACE * 2),
            spacing = BUTTON_SPACE,
            contentPadding = PaddingValues(0.dp),
        ) {
            EditButton(R.drawable.ic_arrow_back, R.string.content_description_move_left, enabled = index > 0) { onMove(-1) }
            EditButton(R.drawable.ic_delete, R.string.content_description_remove_tile, enabled = true, onRemove)
            EditButton(R.drawable.ic_arrow_forward, R.string.content_description_move_right, enabled = index < edit.cards.lastIndex) { onMove(1) }
        }
    }
}

@Composable
private fun ButtonGroupScope.EditButton(@DrawableRes icon: Int, @StringRes description: Int, enabled: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    FilledTonalIconButton(onClick, Modifier.height(BUTTON_HEIGHT).minWidth(BUTTON_WIDTH).animateWidth(interactions), enabled = enabled, interactionSource = interactions) {
        Icon(painterResource(icon), contentDescription = stringResource(description), modifier = Modifier.size(BUTTON_ICON))
    }
}

/** Where the tile is, for a finger. */
@Composable
private fun BoxScope.TileTouch(description: String, onClick: () -> Unit) = Box(
    Modifier
        .align(Alignment.TopCenter)
        .padding(top = (TILE_Y - TILE / 2).dp)
        .size(TILE.dp)
        .clip(CircleShape)
        .clickable(onClick = onClick)
        .semantics { contentDescription = description },
)

@Composable
private fun BoxScope.TileName(name: String, modifier: Modifier = Modifier) = Box(
    modifier.align(Alignment.TopCenter).padding(start = SIDE, top = NAME_TOP, end = SIDE).height(NAME_HEIGHT),
    contentAlignment = Alignment.Center,
) {
    Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The page after the last tile: how many there are to add, and the way to them; the circle is drawn with the tiles. */
@Composable
private fun AddPage(spare: Int, onAdd: () -> Unit) {
    val title = stringResource(R.string.title_add_tile)
    Box(Modifier.fillMaxSize()) {
        TileTouch(title, onAdd)
        TileName(title)
        Text(
            stringResource(R.string.label_available_count, spare),
            Modifier.align(Alignment.TopCenter).padding(top = NAME_TOP + NAME_HEIGHT),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** The circle to add with, as large as the screen, as the tiles are before they are made small. */
@Composable
private fun AddCircle() = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
    Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ADD_ICON), tint = MaterialTheme.colorScheme.onSurface)
}

/** The tiles that aren't beside the face (tiles SPEC §4.4), A–Z: a tap adds one. Their icons are in one color (owner, 24 Dec 2026). */
@Composable
fun AddTileScreen(tiles: List<CardInfo>, onAdd: (Card) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(R.string.title_add_tile))
                    }
                }
                items(tiles, key = { it.card.key }) { tile ->
                    Button(
                        onClick = { onAdd(tile.card) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        icon = { CardIcon(tile, Modifier.size(ButtonDefaults.LargeIconSize), color = LocalContentColor.current) },
                        secondaryLabel = tile.appName?.let { app -> { Text(app, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        label = { Text(tile.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}
