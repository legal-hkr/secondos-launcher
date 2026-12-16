package sh.hnet.watch.launcher.ui

import android.app.ActivityOptions
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CurvedTextDefaults
import androidx.wear.compose.material3.FailureConfirmationDialog
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.curvedText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.apps.AppEntry

/** The app list (SPEC §3.5): A–Z, icon and name, no container. */
@Composable
fun AppsScreen(
    apps: List<AppEntry>,
    loadIcon: (AppEntry) -> Drawable?,
    onOpen: (AppEntry, ActivityOptions?) -> Boolean,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val view = LocalView.current
    var cantOpen by remember { mutableStateOf(false) }
    val cantOpenText = stringResource(R.string.error_cant_open)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(R.string.title_apps))
                    }
                }
                if (apps.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.msg_no_apps),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(apps, key = { "${it.component.flattenToString()}/${it.user.hashCode()}" }) { app ->
                    var bounds by remember { mutableStateOf(Rect.Zero) }
                    Button(
                        onClick = {
                            // The window grows from the icon (SPEC §3.1), drawn by the system's animator
                            val options = ActivityOptions.makeScaleUpAnimation(
                                view, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt(),
                            )
                            if (!onOpen(app, options)) cantOpen = true
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        colors = ButtonDefaults.childButtonColors(),
                        icon = {
                            AppIcon(app, loadIcon, Modifier.size(ButtonDefaults.LargeIconSize).onGloballyPositioned { bounds = it.boundsInWindow() })
                        },
                        label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
        FailureConfirmationDialog(
            visible = cantOpen,
            onDismissRequest = { cantOpen = false },
            // The dialog's own style, within the library's sweep for static content, ended with an ellipsis
            curvedText = { curvedText(cantOpenText, maxSweepAngle = CurvedTextDefaults.StaticContentMaxSweepAngle, overflow = TextOverflow.Ellipsis) },
        )
    }
}

/** An app's icon, loaded off the main thread for the visible rows only (SPEC §6). */
@Composable
private fun AppIcon(app: AppEntry, loadIcon: (AppEntry) -> Drawable?, modifier: Modifier) {
    val icon by produceState<ImageBitmap?>(null, app) {
        value = withContext(Dispatchers.IO) { loadIcon(app)?.toBitmap()?.asImageBitmap() }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}
