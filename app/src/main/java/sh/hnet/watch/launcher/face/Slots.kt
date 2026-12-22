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
    /** The apps' sources the face names for the slot, the one it wants most first; it falls back to the system's only when none is there. */
    val named: List<Named> = emptyList(),
) {
    /** A source an app offers, by its component's flattened name, and the kind of data the face would like of it. */
    data class Named(val component: String, val type: ComplicationType)
}

/** What a slot is given, and as which kind of data: something the host knows itself, or what an app's source says. */
sealed interface SlotSource {
    val type: ComplicationType

    /** The watch's battery. */
    data class Battery(override val type: ComplicationType) : SlotSource

    /** The day of the week. */
    data class DayOfWeek(override val type: ComplicationType) : SlotSource

    /** A source an app offers (Wear's complication data source), by its component's flattened name. */
    data class App(val component: String, override val type: ComplicationType) : SlotSource
}

/**
 * Chooses what a slot gets (LOGIKA §31), as Wear OS's home does: the apps' sources a face names first, those of
 * them that are on the watch; then the system's own source it falls back to. Of the system's sources the host has
 * the battery and the day of the week itself, and the steps are an app's – the one the launcher is told stands for
 * them (Zdrowie's). The apps Montblanc's faces name aren't part of SecondOS, so their slots end at the fallback. A
 * slot nothing is chosen for is left alone, as before there was a host for the slots. Pure.
 */
object SlotRule {
    // androidx.wear.watchface.complications.SystemDataSources
    const val SYSTEM_BATTERY = 1
    const val SYSTEM_STEPS = 4
    const val SYSTEM_DAY_OF_WEEK = 13

    private val BATTERY_TYPES = listOf(ComplicationType.SHORT_TEXT, ComplicationType.RANGED_VALUE)
    private val DAY_TYPES = listOf(ComplicationType.SHORT_TEXT, ComplicationType.LONG_TEXT)

    /**
     * [offered]: the kinds of data an app's source gives, none for one that isn't on the watch; [steps]: the source
     * that stands for the system's steps, if the watch has one.
     */
    fun source(slot: Slot, offered: (String) -> List<ComplicationType> = { emptyList() }, steps: String? = null): SlotSource? {
        if (!slot.enabled) return null
        for (named in slot.named) type(slot, named.type, offered(named.component))?.let { return SlotSource.App(named.component, it) }
        return when (slot.system) {
            SYSTEM_BATTERY -> type(slot, slot.systemType, BATTERY_TYPES)?.let(SlotSource::Battery)
            SYSTEM_DAY_OF_WEEK -> type(slot, slot.systemType, DAY_TYPES)?.let(SlotSource::DayOfWeek)
            SYSTEM_STEPS -> steps?.let { source -> type(slot, slot.systemType, offered(source))?.let { SlotSource.App(source, it) } }
            else -> null
        }
    }

    /** The kind the face asks of the source, when both have it; else the first the face draws that the source gives. */
    private fun type(slot: Slot, wanted: ComplicationType, given: List<ComplicationType>): ComplicationType? =
        wanted.takeIf { it in given && it in slot.types } ?: slot.types.firstOrNull { it in given }
}
