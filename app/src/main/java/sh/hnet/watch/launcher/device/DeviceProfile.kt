package sh.hnet.watch.launcher.device

import android.content.ComponentName
import android.content.Context
import android.content.res.XmlResourceParser
import android.os.Build
import android.view.KeyEvent
import org.xmlpull.v1.XmlPullParser
import sh.hnet.watch.launcher.R
import sh.hnet.watch.launcher.face.FaceId

/** Where the status marks go on a face. */
enum class MarksBand { TOP, BOTTOM }

/** The two buttons beside the crown. */
enum class ButtonPosition { TOP, BOTTOM }

/**
 * What the launcher knows about the watch it runs on, from its profile in res/xml (SPEC §1). A watch without a
 * profile gets the generic values: every face visible, nothing hidden, the buttons as STEM_1 and STEM_2.
 */
class DeviceProfile(
    /** Faces visible in the picker by default, the first being the default face. */
    val defaultFaces: List<FaceId>,
    val marksBands: Map<FaceId, MarksBand>,
    val hiddenPackagePrefixes: List<String>,
    val buttons: Map<Int, ButtonPosition>,
    val wristTiltSensorType: Int?,
    /**
     * The always-on screen's brightness by the light (AmbientRule.brightness): the lux values at which it steps up,
     * and each step's brightness, 1–255, one more than there are levels. Empty: one brightness in any light.
     */
    val ambientLevels: List<Int>,
    val ambientBrightness: List<Int>,
) {
    /** All faces are visible unless the profile names its defaults. */
    val showsAllFacesByDefault get() = defaultFaces.isEmpty()

    fun marksBand(face: FaceId) = marksBands[face] ?: MarksBand.TOP

    fun isHiddenApp(packageName: String) = hiddenPackagePrefixes.any { packageName.startsWith(it) }

    companion object {
        private val PROFILES = mapOf("bluefish" to R.xml.device_summit3)

        fun load(context: Context): DeviceProfile {
            val res = PROFILES[Build.DEVICE] ?: return generic()
            return context.resources.getXml(res).use { parse(it) }
        }

        private fun generic() = DeviceProfile(
            defaultFaces = emptyList(),
            marksBands = emptyMap(),
            hiddenPackagePrefixes = emptyList(),
            buttons = mapOf(KeyEvent.KEYCODE_STEM_1 to ButtonPosition.TOP, KeyEvent.KEYCODE_STEM_2 to ButtonPosition.BOTTOM),
            wristTiltSensorType = null,
            ambientLevels = emptyList(),
            ambientBrightness = emptyList(),
        )

        private fun parse(parser: XmlResourceParser): DeviceProfile {
            val faces = mutableListOf<FaceId>()
            val bands = mutableMapOf<FaceId, MarksBand>()
            val hidden = mutableListOf<String>()
            val buttons = mutableMapOf<Int, ButtonPosition>()
            var wristTilt: Int? = null
            var ambientLevels = emptyList<Int>()
            var ambientBrightness = emptyList<Int>()
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                when (parser.name) {
                    "face" -> {
                        val face = FaceId.Live(ComponentName(parser.attr("package"), parser.attr("service")))
                        faces += face
                        bands[face] = if (parser.getAttributeValue(null, "marksBand") == "bottom") MarksBand.BOTTOM else MarksBand.TOP
                    }
                    "ownFace" -> faces += FaceId.Own
                    "hiddenPackagePrefix" -> hidden += parser.attr("value")
                    "button" -> {
                        val keyCode = KeyEvent.keyCodeFromString(parser.attr("keyCode"))
                        val position = if (parser.attr("position") == "bottom") ButtonPosition.BOTTOM else ButtonPosition.TOP
                        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) buttons[keyCode] = position
                    }
                    "wristTilt" -> wristTilt = parser.attr("sensorType").toInt()
                    "ambientBrightness" -> {
                        ambientLevels = parser.attr("levels").numbers()
                        ambientBrightness = parser.attr("values").numbers()
                    }
                }
            }
            return DeviceProfile(faces, bands, hidden, buttons, wristTilt, ambientLevels, ambientBrightness)
        }

        private fun String.numbers(): List<Int> = split(',').map { it.trim().toInt() }

        private fun XmlResourceParser.attr(name: String): String =
            requireNotNull(getAttributeValue(null, name)) { "Watch profile: <$name> missing in <${this.name}>" }
    }
}
