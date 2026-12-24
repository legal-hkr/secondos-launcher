package sh.hnet.watch.launcher.cards

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.await
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.Layout
import androidx.wear.protolayout.ResourceBuilders.Resources
import androidx.wear.protolayout.StateBuilders.State
import androidx.wear.protolayout.expression.VersionBuilders.VersionInfo
import androidx.wear.tiles.RequestBuilders.ResourcesRequest
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.client.TileClient
import androidx.wear.tiles.connection.DefaultTileClient
import androidx.wear.tiles.timeline.TilesTimelineCache
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How a tile is to look now: its app's layout, the pictures it names and the state it may draw from. It is true [until] then (ms since 1970), as its app says. */
class TileLook(val layout: Layout, val resources: Resources, val state: State?, val until: Long)

/** How long an app has left a tile that is looked at without anything to show (tiles SPEC §3). */
enum class Waiting {
    /** Just asked: an answer usually comes before anybody notices. */
    ASKED,

    /** Long enough to say that it is being waited for. */
    LATE,

    /** Too long: it doesn't work. What comes after all is still shown. */
    FAILED,
}

/**
 * One app's tile, through androidx's own client for whoever shows tiles ([DefaultTileClient]: it binds the app's
 * service for the length of a call). **The app is asked only while its card is looked at** ([follow]): when the card
 * comes up, when the app says it has something new, when a tap on the tile asks for it and as often as the tile
 * itself says it goes stale – and once while the card stands beside the one looked at ([ahead]). No alarms and nothing
 * on a sleeping watch: a card is asked for anew whenever it is come back to. What it last looked like stays, to be
 * shown until the app has answered. Main thread.
 */
class WearTile(private val context: Context, val component: ComponentName, private val scope: CoroutineScope) {
    private val _look = MutableStateFlow<TileLook?>(null)

    /** As its app last gave it; null until it has, and once that isn't true any more. */
    val look: StateFlow<TileLook?> = _look.asStateFlow()
    private val _waiting = MutableStateFlow(Waiting.ASKED)

    /** Without a [look]: how the waiting for one goes. */
    val waiting: StateFlow<Waiting> = _waiting.asStateFlow()

    /** Counts the user's own askings ([retry]). */
    private val tries = MutableStateFlow(0)

    private var client: TileClient? = null
    private var resources: Resources? = null

    /** The app's last answer and when it came, by the time since the watch started. */
    private var answer: Pair<Tile, Long>? = null

    /** The asking of [ahead], while it lasts. */
    private var asking: Job? = null

    /** The app's answer that is waited for: given up by [retry], as an app that hangs would take half a minute. */
    private var calling: Job? = null
    private var followed = false

    /** What the app gave last can't be drawn. */
    private var broken = false

    /** What to ask with: the state a tap on the tile leaves for the app's next answer, empty for any other reason. */
    private val asks = Channel<State>(Channel.UNLIMITED)

    /** The app's word that it has something new; several before it is seen to are one. */
    private val words = Channel<Unit>(Channel.CONFLATED)

    fun changed() {
        words.trySend(Unit)
    }

    /** A tap on the tile that asks its app for the next layout (ProtoLayout's load action). */
    fun tapped(state: State) {
        asks.trySend(state)
    }

    /** The user asks once more: anew, whatever is still waited for. */
    fun retry() {
        broken = false
        tries.update { it + 1 }
        calling?.cancel()
        // Not followed yet: it is asked anyway, once the asking of [ahead] has ended by this
        if (followed) asks.trySend(NOTHING)
    }

    /** [bad] can't be drawn and nothing stands in its place: to the user the same as no answer, at once. */
    fun undrawable(bad: TileLook) {
        if (_look.value !== bad) return
        broken = true
        _look.value = null
    }

    /** Yesterday's steps are not to be seen for a moment before today's come. */
    fun dropStale() {
        if (_look.value.let { it != null && it.until <= System.currentTimeMillis() }) _look.value = null
    }

