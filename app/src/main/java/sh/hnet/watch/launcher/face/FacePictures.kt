package sh.hnet.watch.launcher.face

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.watch.launcher.R
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * The faces' pictures as the phone gets them (bridge LOGIKA-5 §8), named by their hash, in memory only. The face
 * on the watch is drawn by itself, as it looks with its style ([FaceHost.renderPreview]), anew for each of its
 * looks – in the launcher's own time, never while someone waits for an answer (review); until it has drawn, and for
 * any other face, the picture is the one its package ships – what the watch's own picker shows for it. The
 * launcher's own face has a fixed picture in the resources, one for each language (its date is words). [changed]
 * tells that a face has another picture than before.
 */
class FacePictures(private val context: Context, private val scope: CoroutineScope, private val host: FaceHost, private val changed: () -> Unit) {
    private class Picture(val hash: String, val bytes: ByteArray)

    // Guarded by this object, which only the provider's threads take – a picture is made under it, and the main
    // thread must never wait for that (review)
    private var reading = -1

    /** Each face's own picture; null for a face that ships none. */
    private val shipped = HashMap<ComponentName, Picture?>()

    /** The running face as it last drew itself: written by the launcher's scope, read by the provider's threads, without a lock. */
    private val drawn = AtomicReference<Pair<FaceId.Live, Picture>?>(null)

    /** The launcher's own face, in the language it was read in. */
    private var own: Pair<Locale, Picture?>? = null

    /** Follows the face host: the running face is drawn for each of its looks. */
    fun start() {
        scope.launch {
            combine(host.state, host.look) { state, _ -> state }.collectLatest { state ->
                // Another face is coming: the picture of the one before is no longer this watch's face
                drawn.updateAndGet { if (it?.first == state.face) it else null }
                if (state is FaceState.Running) draw(state.face)
            }
        }
    }

    /** A face that doesn't draw now – busy, or slow to build itself – is asked again a few times; then it keeps the picture it shipped. */
    private suspend fun draw(face: FaceId.Live) {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_MS)
            val bitmap = host.renderPreview() ?: return@repeat
            val picture = withContext(Dispatchers.Default) { picture(bitmap) }
            if (drawn.getAndSet(face to picture)?.second?.hash != picture.hash) changed()
            return
        }
    }

    /** The pictures are those of the app list's [reading] (AppRepository): after a face is installed, updated or gone the shipped ones are made again. */
    @Synchronized
    fun of(reading: Int) {
        if (this.reading != reading) {
            this.reading = reading
            shipped.clear()
        }
    }

    /** The hash of [face]'s picture, or null for a face without one. */
    @Synchronized
    fun hash(face: FaceId): String? = when (face) {
        FaceId.Own -> own()?.hash
        is FaceId.Live -> (drawn.get()?.takeIf { it.first == face }?.second ?: shipped(face))?.hash
    }

    @Synchronized
    fun bytes(hash: String): ByteArray? =
        (drawn.get()?.second?.takeIf { it.hash == hash } ?: own?.second?.takeIf { it.hash == hash } ?: shipped.values.firstOrNull { it?.hash == hash })?.bytes

    private fun own(): Picture? {
        val locale = context.resources.configuration.locales[0]
        if (own?.first != locale) {
            own = locale to try {
                context.getDrawable(R.drawable.face_own_preview)?.toBitmap()?.let(::picture)
            } catch (e: RuntimeException) {
                null
            }
        }
        return own?.second
    }

    private fun shipped(face: FaceId.Live): Picture? {
        if (face.component !in shipped) {
            shipped[face.component] = try {
                loadFacePreview(context, face)?.let { preview ->
                    // No larger than the screen, and no larger than the face made it
                    val screen = context.resources.displayMetrics.widthPixels
                    val size = if (preview.intrinsicWidth in 1 until screen) preview.intrinsicWidth else screen
                    picture(preview.toBitmap(size, size))
                }
            } catch (e: RuntimeException) {
                // A preview that can't be drawn: the face goes without
                null
            }
        }
        return shipped[face.component]
    }

    private fun picture(bitmap: Bitmap): Picture {
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, it) }.toByteArray()
        return Picture(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, bytes)
    }

    private companion object {
        const val QUALITY = 90
        const val ATTEMPTS = 3
        const val RETRY_MS = 5000L
    }
}
