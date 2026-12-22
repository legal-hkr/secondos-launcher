package sh.hnet.watch.launcher.face

import android.content.Context
import android.graphics.Rect
import android.util.Log
import androidx.wear.watchface.ComplicationSlotBoundsType
import androidx.wear.watchface.client.ComplicationSlotState
import androidx.wear.watchface.client.InteractiveWatchFaceClient
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeFormatComplicationText
import java.text.NumberFormat

/**
 * The data in the running face's slots (LOGIKA §31): which slot gets what ([SlotRule]), the data itself, and where
 * the slots are, for a tap. [fill] and [battery] call into the face's process: [FaceHost] makes them apart from the
 * main thread, one after another.
 */
class FaceSlots(private val context: Context) {
    private class Served(val source: SlotSource, val bounds: Rect, val boundsType: Int)

    /** The slots the host gives data to, as the face last said them. */
    @Volatile private var served: Map<Int, Served> = emptyMap()

    /** The battery's level, 0–100. */
    @Volatile var level = 100

    /** What was last written to the log of a face's slots: it is written once, not at every wake. */
    @Volatile private var lastSaid: String? = null

    /**
     * Reads the face's slots – a face's settings change which it has – and gives every one the host has a source
     * for its data.
     */
    fun fill(client: InteractiveWatchFaceClient) {
        val data = choose(client.complicationSlotsState)
        if (data.isNotEmpty()) client.updateComplicationData(data)
    }

    /** What each of a face's slots gets, by the slots as the face says them; the slots chosen for are remembered. */
    fun choose(states: Map<Int, ComplicationSlotState>): Map<Int, ComplicationData> {
        val said = StringBuilder()
        val now = chosen(states, said)
        // Once for a set of slots, not at every wake: what the face has and what was chosen (nothing of anyone's data)
        said.toString().let { if (it != lastSaid) Log.i(TAG, "Slots:" + it.ifEmpty { " none" }).also { _ -> lastSaid = it } }
        served = now
        return now.mapValues { data(it.value.source, level) }
    }

    /**
     * The same slots' data for a picture of the face that isn't of this moment – the one the phone shows of it: a
     * full battery, whatever the watch's is. Asked of the face each time and nothing is remembered: such a picture
     * is drawn at the very moment the slots are first filled, and must not depend on which came first (review).
     */
    fun sample(states: Map<Int, ComplicationSlotState>): Map<Int, ComplicationData> = chosen(states, null).mapValues { data(it.value.source, SAMPLE_LEVEL) }

    private fun chosen(states: Map<Int, ComplicationSlotState>, said: StringBuilder?): Map<Int, Served> {
        val now = HashMap<Int, Served>()
        for ((id, state) in states) {
            val policy = state.defaultDataSourcePolicy
            val slot = Slot(id, state.isEnabled, state.supportedTypes, policy.systemDataSourceFallback, policy.systemDataSourceFallbackDefaultType)
            val source = SlotRule.source(slot)
            if (source != null) now[id] = Served(source, Rect(state.bounds), state.boundsType)
            said?.append(" [")?.append(id)?.append(if (slot.enabled) "" else " off")?.append(": system ")?.append(slot.system)?.append(", ")
                ?.append(source?.let { "${name(it)} as ${it.type}" } ?: "nothing")?.append(']')
        }
        return now
    }

    // Written out: the release build renames the classes
    private fun name(source: SlotSource) = when (source) {
        is SlotSource.Battery -> "battery"
        is SlotSource.DayOfWeek -> "day of week"
    }

    /** The battery's level changed: the slots that show it get it anew. */
    fun battery(client: InteractiveWatchFaceClient) {
        val shown = served.filterValues { it.source is SlotSource.Battery }
        if (shown.isNotEmpty()) client.updateComplicationData(shown.mapValues { data(it.value.source, level) })
    }

    /** No face, or another: nothing is given to anything. */
    fun clear() {
        served = emptyMap()
        lastSaid = null
    }

    /**
     * What the host shows in the slot at a point of the screen; null where it shows nothing. Only a slot that is its
     * box: one along the screen's edge, or the whole background, says a box that isn't where it is touched (androidx
     * judges those by the face's own test; review).
     */
    fun at(x: Int, y: Int): SlotSource? =
        served.values.firstOrNull { it.boundsType == ComplicationSlotBoundsType.ROUND_RECT && it.bounds.contains(x, y) }?.source

    private fun data(source: SlotSource, level: Int): ComplicationData = when (source) {
        is SlotSource.Battery -> {
            val percent = PlainComplicationText.Builder(NumberFormat.getPercentInstance(context.resources.configuration.locales[0]).format(level / 100.0)).build()
            if (source.type == ComplicationType.RANGED_VALUE) {
                RangedValueComplicationData.Builder(level.toFloat(), 0f, 100f, percent).setText(percent).build()
            } else {
                ShortTextComplicationData.Builder(percent, percent).build()
            }
        }
        // A text that follows the time: the face changes it at midnight by itself. It carries the time zone of the
        // moment it is made, and the face words it in the language it has then: given anew when either changes
        is SlotSource.DayOfWeek -> {
            val name = TimeFormatComplicationText.Builder("EEEE").build()
            if (source.type == ComplicationType.LONG_TEXT) {
                LongTextComplicationData.Builder(name, name).build()
            } else {
                ShortTextComplicationData.Builder(TimeFormatComplicationText.Builder("EEE").build(), name).build()
            }
        }
    }
}

private const val TAG = "FaceSlots"

/** The battery in a picture of a face that isn't of this moment. */
private const val SAMPLE_LEVEL = 100