    /** The card stands beside the one looked at: its app is asked once, not to show it empty as it comes. Not if it has just answered. */
    fun ahead() {
        dropStale()
        if (followed || asking?.isActive == true || justAnswered() != null) return
        asking = scope.launch {
            resources = null
            ask(NOTHING)?.let(::look)
        }
    }

    private fun justAnswered(): Tile? = answer?.takeIf { (_, at) -> SystemClock.elapsedRealtime() - at < APART_MS }?.first

    /** The card is looked at, until cancelled. */
    suspend fun follow() = coroutineScope {
        dropStale()
        // What came while nobody looked: the asking that follows answers it. What comes from here on is the user's
        while (asks.tryReceive().isSuccess) continue
        val waits = launch {
            combine(tries, look.map { it != null }.distinctUntilChanged()) { _, there -> there }.collectLatest { there ->
                _waiting.value = Waiting.ASKED
                if (there) return@collectLatest
                if (broken) {
                    _waiting.value = Waiting.FAILED
                    return@collectLatest
                }
                delay(LATE_MS)
                _waiting.value = Waiting.LATE
                delay(FAILED_MS - LATE_MS)
                _waiting.value = Waiting.FAILED
            }
        }
        try {
            // Under way already: this asking is the one it would begin with
            asking?.join()
            var ready = justAnswered().takeIf { words.tryReceive().isFailure }
            // Asked for anew too: the app may have been updated since, and its pictures with it
            if (ready == null) resources = null
            tell(client(), "shown") { it.sendOnTileEnterEvent() }
            followed = true
            launch {
                for (word in words) {
                    asks.trySend(NOTHING)
                    delay(APART_MS)
                }
            }
            var shown: Job? = null
            var stale: Job? = null
            var again = false
            asks.trySend(NOTHING)
            for (state in asks) {
                stale?.cancel()
                // A tap needs an answer of its own
                val tile = ready.takeIf { state === NOTHING } ?: ask(state)
                ready = null
                if (tile == null) {
                    // Once more in a while – an app may only be starting –, then not before the card is come back to
                    if (!again) stale = launch {
                        delay(APART_MS)
                        asks.trySend(NOTHING)
                    }
                    again = true
                    continue
                }
                again = false
                shown?.cancel()
                shown = launch { show(tile) }
                val freshness = tile.freshnessIntervalMillis
                if (freshness > 0) {
                    stale = launch {
                        delay(freshness.coerceAtLeast(APART_MS))
                        asks.trySend(NOTHING)
                    }
                }
            }
        } finally {
            waits.cancel()
            // Out of sight nothing is waited for: a ring that turned there would ask for every frame
            _waiting.value = Waiting.ASKED
            if (followed) tell(client(), "left") { it.sendOnTileLeaveEvent() }
            followed = false
        }
    }

    /** The app's answer, with its pictures at hand; null when there is none, or it was given up. */
    private suspend fun ask(state: State): Tile? = coroutineScope {
        val answering = async { call(state) }
        calling = answering
        try {
            answering.await()
        } catch (e: CancellationException) {
            ensureActive()
            null
        }
    }

    private suspend fun call(state: State): Tile? = try {
        // Out of use until it has answered: a client whose app went away during a call binds it once more at the next
        // one and forgets the first binding, which then nobody lets go of. Left alone, it lets go by itself
        val asked = client()
        client = null
        val device = device()
        val tile = asked.requestTile(TileRequest.Builder().setCurrentState(state).setDeviceConfiguration(device).build()).await()
        val version = tile.resourcesVersion
        when (version) {
            "" -> resources = Resources.Builder().build()
            resources?.version -> Unit
            else -> resources = asked.requestTileResourcesAsync(ResourcesRequest.Builder().setVersion(version).setDeviceConfiguration(device).build()).await()
        }
        client = asked
        answer = tile to SystemClock.elapsedRealtime()
        tile
    } catch (e: Exception) {
        // Cancelled from outside: the card isn't looked at any more, or the user asks anew. Otherwise no answer,
        // whatever the reason – also the client's own time limit, which comes as a cancellation
        currentCoroutineContext().ensureActive()
        Log.w(TAG, "No answer from ${component.flattenToShortString()}: ${e.javaClass.simpleName}")
        null
    }

