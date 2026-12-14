package sh.hnet.watch.launcher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import java.text.Collator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.face.FaceId
import sh.hnet.watch.launcher.face.FaceState
import sh.hnet.watch.launcher.face.installedFaces

/** The launcher's screens above the face (SPEC §3); the face is the root of the back stack. */
sealed interface Route {
    data object Face : Route
    data object Picker : Route
    data object AllFaces : Route
    data object Apps : Route
}

/** How long the charging ring shows (SPEC §3.2.4). */
private const val CHARGING_RING_MS = 3000L

@Composable
fun LauncherNav(
    backStack: SnapshotStateList<Route>,
    onEditFace: (FaceId.Live) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as LauncherApplication
    val scope = rememberCoroutineScope()
    val faceState by app.faceHost.state.collectAsState()
    val status by app.status.status.collectAsState()
    val apps by app.apps.apps.collectAsState()
    val visibility by app.settings.faceVisibility.collectAsState(null)
    var faces by remember { mutableStateOf(installedFaces(context)) }
    var currentImage by remember { mutableStateOf<Bitmap?>(null) }
    var chargingRing by remember { mutableStateOf(false) }
    var openingPicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.wake.chargerConnected.collect {
            chargingRing = true
            delay(CHARGING_RING_MS)
            chargingRing = false
        }
    }

    val failed = (faceState as? FaceState.Failed)?.face
    val reducedMotion = status.batterySaver
    fun isVisible(face: FaceId) = visibility?.isVisible(face) ?: false

    AppScaffold(containerColor = Color.Transparent, timeText = {}) {
        // The face lies under the navigation, not in it: Wear's SwipeToDismissBox paints its foreground screen's
        // background (black), which would hide the face drawn in the wallpaper layer
        FaceScreen(
            interactive = backStack.size == 1,
            state = faceState,
            status = status,
            marksBand = app.profile.marksBand(faceState.face),
            chargingRingVisible = chargingRing,
            onLongPress = {
                if (!openingPicker) {
                    openingPicker = true
                    scope.launch {
                        faces = installedFaces(context)
                        currentImage = app.faceHost.renderCurrent()
                        app.faceHost.dismissFailureNote()
                        // Only from the face: a crown press meanwhile went elsewhere
                        if (backStack.size == 1) backStack.add(Route.Picker)
                        openingPicker = false
                    }
                }
            },
        )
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
                        onEdit = onEditFace,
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
            },
        )
    }
}
