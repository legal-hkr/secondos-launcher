package sh.hnet.watch.launcher

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.SwipeToDismissBox
import androidx.wear.compose.navigation3.rememberSwipeDismissableSceneStrategy
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.device.ButtonPosition
import sh.hnet.watch.launcher.face.FaceId
import sh.hnet.watch.launcher.face.FaceState
import sh.hnet.watch.launcher.face.installedFaces
import sh.hnet.watch.launcher.settings.LauncherOption
import sh.hnet.watch.launcher.ui.AllFacesScreen
import sh.hnet.watch.launcher.ui.ButtonAppScreen
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.OptionsScreen
import sh.hnet.watch.launcher.ui.OptionsState

/** The options' screens. */
private sealed interface OptionsRoute {
    data object Main : OptionsRoute
    data class Button(val position: ButtonPosition) : OptionsRoute
    data object Faces : OptionsRoute
}

/**
 * The launcher's options (SPEC §3.9, LOGIKA §21), opened by Settings' "Ekran główny" through
 * `sh.hnet.watch.launcher.action.OPTIONS` (signature permission). Its own activity in Settings' task: Back and the
 * swipe return to Settings. Changes apply at once; the bridge tells the phone.
 */
class OptionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LauncherTheme { OptionsNav(onFinish = ::finish) }
        }
    }
}

@Composable
private fun OptionsNav(onFinish: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as LauncherApplication
    val backStack = remember { mutableStateListOf<OptionsRoute>(OptionsRoute.Main) }
    val apps by app.apps.apps.collectAsState()
    val buttons by app.buttons.collectAsState()
    val options by app.optionValues.collectAsState()
    val visibility by app.settings.faceVisibility.collectAsState(null)
    val faceState by app.faceHost.state.collectAsState()
    val faces = remember { installedFaces(context) }
    fun isVisible(face: FaceId) = visibility?.isVisible(face) ?: false
    fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onFinish()
    }
    AppScaffold {
        NavDisplay(
            backStack = backStack,
            onBack = { back() },
            sceneStrategies = listOf(rememberSwipeDismissableSceneStrategy()),
            entryProvider = entryProvider {
                entry<OptionsRoute.Main> {
                    // The first screen swipes away to Settings below (the window is translucent, as Settings')
                    SwipeToDismissBox(onDismissed = onFinish) { isBackground ->
                        if (isBackground) return@SwipeToDismissBox
                        val values = options ?: return@SwipeToDismissBox
                        OptionsScreen(
                            state = OptionsState(
                                buttons = ButtonPosition.entries.associateWith { position -> apps.firstOrNull { it.component == buttons[position] } },
                                visibleFaces = faces.count { it.id == faceState.face || isVisible(it.id) },
                                wristRaise = values.getValue(LauncherOption.WRIST_RAISE),
                                tapToWake = values.getValue(LauncherOption.TAP_TO_WAKE),
                                playbackAutoShow = values.getValue(LauncherOption.PLAYBACK_AUTO_SHOW),
                            ),
                            onButton = { backStack.add(OptionsRoute.Button(it)) },
                            onFaces = { backStack.add(OptionsRoute.Faces) },
                            // In the app's scope: leaving the page must not cut the write or the bridge's notice (review)
                            onWristRaise = { on -> app.scope.launch { app.options.set(LauncherOption.WRIST_RAISE, on) } },
                            onTapToWake = { on -> app.scope.launch { app.options.set(LauncherOption.TAP_TO_WAKE, on) } },
                            onPlaybackAutoShow = { on -> app.scope.launch { app.options.set(LauncherOption.PLAYBACK_AUTO_SHOW, on) } },
                        )
                    }
                }
                entry<OptionsRoute.Button> { route ->
                    ButtonAppScreen(
                        position = route.position,
                        apps = apps,
                        selected = buttons[route.position],
                        loadIcon = app.apps::icon,
                        onSelect = { entry ->
                            // Only while this page is the one shown: a second tap as it leaves chose again and closed the options too (review)
                            if (backStack.lastOrNull() == route) {
                                app.scope.launch { app.settings.setButton(route.position, entry?.component) }
                                back()
                            }
                        },
                    )
                }
                entry<OptionsRoute.Faces> {
                    AllFacesScreen(
                        faces = faces,
                        visible = ::isVisible,
                        current = faceState.face,
                        failed = (faceState as? FaceState.Failed)?.face,
                        onVisibleChange = { face, visible -> app.scope.launch { app.settings.setFaceVisible(face, visible) } },
                    )
                }
            },
        )
    }
}
