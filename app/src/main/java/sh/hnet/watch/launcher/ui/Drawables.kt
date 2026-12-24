package sh.hnet.watch.launcher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation

/**
 * The drawable whole in a square of [px]: drawn at its own size with the canvas scaled to fit, as an ImageView shows
 * one. Given other bounds instead, a layer of a fixed size still draws at that size from the corner: a face's icons
 * made of one 200 px layer came out as their top left quarter (owner's test, 19 Dec 2026). One without a size of its
 * own takes the square. [crop]: filling the square instead, what is longer cut at both ends.
 */
fun Drawable.fitted(px: Int, crop: Boolean = false): Bitmap {
    val bitmap = createBitmap(px, px)
    val canvas = Canvas(bitmap)
    val width = intrinsicWidth
    val height = intrinsicHeight
    if (width <= 0 || height <= 0) {
        setBounds(0, 0, px, px)
        draw(canvas)
        return bitmap
    }
    val across = px / width.toFloat()
    val down = px / height.toFloat()
    val scale = if (crop) maxOf(across, down) else minOf(across, down)
    canvas.withTranslation((px - width * scale) / 2f, (px - height * scale) / 2f) {
        scale(scale, scale)
        setBounds(0, 0, width, height)
        draw(this)
    }
    return bitmap
}

/** What [load] gives, drawn at [px]; null when it can't be. It is another app's: whatever is wrong with it, the watch's home must not end with it (review: an icon without a size of its own did that). */
inline fun imageOf(px: Int, crop: Boolean = false, load: () -> Drawable?): ImageBitmap? = try {
    load()?.fitted(px, crop)?.asImageBitmap()
} catch (e: RuntimeException) {
    null
}
