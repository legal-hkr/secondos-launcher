package sh.hnet.watch.launcher.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.AnimatedPage
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.face.FaceId
import sh.hnet.watch.launcher.face.FaceInfo
import sh.hnet.watch.launcher.face.loadFacePreview
import sh.hnet.watch.launcher.status.WatchStatus

/** The round screen's diameter (208 dp on the Summit 3, SPEC §1). */
private val SCREEN = 208.dp

/** Size of a face's preview in the picker (SPEC §3.4). */
private val PREVIEW = 104.dp

/** Top of the preview. */
private val PREVIEW_TOP = 26.dp

/** Size of a preview's image when loaded, in pixels (the preview's size on this 320 dpi screen). */
private const val PREVIEW_PX = 208

/**
 * The face picker (SPEC §3.4): the visible faces, the current one first, then "All faces". The current face,
 * drawn at full size, shrinks into its preview on entering; the chosen preview grows back into the face.
 */
@Composable
fun PickerScreen(
    faces: List<FaceInfo>,
    current: FaceId,
    failed: FaceId?,
    currentImage: Bitmap?,
    /** The current face runs: its editor can find it (the editor edits the running instance). */
    canEdit: Boolean,
    visibleCount: Int,
    status: WatchStatus,
    onChoose: (FaceId) -> Unit,
    onEdit: (FaceId.Live) -> Unit,
    onAllFaces: () -> Unit,
    reducedMotion: Boolean,
) {
    val pagerState = rememberPagerState(pageCount = { faces.size + 1 })
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    // 1 = a face at full screen size, 0 = in its preview's place
    val grow = remember { Animatable(if (currentImage != null && !reducedMotion) 1f else 0f) }
    var growing by remember { mutableStateOf<FaceId?>(null) }
    LaunchedEffect(Unit) { grow.animateTo(0f, motion.defaultSpatialSpec()) }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HorizontalPagerScaffold(pagerState = pagerState) {
            HorizontalPager(
                state = pagerState,
                rotaryScrollableBehavior = RotaryScrollableDefaults.snapBehavior(pagerState),
            ) { page ->
                AnimatedPage(page, pagerState) {
                    if (page < faces.size) {
                        val face = faces[page]
                        val isCurrent = face.id == current
                        FacePage(
                            face = face,
                            image = if (isCurrent) currentImage else null,
                            status = status,
                            failed = face.id == failed,
                            editable = isCurrent && canEdit && face.hasEditor,
                            // Hidden while the full-size image covers it
                            previewVisible = !(isCurrent && grow.value > 0f && growing == null) && growing != face.id,
                            onChoose = {
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                if (reducedMotion) {
                                    onChoose(face.id)
                                } else {
                                    growing = face.id
                                    scope.launch {
                                        grow.snapTo(0f)
                                        grow.animateTo(1f, motion.defaultSpatialSpec())
                                        onChoose(face.id)
                                    }
                                }
                            },
                            onEdit = { (face.id as? FaceId.Live)?.let(onEdit) },
                        )
                    } else {
                        AllFacesPage(visibleCount, onAllFaces)
                    }
                }
            }
        }
        // The face on its way between full size and its preview
        val moving = growing?.let { id -> faces.firstOrNull { it.id == id } } ?: faces.firstOrNull { it.id == current }.takeIf { grow.value > 0f }
        if (moving != null && grow.value > 0f) {
            val scale = 0.5f + 0.5f * grow.value
            val shift = with(density) { (PREVIEW_TOP + PREVIEW / 2 - SCREEN / 2).toPx() } * (1f - grow.value)
            FaceImage(
                face = moving,
                image = if (moving.id == current) currentImage else null,
                status = status,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationY = shift
                        shape = CircleShape
                        clip = true
                    },
            )
        }
        TimeText()
    }
}

@Composable
private fun FacePage(
    face: FaceInfo,
    image: Bitmap?,
    status: WatchStatus,
    failed: Boolean,
    editable: Boolean,
    previewVisible: Boolean,
    onChoose: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(PREVIEW_TOP))
        Box(
            Modifier
                .size(PREVIEW)
                .clip(CircleShape)
                .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .clickable(onClick = onChoose),
        ) {
            if (previewVisible) FaceImage(face, image, status, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(4.dp))
        Text(
            face.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        when {
            failed -> Text(stringResource(R.string.label_face_not_working), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            editable -> CompactButton(
                onClick = onEdit,
                colors = ButtonDefaults.filledTonalButtonColors(iconColor = MaterialTheme.colorScheme.primary),
                icon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                label = { Text(stringResource(R.string.button_edit)) },
            )
        }
    }
}

/** A face's image: the running face drawn by itself, the own face live, or the face's preview from its package. */
@Composable
private fun FaceImage(face: FaceInfo, image: Bitmap?, status: WatchStatus, modifier: Modifier) {
    when {
        image != null -> Image(image.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
        face.id == FaceId.Own -> BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            // Drawn at the screen's size and scaled down, as the other faces' previews are
            val scale = maxWidth / SCREEN
            OwnFace(status, Modifier.requiredSize(SCREEN).graphicsLayer { scaleX = scale; scaleY = scale })
        }
        else -> {
            val context = LocalContext.current
            val preview by produceState<ImageBitmap?>(null, face.id) {
                value = withContext(Dispatchers.IO) {
                    loadFacePreview(context, face.id as FaceId.Live)?.toBitmap(PREVIEW_PX, PREVIEW_PX)?.asImageBitmap()
                }
            }
            val loaded = preview
            if (loaded != null) {
                Image(loaded, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
            } else {
                Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_watch), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** The last page: all faces, with how many are visible (SPEC §3.4). */
@Composable
private fun AllFacesPage(visibleCount: Int, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        FilledTonalIconButton(onClick = onClick) {
            Icon(painterResource(R.drawable.ic_watch), contentDescription = stringResource(R.string.title_all_faces))
        }
        Text(stringResource(R.string.title_all_faces), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        Text(stringResource(R.string.label_visible_count, visibleCount), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
