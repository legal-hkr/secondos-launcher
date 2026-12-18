package sh.hnet.watch.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onPreRotaryScrollEvent
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.watch.launcher.R

/**
 * The greeting after the first run (watch link SPEC §3.6, owner's gesture): "Witamy!" on black over the face, which
 * draws underneath meanwhile; the word fades in, holds, then the black and the word fade out together to the face. The
 * first run's last step has faded to black before starting the home, so nothing flashes between the two. Taps do
 * nothing while it shows. With animations off the fades are jumps (Compose follows the system's animator scale).
 */
@Composable
fun Greeting(onDone: () -> Unit) {
    val word = remember { Animatable(0f) }
    val layer = remember { Animatable(1f) }
    val fadeIn = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    // SPEC §3.6 names 500 ms for the way out: the scheme's slow effects
    val fadeOut = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(Unit) {
        word.animateTo(1f, fadeIn)
        // Animations off: the fade-in was a jump, so the word holds for all of its time (SPEC §3.6)
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        delay(if (still) SHOWN_MS else HOLD_MS)
        launch { word.animateTo(0f, fadeOut) }
        layer.animateTo(0f, fadeOut)
        onDone()
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = layer.value }
            .background(Color.Black)
            // Everything under it waits: touches, the crown's turn, keys
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .onPreRotaryScrollEvent { true }
            .onPreviewKeyEvent { true }
            .focusRequester(focus)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.greeting_welcome),
            style = MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.graphicsLayer { alpha = word.value },
        )
    }
}

/** The word alone on black, after its fade-in (SPEC §3.6: to 1.5 s from the start). */
private const val HOLD_MS = 1050L

/** The word's whole time when nothing fades. */
private const val SHOWN_MS = 1500L
