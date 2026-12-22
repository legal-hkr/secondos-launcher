package sh.hnet.watch.launcher.face

import androidx.wear.watchface.complications.data.ComplicationType

/**
 * A place for data on a watch face (androidx: a complication slot), as much of it as its host needs to choose what
 * goes there. A face never fetches anything itself: the host gives each slot its data.
 */
data class Slot(
    val id: Int,
    /** The face draws it now: a face's own settings turn slots on and off. */
    val enabled: Boolean,
    /** The kinds of data the face can draw there, the ones it likes best first. */
    val types: List<ComplicationType>,
    /** The system's own source the face asks for when the apps it names aren't there (androidx `SystemDataSources`); −1: none. */
    val system: Int,
    /** The kind of data the face would like of that source. */
    val systemType: ComplicationType,
)

/** What the host itself knows and gives a slot, and as which kind of data. */
sealed interface SlotSource {
    val type: ComplicationType

    /** The watch's battery. */
    data class Battery(override val type: ComplicationType) : SlotSource

    /** The day of the week. */
    data class DayOfWeek(override val type: ComplicationType) : SlotSource
}

/**
 * Chooses what a slot gets (LOGIKA §31), as Wear OS's home does: the apps a face names first, then the system's own
 * source it falls back to. Today only the fallback counts – the sources apps offer come with the next piece, and
 * the apps Montblanc's faces name aren't part of SecondOS – and of the system's sources the host has the battery and
 * the day of the week. A slot nothing is chosen for is left alone, as before there was a host for the slots. Pure.
 */
object SlotRule {
    // androidx.wear.watchface.complications.SystemDataSources
    const val SYSTEM_BATTERY = 1
    const val SYSTEM_DAY_OF_WEEK = 13

    private val BATTERY_TYPES = listOf(ComplicationType.SHORT_TEXT, ComplicationType.RANGED_VALUE)
    private val DAY_TYPES = listOf(ComplicationType.SHORT_TEXT, ComplicationType.LONG_TEXT)

    fun source(slot: Slot): SlotSource? {
        if (!slot.enabled) return null
        return when (slot.system) {
            SYSTEM_BATTERY -> type(slot, BATTERY_TYPES)?.let(SlotSource::Battery)
            SYSTEM_DAY_OF_WEEK -> type(slot, DAY_TYPES)?.let(SlotSource::DayOfWeek)
            else -> null
        }
    }

    /** The kind the face asks of the source, when both have it; else the first the face draws that the source gives. */
    private fun type(slot: Slot, given: List<ComplicationType>): ComplicationType? =
        slot.systemType.takeIf { it in given && it in slot.types } ?: slot.types.firstOrNull { it in given }
}
