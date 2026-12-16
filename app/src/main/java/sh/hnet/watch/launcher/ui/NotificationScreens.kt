package sh.hnet.watch.launcher.ui

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppCard
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RevealValue
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwipeToReveal
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.rememberRevealState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.notifications.NotificationEntry
import sh.hnet.watch.launcher.notifications.NotificationItem

/** Width of the peek card on the round screen (SPEC §3.7.6: it rises from the bottom edge). */
private val PEEK_WIDTH = 180.dp

// Edge buttons carry text only: with an icon, Polish labels ("Wyczyść") don't fit the small edge button
// (owner, 15 Dec 2026)

/** Time to undo a dismissal and "Clear all" (SPEC §3.7.2, §3.7.4). */
private const val UNDO_MS = 5000L

/**
 * The notification list (SPEC §3.7.1–§3.7.5): ongoing first, then newest; a swipe from right to left dismisses
 * with undo; "Clear all" at the end, then "Undo" for 5 s. [closeConnection] takes the list's pull past its top
 * (closing the panel).
 */
@Composable
fun NotificationsPanel(
    entries: List<NotificationEntry>,
    appIcon: (String) -> Drawable?,
    closeConnection: NestedScrollConnection,
    /** Tells the panel whether the list is at its top (the crown closes it there). */
    onAtTop: (() -> Boolean) -> Unit,
    /** Nothing is above the panel: the list holds the focus for the crown (again after a screen opened from it). */
    onTop: Boolean,
    onOpen: (NotificationEntry) -> Unit,
    onHide: (Collection<String>) -> Unit,
    onUndo: (Collection<String>) -> Unit,
    onCommit: (Collection<String>) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val scope = rememberCoroutineScope()
    // Dismissals waiting for their undo time, by row (the newest notification's key): the job and every key
    val pending = remember { mutableStateMapOf<String, Pair<Job, List<String>>>() }
    var clearedKeys by remember { mutableStateOf<List<String>?>(null) }
    var clearJob by remember { mutableStateOf<Job?>(null) }
    // Leaving the list commits what waits (SPEC §3.7.4)
    DisposableEffect(Unit) {
        onDispose {
            pending.values.flatMap { it.second }.takeIf { it.isNotEmpty() }?.let(onCommit)
            clearedKeys?.let(onCommit)
        }
    }
    val clearable = entries.filter { it.newest.clearable && !it.newest.ongoing }
    // The crown scrolls the list: it takes the focus as the panel appears
    val focus = remember { FocusRequester() }
    LaunchedEffect(onTop) { if (onTop) focus.requestFocus() }
    DisposableEffect(state) {
        onAtTop { !state.canScrollBackward }
        onDispose { onAtTop { true } }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(
            scrollState = state,
            timeText = { TimeText() },
            edgeButton = {
                when {
                    clearedKeys != null -> EdgeButton(
                        onClick = {
                            clearJob?.cancel()
                            clearedKeys?.let(onUndo)
                            clearedKeys = null
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(),
                    ) {
                        Text(stringResource(R.string.button_undo))
                    }
                    clearable.isNotEmpty() -> EdgeButton(onClick = {
                        val keys = clearable.flatMap { it.keys }
                        onHide(keys)
                        clearedKeys = keys
                        clearJob = scope.launch {
                            delay(UNDO_MS)
                            onCommit(keys)
                            clearedKeys = null
                        }
                    }) {
                        Text(stringResource(R.string.button_clear_all))
                    }
                }
            },
        ) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding, modifier = Modifier.nestedScroll(closeConnection).focusRequester(focus)) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(R.string.title_notifications))
                    }
                }
                if (entries.isEmpty()) {
                    item {
                        Text(stringResource(R.string.msg_no_notifications), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(entries, key = { it.newest.key }) { entry ->
                    val modifier = Modifier.fillMaxWidth().transformedHeight(this, spec)
                    val transformation = SurfaceTransformation(spec)
                    if (entry.newest.clearable && !entry.newest.ongoing) {
                        val reveal = rememberRevealState()
                        val keys = entry.keys
                        // One waiting dismissal per row: a second one (tap after swipe) replaces the first
                        fun schedule() {
                            pending.remove(entry.newest.key)?.first?.cancel()
                            pending[entry.newest.key] = scope.launch {
                                delay(UNDO_MS)
                                pending.remove(entry.newest.key)
                                onCommit(keys)
                            } to keys
                        }
                        SwipeToReveal(
                            revealState = reveal,
                            modifier = modifier,
                            primaryAction = {
                                PrimaryActionButton(
                                    onClick = {
                                        scope.launch { reveal.animateTo(RevealValue.RightRevealed) }
                                        schedule()
                                    },
                                    icon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null) },
                                    text = { Text(stringResource(R.string.button_dismiss)) },
                                )
                            },
                            onSwipePrimaryAction = { schedule() },
                            undoPrimaryAction = {
                                UndoActionButton(
                                    onClick = {
                                        pending.remove(entry.newest.key)?.first?.cancel()
                                        scope.launch { reveal.animateTo(RevealValue.Covered) }
                                    },
                                    text = { Text(stringResource(R.string.button_undo)) },
                                )
                            },
                        ) {
                            NotificationCard(entry, appIcon, Modifier.fillMaxWidth(), transformation = null) { onOpen(entry) }
                        }
                    } else {
                        NotificationCard(entry, appIcon, modifier, transformation) { onOpen(entry) }
                    }
                }
            }
        }
    }
}


