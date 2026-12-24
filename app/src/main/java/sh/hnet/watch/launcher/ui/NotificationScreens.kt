package sh.hnet.watch.launcher.ui

import android.net.Uri
import android.app.PendingIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import sh.hnet.watch.launcher.notifications.ReplyInput
import sh.hnet.watch.launcher.media.Playback
import sh.hnet.watch.launcher.media.PlaybackInfo
import sh.hnet.watch.launcher.notifications.NotificationAction
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.text.format.DateUtils
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AlertDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.RevealValue
import androidx.wear.compose.material3.SwipeToReveal
import androidx.wear.compose.material3.rememberRevealState
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.lock.UnlockGate
import sh.hnet.watch.launcher.notifications.Chronometer
import sh.hnet.watch.launcher.notifications.NotificationEntry
import sh.hnet.watch.launcher.notifications.NotificationItem

/** Width of the peek card on the round screen (SPEC §3.7.6: it rises from the bottom edge). */
private val PEEK_WIDTH = 180.dp

/** How far down the finger takes the peek card to put it away. */
private val PEEK_AWAY = 8.dp

// Edge buttons carry text only: with an icon, Polish labels ("Wyczyść") don't fit the small edge button
// (owner, 15 Dec 2026)

/**
 * The notification list (SPEC §3.7.1–§3.7.5): ongoing first, then newest; a swipe from right to left dismisses at
 * once; "Clear all" at the end asks first (owner, 16 Dec 2026: no Undo on the watch – a dismissed notification goes as
 * on Wear OS, a removal of everything asks). [closeConnection] takes the list's pull past its top (closing the panel).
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
    onDismiss: (Collection<String>) -> Unit,
    /** Dismissing and clearing need the PIN on a locked watch (D35). */
    gate: UnlockGate,
    /** The phone isn't connected: its notifications stay, each with the mark that says so (SPEC §3.7.7; owner, 20 Dec 2026). */
    phoneAway: Boolean,
    /** What is played, while its card is shown (watch link SPEC §4.3); null for none. */
    playing: PlaybackInfo?,
    playback: Playback,
    onOpenPlayback: () -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val scope = rememberCoroutineScope()
    val spec = rememberTransformationSpec()
    var clearing by remember { mutableStateOf(false) }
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
                if (clearable.isNotEmpty()) {
                    EdgeButton(onClick = { gate.run { clearing = true } }) {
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
                if (playing != null) {
                    item(key = "playback") {
                        MediaCard(playing, playback, controlsEnabled = !(phoneAway && playing.fromPhone), Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec), onOpenPlayback)
                    }
                }
                if (entries.isEmpty() && playing == null) {
                    item {
                        Text(stringResource(R.string.msg_no_notifications), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(entries, key = { it.newest.key }) { entry ->
                    if (entry.newest.clearable && !entry.newest.ongoing) {
                        val keys = entry.keys
                        val reveal = rememberRevealState()
                        // Not dismissed (the PIN wasn't entered): the card slides back
                        val dismiss = { gate.run(onCancelled = { scope.launch { reveal.animateTo(RevealValue.Covered) } }) { onDismiss(keys) } }
                        SwipeToReveal(
                            revealState = reveal,
                            // Wear M3 1.7's TransformingLazyColumn sample: the whole row, actions included, is scaled into its transformed height; the card inside isn't transformed again (owner's test: given only the height, cards overlapped at the list's top)
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).graphicsLayer {
                                with(spec) { applyContainerTransformation(scrollProgress) }
                                // The revealed action is not clipped
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                clip = false
                            },
                            primaryAction = {
                                PrimaryActionButton(
                                    onClick = dismiss,
                                    icon = { Icon(painterResource(R.drawable.ic_close), contentDescription = null) },
                                    text = { Text(stringResource(R.string.button_dismiss)) },
                                )
                            },
                            onSwipePrimaryAction = dismiss,
                        ) {
                            NotificationCard(entry, appIcon, Modifier.fillMaxWidth(), transformation = null, phoneAway) { onOpen(entry) }
                        }
                    } else {
                        NotificationCard(entry, appIcon, Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec), phoneAway) { onOpen(entry) }
                    }
                }
            }
        }
        AlertDialog(
        visible = clearing,
        onDismissRequest = { clearing = false },
        title = { Text(stringResource(R.string.dialog_clear_all_title), textAlign = TextAlign.Center) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    clearing = false
                    onDismiss(clearable.flatMap { it.keys })
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { clearing = false }) },
    )
}
}


