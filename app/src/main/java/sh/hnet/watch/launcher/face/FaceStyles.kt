package sh.hnet.watch.launcher.face

import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.wear.watchface.style.UserStyle
import androidx.wear.watchface.style.UserStyleSchema
import androidx.wear.watchface.style.UserStyleSetting
import androidx.wear.watchface.style.UserStyleSetting.BooleanUserStyleSetting
import androidx.wear.watchface.style.UserStyleSetting.ComplicationSlotsUserStyleSetting
import androidx.wear.watchface.style.UserStyleSetting.DoubleRangeUserStyleSetting
import androidx.wear.watchface.style.UserStyleSetting.ListUserStyleSetting
import androidx.wear.watchface.style.UserStyleSetting.LongRangeUserStyleSetting

/**
 * A face's settings between the face's own library types and what [FacesProvider] gives the bridge (LOGIKA-5 §10):
 * a setting is one of a list (also the layouts of a face's fields, which read the same to a person), a switch, or a
 * number in a range; a setting the face keeps for itself (a custom value) isn't told. Settings that belong to an
 * option of another setting follow it, each with its parent named.
 */
internal object FaceStyles {
    const val ID = "id"
    const val NAME = "name"
    const val DESCRIPTION = "description"
    const val ICON = "icon"
    const val KIND = "kind"
    const val KIND_LIST = "list"
    const val KIND_BOOL = "bool"
    const val KIND_LONG = "long"
    const val KIND_DOUBLE = "double"
    const val OPTIONS = "options"
    const val LONG_MIN = "long_min"
    const val LONG_MAX = "long_max"
    const val DOUBLE_MIN = "double_min"
    const val DOUBLE_MAX = "double_max"
    const val PARENT_SETTING = "parent_setting"
    const val PARENT_OPTION = "parent_option"
    const val SETTING = "setting"
    const val OPTION = "option"
    const val BOOL = "bool"
    const val LONG = "long"
    const val DOUBLE = "double"

    /** How deep settings may hang under options of other settings: far deeper than any face goes, and an end to a face that goes in circles. */
    private const val DEPTH = 4

    /** The settings of [schema], parents before their children. [icon] turns a setting's or an option's icon, named by a key of its own, into a picture's hash. */
    fun settings(schema: UserStyleSchema, icon: (key: String, icon: Icon) -> String?): ArrayList<Bundle> {
        val out = ArrayList<Bundle>()
        fun add(setting: UserStyleSetting, parentSetting: String?, parentOption: String?, depth: Int) {
            val id = setting.id.value
            val bundle = Bundle().apply {
                putString(ID, id)
                putString(NAME, setting.displayName.toString())
                putString(DESCRIPTION, setting.description.toString())
                setting.icon?.let { icon(id, it) }?.let { putString(ICON, it) }
                parentSetting?.let { putString(PARENT_SETTING, it) }
                parentOption?.let { putString(PARENT_OPTION, it) }
            }
            when (setting) {
                is ListUserStyleSetting, is ComplicationSlotsUserStyleSetting -> {
                    bundle.putString(KIND, KIND_LIST)
                    bundle.putParcelableArrayList(
                        OPTIONS,
                        ArrayList(
                            setting.options.map { option ->
                                val optionId = hex(option.id.value)
                                Bundle().apply {
                                    putString(ID, optionId)
                                    when (option) {
                                        is ListUserStyleSetting.ListOption -> {
                                            putString(NAME, option.displayName.toString())
                                            option.icon?.let { icon("$id/$optionId", it) }?.let { putString(ICON, it) }
                                        }
                                        is ComplicationSlotsUserStyleSetting.ComplicationSlotsOption -> {
                                            putString(NAME, option.displayName.toString())
                                            option.icon?.let { icon("$id/$optionId", it) }?.let { putString(ICON, it) }
                                        }
                                        else -> Unit
                                    }
                                }
                            },
                        ),
                    )
                }
                is BooleanUserStyleSetting -> bundle.putString(KIND, KIND_BOOL)
                is LongRangeUserStyleSetting -> {
                    bundle.putString(KIND, KIND_LONG)
                    bundle.putLong(LONG_MIN, setting.minimumValue)
                    bundle.putLong(LONG_MAX, setting.maximumValue)
                }
                is DoubleRangeUserStyleSetting -> {
                    bundle.putString(KIND, KIND_DOUBLE)
                    bundle.putDouble(DOUBLE_MIN, setting.minimumValue)
                    bundle.putDouble(DOUBLE_MAX, setting.maximumValue)
                }
                // The face's own business
                else -> return
            }
            out += bundle
            if (depth < DEPTH) setting.options.forEach { option -> option.childSettings.forEach { add(it, id, hex(option.id.value), depth + 1) } }
        }
        schema.rootUserStyleSettings.forEach { add(it, null, null, 0) }
        return out
    }

    /** Whether [schema] has a setting a person can change: one of its own – those under an option hang from one such. */
    fun editable(schema: UserStyleSchema): Boolean = schema.rootUserStyleSettings.any {
        it is ListUserStyleSetting || it is ComplicationSlotsUserStyleSetting || it is BooleanUserStyleSetting || it is LongRangeUserStyleSetting || it is DoubleRangeUserStyleSetting
    }

    /** The value [style] has for each setting a person can change. */
    fun values(style: UserStyle): ArrayList<Bundle> = ArrayList(
        style.entries.mapNotNull { (setting, option) ->
            Bundle().apply {
                putString(SETTING, setting.id.value)
                when (option) {
                    is BooleanUserStyleSetting.BooleanOption -> putBoolean(BOOL, option.value)
                    is LongRangeUserStyleSetting.LongRangeOption -> putLong(LONG, option.value)
                    is DoubleRangeUserStyleSetting.DoubleRangeOption -> putDouble(DOUBLE, option.value)
                    is ListUserStyleSetting.ListOption, is ComplicationSlotsUserStyleSetting.ComplicationSlotsOption -> putString(OPTION, hex(option.id.value))
                    else -> return@mapNotNull null
                }
            }
        },
    )

    /**
     * [style] with [values] in place of its own, each as its setting takes it: an option the setting has, a number
     * within its range; anything else is passed over. Null when nothing of [values] could be taken.
     */
    fun apply(style: UserStyle, values: List<Bundle>): UserStyle? {
        val changed = style.toMutableUserStyle()
        var taken = false
        for (value in values) {
            val setting = style.keys.firstOrNull { it.id.value == value.getString(SETTING) } ?: continue
            val option: UserStyleSetting.Option? = when (setting) {
                is ListUserStyleSetting, is ComplicationSlotsUserStyleSetting -> value.getString(OPTION)?.let { wanted -> setting.options.firstOrNull { hex(it.id.value) == wanted } }
                is BooleanUserStyleSetting -> if (value.containsKey(BOOL)) BooleanUserStyleSetting.BooleanOption.from(value.getBoolean(BOOL)) else null
                is LongRangeUserStyleSetting ->
                    if (value.containsKey(LONG)) LongRangeUserStyleSetting.LongRangeOption(value.getLong(LONG).coerceIn(setting.minimumValue, setting.maximumValue)) else null
                is DoubleRangeUserStyleSetting ->
                    if (value.containsKey(DOUBLE)) {
                        value.getDouble(DOUBLE).takeIf { it.isFinite() }?.let { DoubleRangeUserStyleSetting.DoubleRangeOption(it.coerceIn(setting.minimumValue, setting.maximumValue)) }
                    } else {
                        null
                    }
                else -> null
            }
            if (option != null) {
                changed[setting] = option
                taken = true
            }
        }
        return if (taken) changed.toUserStyle() else null
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