/** A notification in the list or the peek (AppCard; ongoing ones outlined, SPEC §3.7.1). */
@Composable
fun NotificationCard(
    entry: NotificationEntry,
    appIcon: (String) -> Drawable?,
    modifier: Modifier,
    transformation: SurfaceTransformation?,
    onClick: () -> Unit,
) {
    val item = entry.newest
    AppCard(
        onClick = onClick,
        modifier = modifier,
        transformation = transformation,
        border = if (item.ongoing) CardDefaults.outlinedCardBorder() else null,
        colors = if (item.ongoing) CardDefaults.outlinedCardColors() else CardDefaults.cardColors(),
        appImage = { AppIcon(item.packageName, appIcon, Modifier.size(16.dp)) },
        appName = {
            Text(
                if (entry.isGroup) stringResource(R.string.label_group_count, item.appName, entry.count) else item.appName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        time = { Text(DateUtils.getRelativeTimeSpanString(item.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()) },
        title = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) {
        if (item.text.isNotEmpty()) Text(item.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One notification in full (SPEC §3.7.3): the whole text, the picture, the actions, Open, Dismiss. */
@Composable
fun NotificationScreen(
    item: NotificationItem,
    appIcon: (String) -> Drawable?,
    picture: suspend () -> Bitmap?,
    /** An action's intent, or the content's (open = true). */
    onAction: (PendingIntent, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val image by produceState<ImageBitmap?>(null, item.key) {
        if (item.hasPicture) value = withContext(Dispatchers.IO) { picture()?.asImageBitmap() }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(
            scrollState = state,
            timeText = { TimeText() },
            edgeButton = {
                if (item.clearable && !item.ongoing) {
                    EdgeButton(onClick = onDismiss, colors = ButtonDefaults.filledTonalButtonColors()) {
                        Text(stringResource(R.string.button_dismiss))
                    }
                }
            },
        ) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        AppIcon(item.packageName, appIcon, Modifier.size(16.dp))
                        Text(" ${item.appName}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                item { Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.transformedHeight(this, spec)) }
                if (item.fullText.isNotEmpty()) {
                    item {
                        // A tap on the text runs the content intent too (Android's standard, SPEC §3.7.3)
                        val content = item.contentIntent
                        Text(
                            item.fullText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .transformedHeight(this, spec)
                                .then(if (content != null) Modifier.clickable { onAction(content, true) } else Modifier),
                        )
                    }
                }
                image?.let { bitmap ->
                    item {
                        Image(
                            bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).transformedHeight(this, spec),
                        )
                    }
                }
                items(item.actions) { action ->
                    Button(
                        onClick = { onAction(action.intent, false) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        label = { Text(action.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                item.contentIntent?.let { intent ->
                    item {
                        Button(
                            onClick = { onAction(intent, true) },
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            icon = { AppIcon(item.packageName, appIcon, Modifier.size(ButtonDefaults.IconSize)) },
                            label = { Text(stringResource(R.string.button_open)) },
                        )
                    }
                }
            }
        }
    }
}

/** The notifications of one group (SPEC §3.7.1): the same list for that group only. */
@Composable
fun NotificationGroupScreen(
    items: List<NotificationItem>,
    appIcon: (String) -> Drawable?,
    onOpen: (NotificationItem) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                items(items.sortedByDescending { it.time }, key = { it.key }) { item ->
                    NotificationCard(NotificationEntry(item, 1, listOf(item.key)), appIcon, Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec)) { onOpen(item) }
                }
            }
        }
    }
}

/** A new notification peeking from the bottom over the face for 4 s (SPEC §3.7.6). */
@Composable
fun PeekCard(entry: NotificationEntry, appIcon: (String) -> Drawable?, onOpen: () -> Unit) {
    NotificationCard(
        entry,
        appIcon,
        Modifier.width(PEEK_WIDTH).clip(RoundedCornerShape(24.dp)),
        transformation = null,
        onClick = onOpen,
    )
}

@Composable
private fun AppIcon(packageName: String, appIcon: (String) -> Drawable?, modifier: Modifier) {
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { appIcon(packageName)?.toBitmap()?.asImageBitmap() }
    }
    Box(modifier) { icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) } }
}
