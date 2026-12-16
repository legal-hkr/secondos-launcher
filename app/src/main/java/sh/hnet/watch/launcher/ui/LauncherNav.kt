package sh.hnet.watch.launcher.ui

import android.content.ActivityNotFoundException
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CurvedTextDefaults
import androidx.wear.compose.material3.FailureConfirmationDialog
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.material3.curvedText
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
import sh.hnet.watch.launcher.face.installedFaces
import sh.hnet.watch.launcher.notifications.NotificationEntry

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
    val unread by app.notifications.unread.collectAsState()
    val screenOn by app.wake.screenOn.collectAsState()
    var faces by remember { mutableStateOf(installedFaces(context)) }
    var currentImage by remember { mutableStateOf<Bitmap?>(null) }
    var chargingRing by remember { mutableStateOf(false) }
    var openingPicker by remember { mutableStateOf(false) }
    var peek by remember { mutableStateOf<NotificationEntry?>(null) }
    var pendingPeek by remember { mutableStateOf<Pair<NotificationEntry, Long>?>(null) }
    val entries = remember(items) { app.notifications.entries(items) }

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
            val entry = NotificationEntry(new.item, 1, listOf(new.item.key))
            if (!app.wake.screenOn.value) {
                pendingPeek = entry to new.at
            } else if (app.homeInFront && backStack.size == 1 && panels.panel == null) {
                peek = entry
            }
        }
    }
    LaunchedEffect(Unit) {
        app.wake.wakes.collect {
            val waiting = pendingPeek
            pendingPeek = null
            if (waiting != null && SystemClock.elapsedRealtime() - waiting.second < PEEK_AFTER_WAKE_MS) peek = waiting.first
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
    fun openNotification(entry: NotificationEntry) {
        val group = entry.newest.groupKey
        backStack.add(if (entry.isGroup && group != null) Route.NotificationGroup(group) else Route.Notification(entry.newest.key))
    }
    val appIcon = { packageName: String -> app.apps.packageIcon(packageName) }
    val haptics = LocalHapticFeedback.current
    var cantOpen by remember { mutableStateOf(false) }
    val cantOpenText = stringResource(R.string.error_cant_open)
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
                    backStack.size == 1 && panels.onRotary(event.verticalScrollPixels, rotaryHeight, scope, spatial) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                },
        ) {
            val height = constraints.maxHeight.toFloat()
            rotaryHeight = height
            // The face lies under the navigation, not in it: Wear's SwipeToDismissBox paints its foreground screen's
            // background (black), which would hide the face drawn in the wallpaper layer
            FaceScreen(
                interactive = backStack.size == 1 && panels.panel == null,
                dragEnabled = backStack.size == 1,
                state = faceState,
                status = status,
                marksBand = app.profile.marksBand(faceState.face),
                chargingRingVisible = chargingRing,
                unread = unread,
                onLongPress = {
                    if (!openingPicker) {
                        openingPicker = true
                        scope.launch {
                            faces = installedFaces(context)
                            currentImage = app.faceHost.renderCurrent()
                            app.faceHost.dismissFailureNote()
                            // Only from the face: a crown press meanwhile went elsewhere
                            if (backStack.size == 1 && panels.panel == null) backStack.add(Route.Picker)
                            openingPicker = false
                        }
                    }
                },
                onDragStart = { down -> panels.start(if (down) Panel.QUICK else Panel.NOTIFICATIONS) },
                onDrag = { dy -> panels.dragBy(dy, height) },
                onDragEnd = { panels.settle(scope, spatial) },
            )

            // A peek over the face, from the bottom; a swipe down on the card puts it away (SPEC §3.7.6). The last
            // one shown stays composed while it slides away; on battery saver it appears and goes without motion.
            var lastPeek by remember { mutableStateOf<NotificationEntry?>(null) }
            peek?.let { lastPeek = it }
            AnimatedVisibility(
                visible = peek != null && backStack.size == 1 && panels.panel == null,
                enter = if (reducedMotion) EnterTransition.None else slideInVertically { it },
                exit = if (reducedMotion) ExitTransition.None else slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                lastPeek?.let { shown ->
                    Box(
                        Modifier.pointerInput(shown) {
                            detectVerticalDragGestures { _, dy -> if (dy > 8f) peek = null }
                        },
                    ) {
                        PeekCard(shown, appIcon) {
                            peek = null
                            openNotification(shown)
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
                                    onDoNotDisturb = app.notifications::setDoNotDisturb,
                                    onOpen = { backStack.add(it) },
                                    onSettings = { if (!tryStart(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) cantOpen = true },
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
                                onHide = app.notifications::hide,
                                onUndo = app.notifications::undoDismiss,
                                onCommit = app.notifications::commitDismiss,
                            )
                        }
                    }
                }
            }

            if (backStack.size > 1) NavDisplay(
                backStack = backStack,
                onBack = { backStack.removeLastOrNull() },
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
                            currentImage = currentImage,
                            canEdit = faceState is FaceState.Running,
                            visibleCount = faces.count { it.id == current || isVisible(it.id) },
                            status = status,
                            onChoose = { face ->
                                app.faceHost.select(face)
                                backStack.retainAll(listOf(Route.Face))
                            },
                            onEdit = { face -> if (!tryStart(app.faceHost.editIntent(face))) cantOpen = true },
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
                            scope.launch {
                                // Let "Powering off…" draw first; the call doesn't return when it works
                                delay(300)
                                val done = withContext(Dispatchers.IO) { app.power.perform(action) }
                                if (!done) backStack.remove(Route.PowerMenu)
                            }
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
                                onAction = { intent, open ->
                                    app.notifications.send(intent)
                                    // Opened: an auto-cancel notification goes, as SystemUI does on a tap
                                    if (open && item.autoCancel) app.notifications.commitDismiss(listOf(item.key))
                                    backStack.remove(route)
                                },
                                onDismiss = {
                                    app.notifications.commitDismiss(listOf(item.key))
                                    backStack.remove(route)
                                },
                            )
                        }
                    }
                    entry<Route.NotificationGroup> { route ->
                        val group = items.filter { it.groupKey == route.groupKey }
                        if (group.isEmpty()) {
                            LaunchedEffect(Unit) { backStack.remove(route) }
                        } else {
                            NotificationGroupScreen(group, appIcon) { backStack.add(Route.Notification(it.key)) }
                        }
                    }
                },
            )
            FailureConfirmationDialog(
                visible = cantOpen,
                onDismissRequest = { cantOpen = false },
                // The dialog's own style, within the library's sweep for static content, ended with an ellipsis
                curvedText = { curvedText(cantOpenText, maxSweepAngle = CurvedTextDefaults.StaticContentMaxSweepAngle, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

/** Settings' entry for a network that needs a password (Settings SPEC §3.2.3): its action, package and extras; the launcher holds its permission. */
private const val SETTINGS_PACKAGE = "sh.hnet.watch.settings"
private const val SETTINGS_WIFI_CONNECT = "sh.hnet.watch.settings.action.WIFI_CONNECT"
private const val SETTINGS_EXTRA_SSID = "sh.hnet.watch.settings.extra.SSID"
private const val SETTINGS_EXTRA_SECURITY = "sh.hnet.watch.settings.extra.SECURITY"
