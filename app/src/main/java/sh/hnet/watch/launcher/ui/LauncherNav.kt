package sh.hnet.watch.launcher.ui

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import sh.hnet.watch.launcher.media.PlaybackInfo
import androidx.compose.runtime.produceState
import sh.hnet.watch.launcher.notifications.NotificationAction
import sh.hnet.watch.launcher.device.BridgeContract
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onPreRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import java.text.Collator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.face.FaceId
import sh.hnet.watch.launcher.face.FaceState
import sh.hnet.watch.launcher.face.SlotSource
import sh.hnet.watch.launcher.face.installedFaces
import sh.hnet.watch.launcher.lock.LockStatus
import sh.hnet.watch.launcher.lock.UnlockGate
import sh.hnet.watch.launcher.notifications.NotificationEntry
import sh.hnet.watch.launcher.notifications.NotificationItem
import sh.hnet.watch.launcher.notifications.forLockedWatch
import sh.hnet.watch.launcher.settings.LauncherOption

/** The launcher's screens above the face (SPEC §3); the face is the root of the back stack. */
sealed interface Route {
    data object Face : Route
    data object Picker : Route
    data object AllFaces : Route
    data object Apps : Route
    data object QuickWifi : Route
    data object QuickBluetooth : Route
    data object QuickBrightness : Route
    data object Flashlight : Route
    data object PowerMenu : Route
    data class Notification(val key: String) : Route
    data class NotificationGroup(val groupKey: String) : Route

    /** Replying with the action at [action] of the notification [key], the one named [title]. */
    data class Reply(val key: String, val action: Int, val title: String) : Route
    data object Playback : Route
}

/** How long the charging ring shows (SPEC §3.2.4). */
private const val CHARGING_RING_MS = 3000L

/** How long a peek shows, and how long after it came a wrist raise still shows it (SPEC §3.7.6). */
private const val PEEK_MS = 4000L
private const val PEEK_AFTER_WAKE_MS = 10_000L

