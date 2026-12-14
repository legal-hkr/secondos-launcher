package sh.hnet.watch.launcher.face

import android.content.ComponentName

/** A watch face: one of the installed live wallpaper faces, or the launcher's own face. */
sealed interface FaceId {
    /** The launcher's own face (SPEC §3.3), drawn by the launcher, not a wallpaper. */
    data object Own : FaceId

    data class Live(val component: ComponentName) : FaceId

    /** Stored form, in the launcher's settings. */
    fun encode(): String = when (this) {
        Own -> OWN
        is Live -> component.flattenToString()
    }

    companion object {
        private const val OWN = "own"

        fun decode(value: String): FaceId? = when (value) {
            OWN -> Own
            else -> ComponentName.unflattenFromString(value)?.let { Live(it) }
        }
    }
}
