package sh.hnet.watch.launcher.settings

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

private const val QUALITY = 90

/** A picture as the phone gets it, named by its [hash]: the same picture is the same name, and goes over the link once. */
class PhonePicture(val hash: String, val bytes: ByteArray) {
    companion object {
        fun of(bitmap: Bitmap): PhonePicture {
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, it) }.toByteArray()
            return PhonePicture(hex(MessageDigest.getInstance("SHA-256").digest(bytes)), bytes)
        }
    }
}

fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