    /** What [tile] is to look like, as its timeline goes on. */
    private suspend fun show(tile: Tile) {
        while (true) delay(look(tile) ?: return)
    }

    /** What [tile] is to look like now, and for how long, in milliseconds; null: for good, or – nothing in it is true now – until its app has answered once more. */
    private fun look(tile: Tile): Long? {
        val timeline = tile.tileTimeline ?: return null
        val pictures = resources ?: return null
        val entries = TilesTimelineCache(timeline)
        val now = System.currentTimeMillis()
        val entry = entries.findTileTimelineEntryForTime(now)
        if (entry == null) {
            _look.value = null
            changed()
            return null
        }
        entry.layout?.let {
            broken = false
            _look.value = TileLook(it, pictures, tile.state, entry.validity?.endMillis ?: Long.MAX_VALUE)
        }
        val until = entries.findCurrentTimelineEntryExpiry(entry, now)
        return if (until == Long.MAX_VALUE) null else (until - now).coerceAtLeast(ENTRY_MS)
    }

    /** A word to the app that expects no answer; it is told also as the card goes, so apart from what is cancelled then. */
    private fun tell(told: TileClient, what: String, word: (TileClient) -> ListenableFuture<Void?>) {
        scope.launch {
            try {
                word(told).await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
            } catch (e: Exception) {
                Log.w(TAG, "${component.flattenToShortString()} not told it is $what: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun client(): TileClient = client ?: DefaultTileClient(context, component, scope, CALLS).also { client = it }

    /** The watch as the app is to know it. */
    private fun device(): DeviceParameters {
        val metrics = context.resources.displayMetrics
        val configuration = context.resources.configuration
        return DeviceParameters.Builder()
            .setScreenWidthDp((metrics.widthPixels / metrics.density).roundToInt())
            .setScreenHeightDp((metrics.heightPixels / metrics.density).roundToInt())
            .setScreenDensity(metrics.density)
            .setFontScale(configuration.fontScale)
            .setScreenShape(if (configuration.isScreenRound) DeviceParametersBuilders.SCREEN_SHAPE_ROUND else DeviceParametersBuilders.SCREEN_SHAPE_RECT)
            .setDevicePlatform(DeviceParametersBuilders.DEVICE_PLATFORM_WEAR_OS)
            .setRendererSchemaVersion(RENDERER)
            .build()
    }

    private companion object {
        const val TAG = "WearTile"
        val NOTHING: State = State.Builder().build()

        /** At least this long between two askings that no tap asked for. */
        const val APART_MS = 5_000L

        /** After so long without an answer it is said that one is waited for, and that there is none. */
        const val LATE_MS = 500L
        const val FAILED_MS = 5_000L

        /** A timeline's entry shows at least this long, whatever the app says. */
        const val ENTRY_MS = 1_000L

        /** The client's own work, one call after another. */
        val CALLS = Dispatchers.IO.limitedParallelism(1)

        /**
         * What a layout for this host may use, as a version of ProtoLayout's schema – the library doesn't say it
         * itself, and an app that isn't told gives a layout without what came after 1.0. The renderer (1.4) draws
         * more, 1.600; **but from 1.526 on an app sends its pictures and its pending intents along with the tile, and
         * the library's client gives neither to a host like this one**: the tile would stand without its pictures.
         * Below that the pictures are asked for ([requestTileResourcesAsync][TileClient.requestTileResourcesAsync]),
         * and an app gives a tap another action in place of a pending intent.
         */
        val RENDERER: VersionInfo = VersionInfo.Builder().setMajor(1).setMinor(525).build()
    }
}
