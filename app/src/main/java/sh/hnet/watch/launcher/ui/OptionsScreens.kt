package sh.hnet.watch.launcher.ui

import android.content.ComponentName
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.apps.AppEntry
import sh.hnet.watch.launcher.device.ButtonPosition

/** What the options screen shows: each button's app (null – "Brak"), the visible faces, how many tiles are beside the face, the two ways to wake, the playback screen appearing by itself. */
class OptionsState(
    val buttons: Map<ButtonPosition, AppEntry?>,
    val visibleFaces: Int,
    val tiles: Int,
    val wristRaise: Boolean,
    val tapToWake: Boolean,
    val playbackAutoShow: Boolean,
)

/**
 * The launcher's options (SPEC §3.9, board 18; watch-link handoff W10): the buttons, the faces, the tiles, waking by the wrist and
 * by a touch, the playback screen appearing by itself. Opened from Settings' "Ekran główny" (LOGIKA §21). The screen timeout is in Settings' Display.
 */
@Composable
fun OptionsScreen(
    state: OptionsState,
    onButton: (ButtonPosition) -> Unit,
    onFaces: () -> Unit,
    onTiles: () -> Unit,
    onWristRaise: (Boolean) -> Unit,
    onTapToWake: (Boolean) -> Unit,
    onPlaybackAutoShow: (Boolean) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val none = stringResource(R.string.value_none)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = listState, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(R.string.app_name))
                    }
                }
                items(ButtonPosition.entries.toList(), key = { it.name }) { position ->
                    Button(
                        onClick = { onButton(position) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        secondaryLabel = { Text(state.buttons[position]?.label ?: none, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(buttonTitle(position)), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                item {
                    Button(
                        onClick = onFaces,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        secondaryLabel = { Text(stringResource(R.string.label_visible_count, state.visibleFaces), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(R.string.title_faces)) },
                    )
                }
                item {
                    Button(
                        onClick = onTiles,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        secondaryLabel = { Text(if (state.tiles == 0) none else stringResource(R.string.label_visible_count, state.tiles), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(R.string.title_tiles)) },
                    )
                }
                item {
                    SwitchButton(
                        checked = state.wristRaise,
                        onCheckedChange = onWristRaise,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        secondaryLabel = { Text(stringResource(R.string.option_wakes_screen), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(R.string.option_wrist_raise), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                item {
                    SwitchButton(
                        checked = state.tapToWake,
                        onCheckedChange = onTapToWake,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        secondaryLabel = { Text(stringResource(R.string.option_wakes_screen), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(R.string.option_tap_to_wake), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
                item {
                    SwitchButton(
                        checked = state.playbackAutoShow,
                        onCheckedChange = onPlaybackAutoShow,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        secondaryLabel = { Text(stringResource(R.string.option_appears_on_its_own), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = { Text(stringResource(R.string.option_playback_screen), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}

/** A button's app (SPEC §3.9): "Brak" first, then the app list's apps in its order, with their icons. */
@Composable
fun ButtonAppScreen(
    position: ButtonPosition,
    apps: List<AppEntry>,
    selected: ComponentName?,
    loadIcon: (AppEntry) -> Drawable?,
    onSelect: (AppEntry?) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    // An app no longer installed counts as "Brak" (LOGIKA §22)
    val current = selected?.takeIf { component -> apps.any { it.component == component } }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = listState, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(buttonTitle(position)))
                    }
                }
                item {
                    RadioButton(
                        selected = current == null,
                        onSelect = { onSelect(null) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        label = { Text(stringResource(R.string.value_none)) },
                    )
                }
                items(apps, key = { "${it.component.flattenToString()}/${it.user.hashCode()}" }) { app ->
                    RadioButton(
                        selected = app.component == current,
                        onSelect = { onSelect(app) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        icon = { AppIcon(app, loadIcon, Modifier.size(ButtonDefaults.LargeIconSize)) },
                        label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}

private fun buttonTitle(position: ButtonPosition) = when (position) {
    ButtonPosition.TOP -> R.string.option_top_button
    ButtonPosition.BOTTOM -> R.string.option_bottom_button
}
