package sh.hnet.watch.launcher.quick

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.provider.Settings
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import sh.hnet.watch.launcher.system.SettingKeys

/** Brightness steps in the brightness screen (SPEC §3.6.6). */
const val BRIGHTNESS_STEPS = 10

// The gamma curve of Android's brightness slider (SettingsLib BrightnessUtils, AOSP, Apache-2.0): equal steps
// for the eye become steps of the screen's brightness setting.
private const val R = 0.5f
private const val A = 0.17883277f
private const val B = 0.28466892f
private const val C = 0.55991073f

/**
 * The screen's brightness as the steps of the brightness screen, by the brightness mode Settings sets (Settings SPEC §3.3, §9 #5). Manual: Settings.System.SCREEN_BRIGHTNESS (0–255) on the eye's curve, within the framework's range (config_screenBrightnessSetting*). Automatic: the same steps move Android's adjustment, step s giving (s − 5) / 5, and read as an offset ("−4" … "0" … "+5"); the mode itself is switched only in Settings.
 */
class Brightness(private val context: Context) {
    private val min = frameworkInt("config_screenBrightnessSettingMinimum", 10)
    private val max = frameworkInt("config_screenBrightnessSettingMaximum", 255)

    val automatic: Boolean
        get() = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    /** The current brightness as a step, 1..BRIGHTNESS_STEPS. */
    fun step(): Int {
        val resolver = context.contentResolver
        if (automatic) return adjustmentStep(Settings.System.getFloat(resolver, SettingKeys.AUTO_BRIGHTNESS_ADJUSTMENT, 0f))
        val value = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, max)
        val gamma = linearToGamma(value)
        return (gamma * BRIGHTNESS_STEPS).roundToInt().coerceIn(1, BRIGHTNESS_STEPS)
    }

    fun setStep(step: Int) {
        val resolver = context.contentResolver
        val clamped = step.coerceIn(1, BRIGHTNESS_STEPS)
        if (automatic) {
            Settings.System.putFloat(resolver, SettingKeys.AUTO_BRIGHTNESS_ADJUSTMENT, (clamped - 5) / 5f)
        } else {
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, gammaToLinear(clamped / BRIGHTNESS_STEPS.toFloat()))
        }
    }

    /** 0..1 on the eye's scale to the setting's value. */
    private fun gammaToLinear(gamma: Float): Int {
        val ret = if (gamma <= R) (gamma / R) * (gamma / R) else exp((gamma - C) / A) + B
        return (min + (max - min) * (ret / 12f)).roundToInt().coerceIn(min, max)
    }

    private fun linearToGamma(value: Int): Float {
        val normalized = (value - min).toFloat() / (max - min) * 12f
        val ret = if (normalized <= 1f) sqrt(normalized.coerceAtLeast(0f)) * R else A * ln(normalized - B) + C
        return ret.coerceIn(0f, 1f)
    }

    /** Automatic brightness's adjustment (−1..1) as a step: −0.8 is 1, 0 (Android's default) is 5, 1 is 10. */
    private fun adjustmentStep(adjustment: Float): Int = (adjustment * 5 + 5).roundToInt().coerceIn(1, BRIGHTNESS_STEPS)

    // The framework's brightness range has no public resource id: looked up by name
    @SuppressLint("DiscouragedApi")
    private fun frameworkInt(name: String, default: Int): Int {
        val res = Resources.getSystem()
        val id = res.getIdentifier(name, "integer", "android")
        return if (id != 0) res.getInteger(id) else default
    }
}

/** The offset shown for a step with automatic brightness: "−4" … "0" … "+5" (a typographic minus), as Settings. */
fun brightnessOffset(step: Int): String = when (val offset = step - 5) {
    0 -> "0"
    in 1..BRIGHTNESS_STEPS -> "+$offset"
    else -> "\u2212${-offset}"
}