@Composable
fun LauncherNav(
    backStack: SnapshotStateList<Route>,
    panels: PanelState,
    /** What a locked watch does only after the PIN (D35). */
    gate: UnlockGate,
) {
    val context = LocalContext.current
    val app = context.applicationContext as LauncherApplication
    val scope = rememberCoroutineScope()
    val faceState by app.faceHost.state.collectAsState()
    val status by app.status.status.collectAsState()
    val apps by app.apps.apps.collectAsState()
    val visibility by app.settings.faceVisibility.collectAsState(null)
    val quickState by app.quick.state.collectAsState()
    val items by app.notifications.items.collectAsState()
    val phoneConnected by app.phone.connected.collectAsState()
    val phoneAway by app.phone.away.collectAsState()
    val unread by app.notifications.unread.collectAsState()
    val screenOn by app.wake.screenOn.collectAsState()
    val ambient by app.ambient.active.collectAsState()
    val ambientNow by app.ambient.now.collectAsState()
    val lock by app.lock.status.collectAsState()
    var faces by remember { mutableStateOf(installedFaces(context)) }
    // With the face it is of: the face may change under an open picker (chosen from the phone)
    var currentImage by remember { mutableStateOf<Pair<FaceId, Bitmap>?>(null) }
    var chargingRing by remember { mutableStateOf(false) }
    var openingPicker by remember { mutableStateOf(false) }
    var peek by remember { mutableStateOf<NotificationEntry?>(null) }
    var pendingPeek by remember { mutableStateOf<Pair<NotificationItem, Long>?>(null) }
    /** A notification as the watch shows it now: on a locked watch per D36 B, null when hidden. */
    fun shown(item: NotificationItem, status: LockStatus = lock): NotificationItem? =
        if (status.locked) item.forLockedWatch(status.notifications) else item
    val entries = remember(items, lock) { app.notifications.entries(items.mapNotNull { shown(it) }) }
    // The dot: a notification arrived since the list was opened, one the watch shows as it is now
    val anyUnread = remember(unread, items, lock) { items.any { it.key in unread && shown(it) != null } }

    LaunchedEffect(Unit) {
        app.wake.chargerConnected.collect {
            chargingRing = true
            delay(CHARGING_RING_MS)
            chargingRing = false
        }
    }
    // New notifications peek over the face; with the screen off, a wrist raise within 10 s shows them (§3.7.6)
    LaunchedEffect(Unit) {
        app.notifications.peeks.collect { new ->
            // The always-on screen as a screen that is off: it begins a moment before the system says the screen went off
            if (!app.wake.screenOn.value || app.ambient.active.value) {
                pendingPeek = new.item to new.at
            } else if (app.homeInFront && backStack.size == 1 && panels.panel == null) {
                // As the watch is now (the face's state may be a frame behind); hidden on a locked watch: no peek
                shown(new.item, app.lock.status.value)?.let { peek = NotificationEntry(it, 1, listOf(it.key)) }
            }
        }
    }
    LaunchedEffect(Unit) {
        app.wake.wakes.collect {
            val waiting = pendingPeek
            pendingPeek = null
            if (waiting != null && SystemClock.elapsedRealtime() - waiting.second < PEEK_AFTER_WAKE_MS) {
                // The watch may have locked while the screen was off: shown as it is now
                app.lock.refresh()
                shown(waiting.first, app.lock.status.value)?.let { peek = NotificationEntry(it, 1, listOf(it.key)) }
            }
        }
    }
    LaunchedEffect(peek) {
        if (peek != null) {
            delay(PEEK_MS)
            peek = null
        }
    }
    // The dot goes when the list is open, not when a drag only started to open it (SPEC §3.7.8)
    val listOpen = panels.panel == Panel.NOTIFICATIONS && panels.progress >= 1f
    LaunchedEffect(listOpen) {
        if (listOpen) app.notifications.markRead()
    }

    val failed = (faceState as? FaceState.Failed)?.face
    val reducedMotion = status.batterySaver
    // The lighter variant without motion on battery saver (SPEC §3.11)
    val spatial = if (reducedMotion) null else MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    fun isVisible(face: FaceId) = visibility?.isVisible(face) ?: false
    /** Opens a notification or its group; on a locked watch after the PIN (D35), then in full. */
    fun openNotification(entry: NotificationEntry) = gate.run {
        val group = entry.newest.groupKey
        backStack.add(if (entry.isGroup && group != null) Route.NotificationGroup(group) else Route.Notification(entry.newest.key))
    }
    val appIcon = { packageName: String -> app.apps.packageIcon(packageName) }
    val haptics = LocalHapticFeedback.current
    var cantOpen by remember { mutableStateOf(false) }

    // What is played, while there is something to show: playing, or paused for less than a minute (D71). The minute
    // is counted again when the screen comes on – nothing counts while the watch sleeps
    val playing by app.playback.info.collectAsState()
    val playingShown by produceState<PlaybackInfo?>(null, playing, screenOn) {
        val now = playing
        if (now == null || !now.shownAt(SystemClock.elapsedRealtime())) {
            value = null
            return@produceState
        }
        value = now
        if (!now.playing && !now.buffering) {
            delay((now.positionAt + PlaybackInfo.PAUSED_SHOWN_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            value = null
        }
    }

    // The playback screen shows by itself from a start on (watch link SPEC §4.2.5; owner, 18 Dec 2026), until the user
    // leaves it: then not again before the next start. Over the launcher's other screens too (owner), but not over the
    // power menu, the keyboard, the flashlight or the faces; behind another app it waits for the launcher to be back.
    // Put away by the watch itself (a lock), it is back. With the screen off it doesn't wake the watch. Not on a locked
    // watch: nothing appears before the PIN.
    val startedAt by app.playback.startedAt.collectAsState()
    val dismissedStart by app.playback.dismissedStart.collectAsState()
    val optionValues by app.optionValues.collectAsState()
    val homeFront by app.homeFront.collectAsState()
    val autoShowBlocked = lock.locked || backStack.any { it is Route.PowerMenu || it is Route.Reply || it is Route.Flashlight || it is Route.Picker || it is Route.AllFaces }
    val autoShowNow = app.playbackTakesFace(startedAt, dismissedStart, optionValues, playingShown != null) && screenOn && !ambient && homeFront && !autoShowBlocked
    LaunchedEffect(autoShowNow, Route.Playback in backStack) {
        if (autoShowNow && Route.Playback !in backStack) backStack.add(Route.Playback)
    }

    // An action of a phone notification: waiting for the phone's answer, then what it said ([BridgeContract]'s results)
    var phoneActionRunning by remember { mutableStateOf(false) }
    var phoneActionResult by remember { mutableStateOf<Int?>(null) }

    /**
     * Runs [action] of [item], with [text] for a reply. A watch app's action runs and the notification's screens close
     * (as before); a phone notification's waits for the phone: done or to be opened there, the screens close under the
     * pop-up; not done, they stay.
     */
    fun runAction(item: NotificationItem, action: NotificationAction, text: String?) {
        fun leave() = backStack.removeAll { it is Route.Notification && it.key == item.key || it is Route.Reply && it.key == item.key }
        if (!item.fromPhone) {
            app.notifications.run(action, text)
            leave()
            return
        }
        // One at a time: a second tap before the buttons are drawn disabled
        if (phoneActionRunning) return
        phoneActionRunning = true
        val sent = app.notifications.run(action, text) { code ->
            phoneActionRunning = false
            phoneActionResult = code
            if (code == BridgeContract.ACTION_DONE || code == BridgeContract.ACTION_OPEN_ON_PHONE) leave()
        }
        if (!sent) {
            phoneActionRunning = false
            phoneActionResult = BridgeContract.ACTION_FAILED
        }
    }
    /** Starts an activity; false when there is none to start (the persistent process must not crash on it). */
    fun tryStart(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        // An activity behind a permission the launcher doesn't hold (Settings' WIFI_CONNECT before Settings is installed)
        false
    }
    var rotaryHeight by remember { mutableFloatStateOf(1f) }

    AppScaffold(containerColor = Color.Transparent, timeText = {}) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                // The crown over the face and its panels (PanelState.onRotary); screens above the face scroll by themselves
                .onPreRotaryScrollEvent { event ->
                    backStack.size == 1 && !ambient && panels.onRotary(event.verticalScrollPixels, rotaryHeight, scope, spatial) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                },
        ) {
            val height = constraints.maxHeight.toFloat()
            rotaryHeight = height
            // The face lies under the navigation, not in it: Wear's SwipeToDismissBox paints its foreground screen's
            // background (black), which would hide the face drawn in the wallpaper layer
            FaceScreen(
                interactive = backStack.size == 1 && panels.panel == null && !ambient,
                dragEnabled = backStack.size == 1 && !ambient,
                ambient = ambient,
                ambientNow = ambientNow,
                state = faceState,
                status = status,
                marksBand = app.profile.marksBand(faceState.face),
                chargingRingVisible = chargingRing,
                unread = anyUnread,
                locked = lock.locked,
                playing = playingShown?.playing == true,
                onPlayback = { if (Route.Playback !in backStack) backStack.add(Route.Playback) },
                // Only the PIN, then the face as it was (owner, 17 Dec 2026)
                onLockedTap = { gate.afterUnlock { } },
                onSlotTap = { x, y ->
                    val tap = app.faceHost.slotAt(x, y)
                    when (tap?.source) {
                        null -> false
                        // The battery: its page in Settings, by Android's own action for it
                        is SlotSource.Battery -> {
                            gate.run { if (!tryStart(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) cantOpen = true }
                            true
                        }
                        // The day of the week leads nowhere: the watch has no calendar
                        is SlotSource.DayOfWeek -> true
                        // What an app's source said a tap opens (Zdrowie for the steps); another app, so past the PIN
                        is SlotSource.App -> {
                            tap.action?.let { action ->
                                gate.run {
                                    try {
                                        action.send()
                                    } catch (e: PendingIntent.CanceledException) {
                                        cantOpen = true
                                    }
                                }
                            }
                            true
                        }
                    }
                },
                onLongPress = {
                    // The picker and the editor need the PIN on a locked watch (D35)
                    if (!openingPicker) gate.run {
                        openingPicker = true
                        scope.launch {
                            faces = installedFaces(context)
                            val face = app.faceHost.state.value.face
                            currentImage = app.faceHost.renderCurrent()?.let { face to it }
                            app.faceHost.dismissFailureNote()
                            // Only from the face: a crown press meanwhile went elsewhere
                            if (backStack.size == 1 && panels.panel == null) backStack.add(Route.Picker)
                            openingPicker = false
                        }
                    }
                },
                // Both panels open on a locked watch too (owner, 17 Dec 2026, D35 B – as AOSP 11's quick settings on a
                // phone's lock screen: the PIN protects the data, not the switches); leaving quick settings for a list or
                // another app asks for the PIN (QuickSettingsPanel's onOpen and onSettings below)
                onDragStart = { down -> panels.start(if (down) Panel.QUICK else Panel.NOTIFICATIONS) },
                onDrag = { dy -> panels.dragBy(dy, height) },
                onDragEnd = { panels.settle(scope, spatial) },
            )

            // A peek over the face, from the bottom; a swipe down on the card puts it away (SPEC §3.7.6). The last
            // one shown stays composed while it slides away; on battery saver it appears and goes without motion.
            var lastPeek by remember { mutableStateOf<NotificationEntry?>(null) }
            peek?.let { lastPeek = it }
            AnimatedVisibility(
                visible = peek != null && backStack.size == 1 && panels.panel == null && !ambient,
                enter = if (reducedMotion) EnterTransition.None else slideInVertically { it },
                exit = if (reducedMotion) ExitTransition.None else slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                lastPeek?.let { first ->
                    // As the notification is now: its avatar comes a moment after it, and a watch locked meanwhile
                    // shows what a locked watch shows (review). Gone already: as it was, while the card slides away
                    val now = items.firstOrNull { it.key == first.newest.key }
                    val card = if (now == null) first else shown(now)?.let { NotificationEntry(it, 1, listOf(it.key)) }
                    if (card != null) {
                        Box(
                            Modifier.pointerInput(card.newest.key) {
                                detectVerticalDragGestures { _, dy -> if (dy > 8f) peek = null }
                            },
                        ) {
                            PeekCard(card, appIcon, phoneAway = phoneConnected == false) {
                                peek = null
                                openNotification(card)
                            }
                        }
                    }
                }
            }

            // Quick settings from the top, notifications from the bottom, following the finger (LOGIKA §12)
            val panel = panels.panel
            BackHandler(enabled = panel != null && backStack.size == 1) { panels.dismiss() }
            if (panel != null) {
                val direction = if (panel == Panel.QUICK) -1f else 1f
                Box(Modifier.fillMaxSize().graphicsLayer { translationY = direction * (1f - panels.progress) * height }) {
                    SwipeToDismissBox(
                        onDismissed = { panels.dismiss() },
                        userSwipeEnabled = backStack.size == 1,
                    ) { isBackground ->
                        // Behind the panel while it's swiped away: the face, drawn in the wallpaper layer
                        if (isBackground) return@SwipeToDismissBox
                        when (panel) {
                            Panel.QUICK -> Box(
                                Modifier.fillMaxSize().pointerInput(height, spatial) {
                                    detectVerticalDragGestures(
                                        onDragEnd = { panels.settle(scope, spatial) },
                                        onDragCancel = { panels.settle(scope, spatial) },
                                    ) { change, dy ->
                                        change.consume()
                                        panels.dragBy(dy, height)
                                    }
                                },
                            ) {
                                QuickSettingsPanel(
                                    state = quickState,
                                    status = status,
                                    doNotDisturb = status.doNotDisturb,
                                    quick = app.quick,
                                    phoneAway = phoneAway,
                                    onDoNotDisturb = app.notifications::setDoNotDisturb,
                                    onOpen = { route ->
                                        // The networks' and devices' lists need the PIN on a locked watch; brightness, the flashlight and the power menu don't (D35 B)
                                        if (route == Route.QuickWifi || route == Route.QuickBluetooth) gate.run { backStack.add(route) } else backStack.add(route)
                                    },
                                    onSettings = { gate.run { if (!tryStart(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) cantOpen = true } },
                                    // Another app, so behind the PIN on a locked watch – as Settings itself; the stepper it stands in for isn't
                                    onBrightnessSettings = {
                                        gate.run { if (!tryStart(Intent(SETTINGS_BRIGHTNESS).setPackage(SETTINGS_PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) cantOpen = true }
                                    },
                                    onTop = backStack.size == 1,
                                )
                            }
                            Panel.NOTIFICATIONS -> NotificationsPanel(
                                entries = entries,
                                onAtTop = { panels.listAtTop = it },
                                onTop = backStack.size == 1,
                                appIcon = appIcon,
                                closeConnection = remember(height, spatial) { panels.closeConnection(scope, height, spatial) },
                                onOpen = ::openNotification,
                                onDismiss = app.notifications::commitDismiss,
                                gate = gate,
                                // Not known yet (the bridge not asked, a new process): nothing said
                                phoneAway = phoneConnected == false,
                                playing = playingShown,
                                playback = app.playback,
                                onOpenPlayback = { if (Route.Playback !in backStack) backStack.add(Route.Playback) },
                            )
                        }
                    }
                }
            }

            if (backStack.size > 1) NavDisplay(
                backStack = backStack,
                onBack = {
                    // Left by the user: the playback screen doesn't show by itself again before the next start
                    if (backStack.lastOrNull() == Route.Playback) app.playback.dismissStart()
                    backStack.removeLastOrNull()
                },
                sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
                entryProvider = entryProvider {
                    // Under the screens above it, the real face (below the NavDisplay) shows through while Back is swiped
                    entry<Route.Face> { Box(Modifier.fillMaxSize()) }
                    entry<Route.Picker> {
                        // The full-size image of the face is kept only while the picker is open (SPEC §6)
                        DisposableEffect(Unit) { onDispose { currentImage = null } }
                        val current = faceState.face
                        // The current face first, then the other visible faces A–Z (SPEC §3.4)
                        val collator = remember { Collator.getInstance() }
                        val shown = faces.filter { it.id == current } +
                            faces.filter { it.id != current && isVisible(it.id) }.sortedWith { a, b -> collator.compare(a.name, b.name) }
                        PickerScreen(
                            faces = shown,
                            current = current,
                            failed = failed,
                            currentImage = currentImage?.takeIf { it.first == current }?.second,
                            canEdit = faceState is FaceState.Running,
                            visibleCount = faces.count { it.id == current || isVisible(it.id) },
                            status = status,
                            onChoose = { face ->
                                app.faceHost.select(face)
                                backStack.retainAll(listOf(Route.Face))
                            },
                            onEdit = { face -> if (tryStart(app.faceHost.editIntent(face))) app.faceHost.editStarted() else cantOpen = true },
                            onAllFaces = { backStack.add(Route.AllFaces) },
                            reducedMotion = reducedMotion,
                        )
                    }
                    entry<Route.AllFaces> {
                        AllFacesScreen(
                            faces = faces,
                            visible = ::isVisible,
                            current = faceState.face,
                            failed = failed,
                            onVisibleChange = { face, visible ->
                                scope.launch { app.settings.setFaceVisible(face, visible) }
                            },
                        )
                    }
                    entry<Route.Apps> {
                        AppsScreen(
                            apps = apps,
                            loadIcon = app.apps::icon,
                            onOpen = { entry, options -> app.apps.open(entry, options?.toBundle()) },
                        )
                    }
                    entry<Route.QuickWifi> {
                        WifiScreen(app.quick, onPassword = { network ->
                            val connect = Intent(SETTINGS_WIFI_CONNECT)
                                .setPackage(SETTINGS_PACKAGE)
                                .putExtra(SETTINGS_EXTRA_SSID, network.ssid)
                                .putExtra(SETTINGS_EXTRA_SECURITY, network.security ?: return@WifiScreen)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            if (!tryStart(connect)) cantOpen = true
                        })
                    }
                    entry<Route.QuickBluetooth> { BluetoothScreen(app.quick) }
                    entry<Route.QuickBrightness> { BrightnessScreen(app.quick) }
                    entry<Route.Flashlight> {
                        FlashlightScreen(screenOn = screenOn, onOff = { backStack.remove(Route.Flashlight) })
                    }
                    entry<Route.PowerMenu> {
                        val developer = remember { Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0 }
                        PowerMenuScreen(developerOptions = developer) { action ->
                            val perform: () -> Unit = {
                                scope.launch {
                                    // Let "Powering off…" draw first; the call doesn't return when it works
                                    delay(300)
                                    val done = withContext(Dispatchers.IO) { app.power.perform(action) }
                                    if (!done) backStack.remove(Route.PowerMenu)
                                }
                            }
                            // Power off and restart work on a locked watch; the bootloader and recovery need the PIN (D35)
                            if (action.whileLocked) perform() else gate.run(onCancelled = { backStack.remove(Route.PowerMenu) }, action = perform)
                        }
                    }
                    entry<Route.Notification> { route ->
                        val item = items.firstOrNull { it.key == route.key }
                        if (item == null) {
                            // Gone meanwhile (dismissed elsewhere, or the app canceled it)
                            LaunchedEffect(Unit) { backStack.remove(route) }
                        } else {
                            NotificationScreen(
                                item = item,
                                appIcon = appIcon,
                                picture = { app.notifications.picture(item.key) },
                                messagePicture = { app.notifications.messagePicture(it) },
                                // Reached only after the PIN on a locked watch (the face comes back as the screen
                                // goes off); gated still, as everything acting on a notification (D35)
                                onOpen = { intent ->
                                    gate.run {
                                        app.notifications.send(intent)
                                        // Opened: an auto-cancel notification goes, as SystemUI does on a tap
                                        if (item.autoCancel) app.notifications.commitDismiss(listOf(item.key))
                                        backStack.remove(route)
                                    }
                                },
                                onAction = { action ->
                                    gate.run {
                                        // A reply asks for its text first
                                        if (action.reply != null) backStack.add(Route.Reply(item.key, item.actions.indexOf(action), action.title)) else runAction(item, action, null)
                                    }
                                },
                                // The phone's actions need the phone (SPEC §3.7.7), one at a time
                                actionsEnabled = !item.fromPhone || (phoneConnected != false && !phoneActionRunning),
                                phoneAway = phoneConnected == false,
                                onDismiss = {
                                    gate.run {
                                        app.notifications.commitDismiss(listOf(item.key))
                                        backStack.remove(route)
                                    }
                                },
                            )
                        }
                    }
                    entry<Route.Reply> { route ->
                        val item = items.firstOrNull { it.key == route.key }
                        // The same action still: one that took its place meanwhile doesn't get the text (review)
                        val action = item?.actions?.getOrNull(route.action)?.takeIf { it.title == route.title }
                        val reply = action?.reply
                        if (item == null || action == null || reply == null) {
                            // The notification is gone, or it changed and the action with it
                            LaunchedEffect(Unit) { backStack.remove(route) }
                        } else {
                            // The phone's quick replies for any reply that takes free text (D43), read as the screen opens
                            val quickReplies by produceState(emptyList<String>(), route) { value = app.phone.quickReplies() }
                            ReplyScreen(
                                title = item.title,
                                reply = reply,
                                quickReplies = quickReplies,
                                enabled = !item.fromPhone || (phoneConnected != false && !phoneActionRunning),
                                onSend = { text -> gate.run { runAction(item, action, text) } },
                            )
                        }
                    }
                    entry<Route.Playback> {
                        // The last thing shown stays while the screen leaves: the playback ended (or was paused a
                        // minute ago), and after 3 s the screen gives way (watch link SPEC §4.2.2)
                        var last by remember { mutableStateOf(playingShown) }
                        playingShown?.let { last = it }
                        val ended = playingShown == null
                        LaunchedEffect(ended) {
                            if (ended) {
                                delay(PLAYBACK_ENDED_MS)
                                backStack.remove(Route.Playback)
                            }
                        }
                        last?.let { info ->
                            val away = phoneConnected == false
                            PlaybackScreen(info, app.playback, phoneAway = away, controlsEnabled = !ended && !(away && info.fromPhone), screenOn = screenOn)
                        }
                    }
                    entry<Route.NotificationGroup> { route ->
                        val group = items.filter { it.groupKey == route.groupKey }
                        if (group.isEmpty()) {
                            LaunchedEffect(Unit) { backStack.remove(route) }
                        } else {
                            NotificationGroupScreen(group, appIcon, phoneAway = phoneConnected == false) { backStack.add(Route.Notification(it.key)) }
                        }
                    }
                },
            )
            CantOpenPopup(cantOpen) { cantOpen = false }
            DoneOnPhonePopup(phoneActionResult == BridgeContract.ACTION_DONE) { phoneActionResult = null }
            OpenOnPhonePopup(phoneActionResult == BridgeContract.ACTION_OPEN_ON_PHONE) { phoneActionResult = null }
            NotDoneOnPhonePopup(phoneActionResult != null && phoneActionResult != BridgeContract.ACTION_DONE && phoneActionResult != BridgeContract.ACTION_OPEN_ON_PHONE) { phoneActionResult = null }
        }
    }
}

/** How long the playback screen stays once the playback ended (watch link SPEC §4.2.2). */
private const val PLAYBACK_ENDED_MS = 3_000L

/** Settings' entry for a network that needs a password (Settings SPEC §3.2.3): its action, package and extras; the launcher holds its permission. */
private const val SETTINGS_PACKAGE = "sh.hnet.watch.settings"
private const val SETTINGS_WIFI_CONNECT = "sh.hnet.watch.settings.action.WIFI_CONNECT"
private const val SETTINGS_BRIGHTNESS = "sh.hnet.watch.settings.action.BRIGHTNESS"
private const val SETTINGS_EXTRA_SSID = "sh.hnet.watch.settings.extra.SSID"
private const val SETTINGS_EXTRA_SECURITY = "sh.hnet.watch.settings.extra.SECURITY"