/** A notification in the list or the peek (AppCard; ongoing ones outlined, SPEC §3.7.1). */
@Composable
fun NotificationCard(
    entry: NotificationEntry,
    appIcon: (String) -> Drawable?,
    modifier: Modifier,
    transformation: SurfaceTransformation?,
    /** The phone isn't connected: a notification from it says so by its mark. */
    phoneAway: Boolean,
    onClick: () -> Unit,
) {
    val item = entry.newest
    AppCard(
        onClick = onClick,
        modifier = modifier,
        transformation = transformation,
        border = if (item.ongoing) CardDefaults.outlinedCardBorder() else null,
        colors = if (item.ongoing) CardDefaults.outlinedCardColors() else CardDefaults.cardColors(),
        // A group is its app's: one member's avatar would stand for them all
        appImage = { AppIcon(item, appIcon, Modifier.size(16.dp), avatar = !entry.isGroup) },
        appName = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (entry.isGroup) stringResource(R.string.label_group_count, item.appName, entry.count) else item.appName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.fromPhone) PhoneMark(phoneAway)
            }
        },
        time = { Text(item.chronometer?.let { chronometerTime(it) } ?: DateUtils.getRelativeTimeSpanString(item.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()) },
        // A private notification on a locked watch without a public version: only that something came (D36 B)
        title = { Text(if (item.redacted && item.title.isEmpty()) stringResource(R.string.label_new_notification) else item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) {
        if (item.text.isNotEmpty()) Text(item.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The time a notification counts, as Android writes it ("24:10"), told anew every second while it is on screen. */
@Composable
private fun chronometerTime(chronometer: Chronometer): String {
    val lifecycle = LocalLifecycleOwner.current
    val passed by produceState(chronometer.at(System.currentTimeMillis()), chronometer, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                value = chronometer.at(now)
                delay(SECOND_MS - (now - chronometer.base).mod(SECOND_MS))
            }
        }
    }
    return DateUtils.formatElapsedTime(passed / SECOND_MS)
}

/** What it says at [now], ms; never less than nothing. */
private fun Chronometer.at(now: Long): Long = (if (down) base - now else now - base).coerceAtLeast(0)

private const val SECOND_MS = 1_000L

/** When a message was sent, as the watch's language and clock write it: the time, with the date for another day than today. */
@Composable
private fun messageTime(time: Long): String {
    val context = LocalContext.current
    val date = if (DateUtils.isToday(time)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
    return DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME or date)
}

/** One notification in full (SPEC §3.7.3): the whole text, the picture, the actions, Open, Dismiss. */
@Composable
fun NotificationScreen(
    item: NotificationItem,
    appIcon: (String) -> Drawable?,
    picture: suspend () -> Bitmap?,
    /** The picture a conversation's message carries, by its address. */
    messagePicture: suspend (Uri) -> Bitmap?,
    /** The content's intent: a tap on the text, or Open. */
    onOpen: (PendingIntent) -> Unit,
    onAction: (NotificationAction) -> Unit,
    onDismiss: () -> Unit,
    /** The actions can't run now: the phone isn't connected (SPEC §3.7.7), or one of them is waiting for the phone's answer. */
    actionsEnabled: Boolean = true,
    /** The phone isn't connected: a notification from it says so by its mark. */
    phoneAway: Boolean = false,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    // Read again when the notification changes: a picture from the phone comes a moment after its notification (review)
    val image by produceState<ImageBitmap?>(null, item.key, item.hasPicture, item.time, item.fullText) {
        value = if (item.hasPicture) withContext(Dispatchers.IO) { picture()?.asImageBitmap() } else null
    }
    // The messages' pictures, read once for the screen, not by each row as it scrolls into view (review: every return
    // showed the words first and the list jumped); the same picture is the same address
    val messagePictures = remember(item.key) { mutableStateMapOf<Uri, ImageBitmap>() }
    val wanted = item.messages.mapNotNull { it.picture }.distinct()
    LaunchedEffect(item.key, wanted) {
        messagePictures.keys.retainAll(wanted.toSet())
        wanted.forEach { uri ->
            if (uri !in messagePictures) withContext(Dispatchers.IO) { messagePicture(uri)?.asImageBitmap() }?.let { messagePictures[uri] = it }
        }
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
                        AppIcon(item, appIcon, Modifier.size(16.dp))
                        Text(" ${item.appName}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (item.fromPhone) PhoneMark(phoneAway)
                    }
                }
                item { Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.transformedHeight(this, spec)) }
                item.chronometer?.let { item { Text(chronometerTime(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.transformedHeight(this, spec)) } }
                // A conversation: its messages one after another, each with who wrote it and its picture in its place
                // (bridge LOGIKA-4 D78); a tap on one runs the content intent too
                if (item.messages.isNotEmpty()) {
                    items(item.messages.size) { index ->
                        val message = item.messages[index]
                        val content = item.contentIntent
                        // Until it is read, and when it can't be: the message's words, which stand in for it
                        val shown = message.picture?.let { messagePictures[it] }
                        // A card each, as the list's rows: on the black background one message couldn't be told from the
                        // next (owner's test). Wear M3's title card with its own colors, type and transformation: who wrote
                        // it and when in its header, apart from the words (owner)
                        TitleCard(
                            onClick = { if (content != null) onOpen(content) },
                            title = { message.sender?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                            time = if (message.time > 0) ({ Text(messageTime(message.time)) }) else null,
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                // The picture, its words under it: as the phone's Messages and other messengers have it (owner)
                                if (shown != null) {
                                    Image(shown, contentDescription = message.pictureText.takeIf { it.isNotBlank() }, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium))
                                } else if (message.pictureText.isNotBlank()) {
                                    Text(message.pictureText, style = MaterialTheme.typography.bodyMedium)
                                }
                                if (message.text.isNotBlank()) Text(message.text, style = MaterialTheme.typography.bodyMedium, modifier = if (message.picture != null) Modifier.padding(top = 4.dp) else Modifier)
                            }
                        }
                    }
                } else if (item.fullText.isNotEmpty()) {
                    item {
                        // A tap on the text runs the content intent too (Android's standard, SPEC §3.7.3)
                        val content = item.contentIntent
                        Text(
                            item.fullText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .transformedHeight(this, spec)
                                .then(if (content != null) Modifier.clickable { onOpen(content) } else Modifier),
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
                        onClick = { onAction(action) },
                        enabled = actionsEnabled,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        // Without an icon a button's text is centered (Wear M3); it is only when the text takes the button's width
                        label = { Text(action.title, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                item.contentIntent?.let { intent ->
                    item {
                        Button(
                            onClick = { onOpen(intent) },
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            icon = { AppIcon(item, appIcon, Modifier.size(ButtonDefaults.IconSize), avatar = false) },
                            label = { Text(stringResource(R.string.button_open)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Replying to a notification (LOGIKA-3 D66): under the conversation's name the texts to send with one tap – the app's
 * own suggestions, then the phone's quick replies – and the keyboard last. The quick replies and the keyboard only
 * where the app takes any text. A tap sends at once.
 */
@Composable
fun ReplyScreen(title: String, reply: ReplyInput, quickReplies: List<String>, enabled: Boolean, onSend: (String) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val entry = remember { TextEntryState() }
    val hint = stringResource(R.string.label_reply)
    val entrySpec = remember(hint) {
        TextEntrySpec(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, EditorInfo.IME_ACTION_SEND, hint)
    }
    // The app's suggestions first; a quick reply that says the same isn't listed twice
    val texts = remember(reply, quickReplies) { (reply.choices + if (reply.freeForm) quickReplies else emptyList()).distinct() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                items(texts) { text ->
                    Button(
                        onClick = { onSend(text) },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        label = { Text(text, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                if (reply.freeForm) {
                    item {
                        Button(
                            onClick = { entry.open("") },
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).textEntry(entry, entrySpec) { typed -> typed.trim().takeIf { it.isNotEmpty() }?.let(onSend) },
                            transformation = SurfaceTransformation(spec),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                            icon = { Icon(painterResource(R.drawable.ic_keyboard), contentDescription = null) },
                            label = { Text(stringResource(R.string.button_keyboard)) },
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
    /** The phone isn't connected: a notification from it says so by its mark. */
    phoneAway: Boolean,
    onOpen: (NotificationItem) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                items(items.sortedByDescending { it.time }, key = { it.key }) { item ->
                    NotificationCard(NotificationEntry(item, 1, listOf(item.key)), appIcon, Modifier.fillMaxWidth().transformedHeight(this, spec), SurfaceTransformation(spec), phoneAway) { onOpen(item) }
                }
            }
        }
    }
}

/**
 * The preview of a new notification ([item]; null: none), from the bottom edge (SPEC §3.7.6): a tap opens it, a swipe
 * down puts it away. The last one shown stays while it slides away; on battery saver ([reducedMotion]) it comes and
 * goes without motion.
 *
 * @param asNow The notification as it is now: its avatar comes a moment after it, and a watch locked meanwhile shows
 *   what a locked watch shows (review); null: nothing of it is shown
 * @param onGone Nothing of the preview is on the screen any more
 */
@Composable
fun Peek(
    item: NotificationItem?,
    asNow: (NotificationItem) -> NotificationItem?,
    appIcon: (String) -> Drawable?,
    phoneAway: Boolean,
    reducedMotion: Boolean,
    onAway: () -> Unit,
    onOpen: (NotificationItem) -> Unit,
    modifier: Modifier = Modifier,
    onGone: () -> Unit = {},
) {
    var last by remember { mutableStateOf<NotificationItem?>(null) }
    item?.let { last = it }
    // From out of sight also where the preview is all there is, in a window that comes up with it
    val showing = remember { MutableTransitionState(false) }
    showing.targetState = item != null
    val gone = showing.isIdle && !showing.currentState
    LaunchedEffect(gone) { if (gone) onGone() }
    AnimatedVisibility(
        visibleState = showing,
        enter = if (reducedMotion) EnterTransition.None else slideInVertically { it },
        exit = if (reducedMotion) ExitTransition.None else slideOutVertically { it },
        modifier = modifier,
    ) {
        val card = last?.let(asNow) ?: return@AnimatedVisibility
        Box(
            Modifier.pointerInput(card.key) {
                // The whole way the finger went, however slowly
                var way = 0f
                detectVerticalDragGestures(onDragStart = { way = 0f }) { _, dy ->
                    way += dy
                    if (way > PEEK_AWAY.toPx()) onAway()
                }
            },
        ) {
            PeekCard(NotificationEntry(card, 1, listOf(card.key)), appIcon, phoneAway) { onOpen(card) }
        }
    }
}

@Composable
private fun PeekCard(entry: NotificationEntry, appIcon: (String) -> Drawable?, phoneAway: Boolean, onOpen: () -> Unit) {
    NotificationCard(
        entry,
        appIcon,
        Modifier.width(PEEK_WIDTH).clip(RoundedCornerShape(24.dp)),
        transformation = null,
        phoneAway = phoneAway,
        onClick = onOpen,
    )
}

/**
 * The mark of a notification from the phone, after its app's name (SPEC §3.7.7). While the phone isn't connected
 * ([away]) it is the phone struck through: each of the phone's notifications says so itself, in place of a line of
 * its own above them (owner, 20 Dec 2026).
 */
@Composable
private fun PhoneMark(away: Boolean) {
    Icon(
        painterResource(if (away) R.drawable.ic_mobile_off else R.drawable.ic_mobile),
        contentDescription = stringResource(if (away) R.string.phone_not_connected else R.string.label_from_phone),
        modifier = Modifier.padding(start = 4.dp).size(12.dp),
    )
}

/** The size an icon is drawn at: that of the largest place there is for one, twice the smallest. */
private val ICON_DRAWN = 32.dp

/**
 * Whose notification it is: its avatar, round, when it carries one (bridge LOGIKA-4 D76); else the app's icon – the
 * watch app's, or for a notification from the phone the one it carries.
 */
@Composable
private fun AppIcon(item: NotificationItem, appIcon: (String) -> Drawable?, modifier: Modifier, avatar: Boolean = true) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { ICON_DRAWN.roundToPx() }
    val shownAvatar = item.avatar.takeIf { avatar }
    val avatarImage by produceState<ImageBitmap?>(null, shownAvatar) {
        value = shownAvatar?.let { withContext(Dispatchers.IO) { imageOf(px, crop = true) { it.icon.loadDrawable(context) } } }
    }
    val icon by produceState<ImageBitmap?>(null, item.packageName, item.icon) {
        value = withContext(Dispatchers.IO) { imageOf(px) { item.icon?.icon?.loadDrawable(context) ?: appIcon(item.packageName) } }
    }
    Box(modifier) {
        val picture = avatarImage
        if (shownAvatar != null && picture != null) {
            Image(picture, contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
        } else {
            icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
        }
    }
}
