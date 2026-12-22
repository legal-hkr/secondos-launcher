package sh.hnet.watch.launcher.face

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.wear.watchface.ComplicationSlotBoundsType
import androidx.wear.watchface.client.ComplicationSlotState
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeFormatComplicationText
import java.text.NumberFormat
import sh.hnet.watch.launcher.R

/** A tap on a slot the host gives data to: what is shown there, and what its source said a tap on it opens. */
class SlotTap(val source: SlotSource, val action: PendingIntent?)

/**
 * The data in the running face's slots (LOGIKA §31): which slot gets what ([SlotRule]), the host's own data, the
 * asking of apps' sources ([WearSources]), and where the slots are, for a tap. All data goes to the face through
 * [give], whenever it is there: the host's own at once, an app's when the app has answered.
 */
class FaceSlots(private val context: Context, private val sources: WearSources, private val give: (Map<Int, ComplicationData>) -> Unit) {
    private class Served(val source: SlotSource, val bounds: Rect, val boundsType: Int)

    private val main = Handler(Looper.getMainLooper())

    /** The slots the host gives data to, as the face last said them. */
    @Volatile private var served: Map<Int, Served> = emptyMap()

    /** What a tap opens, for the slots whose data came from an app and said so. */
    @Volatile private var actions: Map<Int, PendingIntent> = emptyMap()

    /** When each slot's app was last asked (ms since the watch started), and the slots that are to be asked again once enough time has passed. */
    private val asked = HashMap<Int, Long>()
    private val waiting = HashSet<Int>()

    /** The battery's level, 0–100. */
    @Volatile var level = 100

    /** What was last written to the log of a face's slots: it is written once, not at every wake. */
    @Volatile private var lastSaid: String? = null

    /** The source that stands for the system's steps (the launcher's `config_stepsDataSource`); null when none is named. */
    private val steps: String? = ComponentName.unflattenFromString(context.getString(R.string.config_stepsDataSource))?.flattenToString()

    /**
     * The slots as the face says them now – a face's settings change which it has: every one the host has a source
     * for gets its data, the host's own at once, an app's once the app, asked now, has answered.
     */
    fun fill(states: Map<Int, ComplicationSlotState>) {
        val said = StringBuilder()
        val now = chosen(states, said)
        // Once for a set of slots, not at every wake: what the face has and what was chosen (nothing of anyone's data)
        said.toString().let { if (it != lastSaid) Log.i(TAG, "Slots:" + it.ifEmpty { " none" }).also { _ -> lastSaid = it } }
        val before: Map<Int, Served>
        synchronized(this) {
            before = served
            served = now
            actions = actions.filterKeys { now[it]?.source == before[it]?.source }
        }
        // Apps are told which of their sources a face shows, and which no longer
        for ((id, was) in before) (was.source as? SlotSource.App)?.takeIf { now[id]?.source != it }?.let { sources.deactivated(component(it), id) }
        for ((id, has) in now) (has.source as? SlotSource.App)?.takeIf { before[id]?.source != it }?.let { sources.activated(component(it), id, it.type) }
        val own = now.filterValues { it.source !is SlotSource.App }.mapValues { own(it.value.source, level) }
        if (own.isNotEmpty()) give(own)
        // Asked a moment ago (the face became ready and came in front at once): that answer is on its way
        for ((id, has) in now) (has.source as? SlotSource.App)?.takeIf { sinceAsked(id) >= SOON_MS }?.let { ask(id, it) }
    }

    /** The battery's level changed: the slots that show it get it anew. */
    fun battery() {
        val shown = served.filterValues { it.source is SlotSource.Battery }
        if (shown.isNotEmpty()) give(shown.mapValues { own(it.value.source, level) })
    }

    /**
     * An app says its source has something new ([ids]: for those slots, null: for all of its): the slots that show
     * it are asked again – not more often than every [AGAIN_MS], however often the app says so. [seen]: someone can
     * see the face; asked again when the waiting is over, since the watch may have gone to sleep meanwhile.
     */
    fun changed(component: String, ids: IntArray?, seen: () -> Boolean) {
        for ((id, has) in served) {
            val source = has.source as? SlotSource.App ?: continue
            if (source.component != component || (ids != null && id !in ids)) continue
            val wait = synchronized(this) {
                val since = sinceAsked(id)
                when {
                    since >= AGAIN_MS -> 0L
                    waiting.add(id) -> AGAIN_MS - since
                    // Already to be asked again
                    else -> -1L
                }
            }
            if (wait == 0L) {
                ask(id, source)
            } else if (wait > 0) {
                main.postDelayed({
                    synchronized(this) { waiting.remove(id) }
                    // Only what the slot still shows, to someone still looking
                    if (seen()) (served[id]?.source as? SlotSource.App)?.takeIf { it == source }?.let { ask(id, it) }
                }, wait)
            }
        }
    }

