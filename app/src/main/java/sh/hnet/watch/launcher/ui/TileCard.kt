package sh.hnet.watch.launcher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import sh.hnet.watch.launcher.cards.TileDrawing
import sh.hnet.watch.launcher.cards.TileLook
import sh.hnet.watch.launcher.cards.WearTile

/**
 * An app's tile as a card, as its app laid it out ([WearTile]). [looked]: it is what is on the screen – the app is
 * asked only then. Until the first answer, once it is late: the app's icon and name (the design of a card without an
 * answer is still to come).
 */
@Composable
fun TileCard(tile: WearTile, looked: Boolean) {
    // The home's own state counts as well: once it is stopped nothing is composed any more, and [looked] stays as it was
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(tile, looked, lifecycle) { if (looked) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { tile.follow() } }
    val look by tile.look.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val now = look
        if (now == null) Unanswered(tile) else Drawn(tile, now, looked)
    }
}

@Composable
private fun Drawn(tile: WearTile, look: TileLook, looked: Boolean) {
    val context = LocalContext.current
    val drawing = remember(tile, context) { TileDrawing(context, tile.component.packageName, tile::tapped) }
    DisposableEffect(drawing) { onDispose(drawing::close) }
    // Drawn as the view is made, not in an effect after it: the pager measures the page next to the one on the screen
    // ahead of placing it, and what is added to a view between the two keeps no size
    AndroidView(factory = { drawing.frame }, modifier = Modifier.fillMaxSize(), update = { drawing.draw(look) })
    LifecycleResumeEffect(drawing, looked) {
        if (looked) drawing.looked(true)
        onPauseOrDispose { if (looked) drawing.looked(false) }
    }
}

@Composable
private fun Unanswered(tile: WearTile) {
    val packages = LocalContext.current.packageManager
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(LATE_MS)
        late = true
    }
    if (!late) return
    val app = remember(tile) {
        try {
            val info = packages.getApplicationInfo(tile.component.packageName, 0)
            packages.getApplicationLabel(info).toString() to packages.getApplicationIcon(info).toBitmap().asImageBitmap()
        } catch (e: Exception) {
            // Gone from the watch meanwhile
            null
        }
    } ?: return
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Image(app.second, contentDescription = null, modifier = Modifier.size(32.dp))
        Text(app.first, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

/** An answer usually comes sooner; until then the card stays empty. */
private const val LATE_MS = 1_000L
