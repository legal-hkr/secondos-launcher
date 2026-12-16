package sh.hnet.watch.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.CheckboxButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.face.FaceId
import sh.hnet.watch.launcher.face.FaceInfo

/** All faces, each shown in the picker or not (SPEC §3.4.1); the current one can't be hidden. */
@Composable
fun AllFacesScreen(
    faces: List<FaceInfo>,
    visible: (FaceId) -> Boolean,
    current: FaceId,
    failed: FaceId?,
    onVisibleChange: (FaceId, Boolean) -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenScaffold(scrollState = state, contentPadding = roundListPadding(), timeText = { TimeText() }) { padding ->
            TransformingLazyColumn(state = state, contentPadding = padding) {
                item {
                    ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                        Text(stringResource(R.string.title_faces))
                    }
                }
                items(faces, key = { it.id.encode() }) { face ->
                    val isCurrent = face.id == current
                    CheckboxButton(
                        checked = isCurrent || visible(face.id),
                        onCheckedChange = { onVisibleChange(face.id, it) },
                        enabled = !isCurrent,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                        secondaryLabel = when {
                            face.id == failed -> { { Text(stringResource(R.string.label_face_not_working)) } }
                            isCurrent -> { { Text(stringResource(R.string.label_current_face)) } }
                            else -> null
                        },
                        label = { Text(face.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}