    /** No face, or another: nothing is given to anything, and the apps are told. */
    fun clear() {
        val before: Map<Int, Served>
        synchronized(this) {
            before = served
            served = emptyMap()
            actions = emptyMap()
            asked.clear()
            waiting.clear()
        }
        lastSaid = null
        for ((id, was) in before) (was.source as? SlotSource.App)?.let { sources.deactivated(component(it), id) }
    }

    /**
     * What the host shows in the slot at a point of the screen; null where it shows nothing. Only a slot that is its
     * box: one along the screen's edge, or the whole background, says a box that isn't where it is touched (androidx
     * judges those by the face's own test; review).
     */
    fun at(x: Int, y: Int): SlotTap? {
        val (id, has) = served.entries.firstOrNull { it.value.boundsType == ComplicationSlotBoundsType.ROUND_RECT && it.value.bounds.contains(x, y) } ?: return null
        return SlotTap(has.source, actions[id])
    }

    /**
     * The host's own slots' data for a picture of the face that isn't of this moment – the one the phone shows of
     * it: a full battery, whatever the watch's is. Asked of the face each time and nothing is remembered: such a
     * picture is drawn at the very moment the slots are first filled, and must not depend on which came first
     * (review). What apps give isn't in it: an app's source is asked for what is, not for a sample.
     */
    fun sample(states: Map<Int, ComplicationSlotState>): Map<Int, ComplicationData> =
        chosen(states, null).filterValues { it.source !is SlotSource.App }.mapValues { own(it.value.source, SAMPLE_LEVEL) }

    /** How long ago the slot's app was asked; as long as it takes, for one never asked. */
    private fun sinceAsked(id: Int): Long = synchronized(this) { asked[id]?.let { SystemClock.elapsedRealtime() - it } ?: AGAIN_MS }

    private fun ask(id: Int, source: SlotSource.App) {
        synchronized(this) { asked[id] = SystemClock.elapsedRealtime() }
        sources.ask(component(source), id, source.type) answer@{ data ->
            if (data == null) return@answer
            synchronized(this) {
                // Only what the slot still shows: the face may have changed while the app was gathering its answer
                if (served[id]?.source != source) return@answer
                actions = data.tapAction?.let { actions + (id to it) } ?: (actions - id)
            }
            give(mapOf(id to data))
        }
    }

    private fun chosen(states: Map<Int, ComplicationSlotState>, said: StringBuilder?): Map<Int, Served> {
        val now = HashMap<Int, Served>()
        for ((id, state) in states) {
            val policy = state.defaultDataSourcePolicy
            val named = listOfNotNull(
                policy.primaryDataSource?.let { Slot.Named(it.flattenToString(), policy.primaryDataSourceDefaultType ?: ComplicationType.NOT_CONFIGURED) },
                policy.secondaryDataSource?.let { Slot.Named(it.flattenToString(), policy.secondaryDataSourceDefaultType ?: ComplicationType.NOT_CONFIGURED) },
            )
            val slot = Slot(id, state.isEnabled, state.supportedTypes, policy.systemDataSourceFallback, policy.systemDataSourceFallbackDefaultType, named)
            val source = SlotRule.source(slot, ::offered, steps)
            if (source != null) now[id] = Served(source, Rect(state.bounds), state.boundsType)
            said?.append(" [")?.append(id)?.append(if (slot.enabled) "" else " off")?.append(": ")?.append(named.size)?.append(" named, system ")?.append(slot.system)
                ?.append(", box ")?.append(state.boundsType)?.append(' ')?.append(state.bounds.toShortString())?.append(", ")
                ?.append(source?.let { "${name(it)} as ${it.type}" } ?: "nothing")?.append(']')
        }
        return now
    }

    private fun offered(component: String): List<ComplicationType> = ComponentName.unflattenFromString(component)?.let(sources::offered).orEmpty()

    private fun component(source: SlotSource.App): ComponentName = ComponentName.unflattenFromString(source.component)!!

    // Written out: the release build renames the classes
    private fun name(source: SlotSource) = when (source) {
        is SlotSource.Battery -> "battery"
        is SlotSource.DayOfWeek -> "day of week"
        is SlotSource.App -> source.component
    }

    /** The data of a source the host has itself. */
    private fun own(source: SlotSource, level: Int): ComplicationData = when (source) {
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
        is SlotSource.App -> error("An app's data is the app's")
    }
}

private const val TAG = "FaceSlots"

/** The battery in a picture of a face that isn't of this moment. */
private const val SAMPLE_LEVEL = 100

/** An app's source is asked again at an app's word at most this often. */
private const val AGAIN_MS = 5_000L

/** A source asked this short a time ago isn't asked again when the slots are filled anew. */
private const val SOON_MS = 1_000L
