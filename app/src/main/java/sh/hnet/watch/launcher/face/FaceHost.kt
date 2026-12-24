package sh.hnet.watch.launcher.face

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.wear.watchface.RenderParameters
import androidx.wear.watchface.client.DeviceConfig
import androidx.wear.watchface.client.EditorListener
import androidx.wear.watchface.client.EditorServiceClient
import androidx.wear.watchface.client.EditorState
import androidx.wear.watchface.client.InteractiveWatchFaceClient
import androidx.wear.watchface.client.WatchFaceControlClient
import androidx.wear.watchface.client.WatchFaceId
import androidx.wear.watchface.client.WatchUiState
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.editor.EditorRequest
import androidx.wear.watchface.editor.WatchFaceEditorContract
import androidx.wear.watchface.style.UserStyle
import androidx.wear.watchface.style.UserStyleData
import androidx.wear.watchface.style.UserStyleSchema
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.settings.LauncherSettings
import sh.hnet.watch.launcher.system.setWallpaper

private const val TAG = "FaceHost"

/** Time a face's process may take to start and its control service to connect: what Android gives a service to start. */
private const val BIND_MS = 20_000L

/** Time the face's control service needs to note a pending instance (one binder call). */
private const val PENDING_MS = 1500L

/** Time the system needs to start the face's wallpaper engine, which takes the pending instance (LOGIKA §3). */
private const val ENGINE_MS = 10_000L

/** A face that crashes again within this time after a reconnection is given up (LOGIKA §3). */
private const val CRASH_WINDOW_MS = 60_000L

/** Time a face may take to draw itself for the picker. */
private const val RENDER_MS = 2000L

/** How many times, and how far apart, a face is asked for its settings when it doesn't answer. */
private const val SCHEMA_ATTEMPTS = 3
private const val SCHEMA_RETRY_MS = 3000L

/**
 * Nothing is hosted yet: the launcher just started and the face to host isn't chosen. The own face is never
 * "starting" otherwise – it is drawn by the launcher at once.
 */
val FaceState.pending: Boolean get() = this == FaceState.Starting(FaceId.Own)

/** What the face host shows. */
sealed interface FaceState {
    val face: FaceId

    /** Connecting (black, marks). */
    data class Starting(override val face: FaceId) : FaceState

    /** The face draws in the wallpaper layer. */
    data class Running(override val face: FaceId.Live) : FaceState

    /** The launcher's own face is current. */
    data object Own : FaceState {
        override val face: FaceId = FaceId.Own
    }

    /**
     * The face can't be hosted: the own face draws, with "<name> – not working" until the picker opens
     * (SPEC §3.2.3).
     */
    data class Failed(override val face: FaceId.Live, val noteVisible: Boolean = true) : FaceState
}

/**
 * Hosts androidx.wear.watchface watch faces as Wear OS 3's home does (LOGIKA §3). A face is a live wallpaper,
 * but its engine draws nothing until a host gives it an interactive instance: the host binds the face's control
 * service (WatchFaceControlClient), asks for the instance – the service keeps it pending –, then sets the face as
 * the wallpaper; the new engine takes the pending instance and starts drawing. The face saves the instance's
 * parameters, so after a reboot its engine starts by itself and the host only reconnects. The host keeps each
 * face's style (LauncherSettings.faceStyle) and passes it on every connection.
 */
class FaceHost(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: LauncherSettings,
    private val profile: DeviceProfile,
) {
    private val _state = MutableStateFlow<FaceState>(FaceState.Starting(FaceId.Own))
    val state: StateFlow<FaceState> = _state.asStateFlow()

    private val _failed = MutableStateFlow<Set<FaceId.Live>>(emptySet())

    /**
     * The faces that didn't start when they were last chosen, until they are tried again or the launcher starts again:
     * the phone marks them among the others (bridge LOGIKA-5 §8) – the watch's own list marks only the current one.
     */
    val failed: StateFlow<Set<FaceId.Live>> = _failed.asStateFlow()

    private val _look = MutableStateFlow(0)

    /** Counts what may have changed how the running face looks – it became ready to draw, its editor committed a style –, for a picture of it kept elsewhere. */
    val look: StateFlow<Int> = _look.asStateFlow()

    private val _schema = MutableStateFlow<Pair<FaceId.Live, UserStyleSchema>?>(null)

    /**
     * The running face's settings, once it is ready and has said them (bridge LOGIKA-5 §10: editing a face from the
     * phone); null with no face running, and until then.
     */
    val schema: StateFlow<Pair<FaceId.Live, UserStyleSchema>?> = _schema.asStateFlow()

    /**
     * The running face's own editor is open on the watch ([editStarted] to the editor's word, or the home coming back
     * in front): it edits the running instance with a style of its own and puts its own back when it is left, so
     * nothing else may change the face meanwhile – not its style, not which face it is (review).
     */
    @Volatile var editing = false
        private set

    fun editStarted() {
        editing = true
    }

    fun editEnded() {
        editing = false
    }

    private val power = context.getSystemService(PowerManager::class.java)
    private var job: Job? = null

    /** The face that crashed last, and when. */
    private var lastCrash: Pair<FaceId.Live, Long>? = null

    /** The screen is always on and the watch asleep: the face is in its ambient look; also one connected only then. */
    private var ambient = false

    /**
     * The calls that tell a face its mode and its minute, made apart from the main thread – each is a call into the
     * face's process – and one after another, in the order they were asked for: "ambient", then "a frame" must not
     * arrive the other way round (review).
     */
    private val toFace = Channel<() -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            for (call in toFace) quietly { call() }
        }
    }

    /** The connection to the current face; everything in it is closed together. */
    private class Connection(
        val face: FaceId.Live,
        val control: WatchFaceControlClient,
        val client: InteractiveWatchFaceClient,
        val disconnectListener: InteractiveWatchFaceClient.ClientDisconnectListener,
        val readyListener: InteractiveWatchFaceClient.OnWatchFaceReadyListener,
        val editor: EditorServiceClient?,
        val editorListener: EditorListener,
    )

    private var connection: Connection? = null

    /** The client being hosted, set before its disconnect listener is added (which may call back at once). */
    @Volatile private var liveClient: InteractiveWatchFaceClient? = null

    /** The data in the running face's slots, and where those slots are. */
    private val slots = FaceSlots(context, WearSources(context, Executors.newSingleThreadExecutor { Thread(it, "face-sources") }), ::giveSlots)

    /** Hosts the face chosen last (or the profile's default) once, at the launcher's start. */
    fun start() {
        if (job != null) return
        job = scope.launch {
            val faces = installedFaces(context).map { it.id }
            val chosen = settings.currentFaceNow()?.takeIf { it in faces }
                ?: profile.defaultFaces.firstOrNull { it in faces }
                ?: faces.first()
            host(chosen)
        }
    }

    /** Makes [face] the current face (the picker). It's saved only once it runs, or when it is the own face. */
    fun select(face: FaceId) {
        if (face == _state.value.face && _state.value !is FaceState.Failed) return
        job?.cancel()
        job = scope.launch {
            host(face)
            if (_state.value !is FaceState.Failed) settings.setCurrentFace(face)
        }
    }

    /** The picker opened: the failure note goes (SPEC §3.2.3); the face stays failed. */
    fun dismissFailureNote() {
        _state.update { if (it is FaceState.Failed) it.copy(noteVisible = false) else it }
    }

    private suspend fun host(face: FaceId) {
        close()
        when (face) {
            FaceId.Own -> {
                setBlank()
                _state.value = FaceState.Own
            }
            is FaceId.Live -> {
                // Before the state: whoever waits for the choice to be taken reads both (review)
                _failed.update { it - face }
                _state.value = FaceState.Starting(face)
                try {
                    connection = connect(face).also { connected ->
                        // The mode as it is now: it may have changed while the face was being connected, which can
                        // take seconds – a watch that woke meanwhile would keep a face in its ambient look (review)
                        val now = ambient
                        toFace.trySend { connected.client.setWatchUiState(uiState(now)) }
                    }
                    _state.value = FaceState.Running(face)
                    Log.i(TAG, "Watch face hosted: ${face.component.flattenToShortString()}")
                } catch (e: TimeoutCancellationException) {
                    // The engine didn't take the instance in time: a failure, not a cancellation (SPEC §3.2.3)
                    Log.e(TAG, "Watch face not hosted in time: ${face.component.flattenToShortString()}", e)
                    fail(face)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Watch face not hosted: ${face.component.flattenToShortString()}", e)
                    fail(face)
                }
            }
        }
    }

    private suspend fun connect(face: FaceId.Live): Connection = coroutineScope {
        val component = face.component
        // The library waits for the service without end, also for one that Android has given up starting (review)
        val control = withTimeout(BIND_MS) { WatchFaceControlClient.createWatchFaceControlClient(context, component.packageName) }
        try {
            val style = settings.faceStyle(face)
            Log.i(TAG, "Connecting with ${style?.userStyleMap?.size ?: "no"} stored style settings: ${component.flattenToShortString()}")
            val instance = async {
                control.getOrCreateInteractiveWatchFaceClient(
                    instanceId = instanceId(component),
                    deviceConfig = DeviceConfig(
                        hasLowBitAmbient = false,
                        // AMOLED
                        hasBurnInProtection = true,
                        analogPreviewReferenceTimeMillis = 0,
                        digitalPreviewReferenceTimeMillis = 0,
                    ),
                    watchUiState = uiState(ambient),
                    userStyle = style,
                    slotIdToComplicationData = null,
                    previewImageUpdateRequestedExecutor = context.mainExecutor,
                    previewImageUpdateRequestedListener = {},
                )
            }
            // The face's engine already runs this instance (after a reboot, or the launcher restarted); otherwise
            // the instance is pending: start the face's engine anew, so that it takes it. Setting the same
            // wallpaper again doesn't restart the engine, hence the blank one in between.
            val client = withTimeoutOrNull(PENDING_MS) { instance.await() } ?: run {
                setWallpaper(context, blankWallpaper(context))
                setWallpaper(context, component)
                withTimeout(ENGINE_MS) { instance.await() }
            }
            attach(face, control, client)
        } catch (e: Throwable) {
            quietly { control.close() }
            throw e
        }
    }

    private fun attach(face: FaceId.Live, control: WatchFaceControlClient, client: InteractiveWatchFaceClient): Connection {
        val disconnectListener = object : InteractiveWatchFaceClient.ClientDisconnectListener {
            override fun onClientDisconnected(disconnectReason: Int) {
                // Only the current connection's face counts, not one closed meanwhile
                if (liveClient !== client) return
                Log.w(TAG, "Watch face disconnected ($disconnectReason): ${face.component.flattenToShortString()}")
                onCrash(face)
            }
        }
        liveClient = client
        client.addClientDisconnectListener(disconnectListener, context.mainExecutor)
        // The instance is there before the face has built itself: the face says when it can draw, and only then is a
        // picture of it worth taking (review: one asked for earlier waited out its time and came back empty)
        val readyListener = object : InteractiveWatchFaceClient.OnWatchFaceReadyListener {
            override fun onWatchFaceReady() {
                if (liveClient !== client) return
                _look.update { it + 1 }
                // Its settings, asked for apart: a call into the face's process; asked again a few times when it fails
                scope.launch {
                    repeat(SCHEMA_ATTEMPTS) { attempt ->
                        if (attempt > 0) delay(SCHEMA_RETRY_MS)
                        if (liveClient !== client) return@launch
                        val schema = withContext(Dispatchers.IO) {
                            try {
                                client.userStyleSchema
                            } catch (e: Exception) {
                                Log.w(TAG, "Watch face's settings not read", e)
                                null
                            }
                        }
                        if (schema != null) {
                            if (liveClient === client) _schema.value = face to schema
                            return@launch
                        }
                    }
                }
            }
        }
        quietly { client.addOnWatchFaceReadyListener(context.mainExecutor, readyListener) }
        // The face's editor commits its style here; the host keeps it (LauncherSettings.faceStyle)
        val editorListener = object : EditorListener {
            override fun onEditorStateChanged(editorState: EditorState) {
                // Only the current face's editor reports here (the listener is on its own control service)
                Log.i(TAG, "Editor closed: commit ${editorState.shouldCommitChanges}, ${editorState.userStyle.userStyleMap.size} style settings, id ${editorState.watchFaceId.id}")
                editing = false
                if (!editorState.shouldCommitChanges) return
                scope.launch {
                    settings.setFaceStyle(face, editorState.userStyle)
                    _look.update { it + 1 }
                }
            }
        }
        val editor = runCatching { control.getEditorServiceClient().also { it.addListener(editorListener, context.mainExecutor) } }
            .onFailure { Log.w(TAG, "No editor service: ${face.component.flattenToShortString()}", it) }
            .getOrNull()
        return Connection(face, control, client, disconnectListener, readyListener, editor, editorListener)
    }

    private fun onCrash(face: FaceId.Live) {
        val now = SystemClock.elapsedRealtime()
        val again = lastCrash?.let { (crashed, at) -> crashed == face && now - at < CRASH_WINDOW_MS } == true
        lastCrash = face to now
        job?.cancel()
        job = scope.launch {
            if (again) {
                fail(face)
            } else {
                // One more try, after the system restarted the face's process
                delay(2000)
                host(face)
            }
        }
    }

    private fun fail(face: FaceId.Live) {
        close()
        setBlank()
        _failed.update { it + face }
        _state.value = FaceState.Failed(face)
    }

    /** The black wallpaper under the own face; the own face must work even when the wallpapers don't. */
    private fun setBlank() {
        runCatching { setWallpaper(context, blankWallpaper(context)) }
            .onFailure { Log.e(TAG, "Blank wallpaper not set", it) }
    }

    /**
     * The face's ambient look – what it shows on the always-on screen of a sleeping watch (ambient/AmbientDisplay) –
     * or its usual one again. A face made with androidx.wear.watchface takes the mode from its host, and in ambient
     * mode stops drawing by itself: it draws when the host says the minute changed ([tick]).
     */
    fun setAmbient(on: Boolean) {
        if (ambient == on) return
        ambient = on
        val client = connection?.client ?: return
        toFace.trySend { client.setWatchUiState(uiState(on)) }
    }

    /** A minute began on the always-on screen: the face draws one frame of its ambient look. */
    fun tick() {
        val client = connection?.client ?: return
        toFace.trySend { client.performAmbientTick() }
    }

    /**
     * The running face's slots get their data anew (LOGIKA §31): when the face is ready or its settings change
     * ([look]) – they decide which slots it has –, and when the watch wakes. Read and given apart from the main
     * thread, in the order of the other calls to the face.
     */
    fun fillSlots() {
        val client = liveClient ?: return
        toFace.trySend {
            if (liveClient !== client) return@trySend
            slots.fill(client.complicationSlotsState)
            // The face went while it was asked: what was just remembered of its slots is nobody's (review – taps on
            // the next face would have been taken for them)
            if (liveClient !== client) slots.clear()
        }
    }

    /** Data for the running face's slots, whenever it is there: in the order of the other calls to the face. */
    private fun giveSlots(data: Map<Int, ComplicationData>) {
        val client = liveClient ?: return
        toFace.trySend { if (liveClient === client) client.updateComplicationData(data) }
    }

    /** The battery's level, for the slots that show it: they follow it, also on the always-on screen of a sleeping watch. */
    fun setBatteryLevel(level: Int) {
        if (slots.level == level) return
        slots.level = level
        slots.battery()
    }

    /**
     * An app says its source of data for faces has something new (Wear's update request, which the system's
     * compatibility package passes on): the slots that show it are asked again – while someone can see them
     * ([shown]: the face is what is on the screen). On a sleeping watch, the always-on screen too, and under another
     * screen, what the app has is asked for when the watch wakes or the face comes back (owner's D151).
     */
    fun sourceChanged(component: ComponentName, ids: IntArray?, shown: () -> Boolean) {
        val seen = { !ambient && power.isInteractive && shown() }
        if (seen()) slots.changed(component.flattenToString(), ids, seen)
    }

    /**
     * What the host shows in the face's slot at a point of the screen, null where it shows nothing: a tap there is
     * the host's to answer, not the face's (owner's D134 – the faces open their maker's apps by name, which SecondOS
     * doesn't have).
     */
    fun slotAt(x: Int, y: Int): SlotTap? = slots.at(x, y)

    private fun uiState(ambient: Boolean) = WatchUiState(inAmbientMode = ambient, interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL)

    /**
     * The current face drawn now, for the picker's entrance (SPEC §3.4, LOGIKA §5); null when it isn't running. A face
     * draws the moment it is given for a picture as a time in UTC, so the moment given reads in UTC as the watch's own
     * clock does now: the picture showed the hour of another zone (bridge LOGIKA-5 §9).
     */
    suspend fun renderCurrent(): Bitmap? = render(LocalDateTime.now().toInstant(ZoneOffset.UTC))

    /**
     * The current face as a picture of it, for the phone (bridge LOGIKA-5 §8): drawn at the time a face's preview
     * usually shows, 10:08:32, of today – a picture that isn't taken for the time now. A face draws the moment it
     * is given for a picture as a time in UTC (androidx WatchFaceImpl.renderWatchFaceToBitmap; review), so that is
     * how the moment is made. Null when the face isn't running or doesn't draw in time.
     */
    suspend fun renderPreview(): Bitmap? = render(LocalDate.now().atTime(10, 8, 32).toInstant(ZoneOffset.UTC), sample = true)

    /**
     * The running face's style as the host keeps it – what its editor or the phone set last, the face's own defaults
     * for the rest –, or null when [face] isn't the one running or hasn't said its settings yet. There is no asking a
     * face for its style: the host is who gives it.
     */
    suspend fun style(face: FaceId.Live): UserStyle? {
        val schema = _schema.value?.takeIf { it.first == face }?.second ?: return null
        return UserStyle(settings.faceStyle(face) ?: UserStyleData(emptyMap()), schema)
    }

    /**
     * Gives the running face [style] at once and keeps it as the face's, as its own editor's commit is kept (the
     * phone's change, bridge LOGIKA-5 §10); false when [face] isn't the one running, its editor is open, or it doesn't
     * take the style. The work is the host's own and goes to its end whoever stops waiting for it: a face that took
     * the style a moment late has it kept all the same (review).
     */
    fun setStyle(face: FaceId.Live, style: UserStyle): Deferred<Boolean> = scope.async {
        val current = connection?.takeIf { it.face == face && !editing } ?: return@async false
        val taken = withContext(Dispatchers.IO) {
            try {
                current.client.updateWatchFaceInstance(instanceId(face.component), style)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Watch face's style not set", e)
                false
            }
        }
        if (!taken || connection !== current) return@async false
        settings.setFaceStyle(face, style.toUserStyleData())
        _look.update { it + 1 }
        true
    }

    /**
     * The style kept for [face] becomes [style] – null: none, the face's own choices again –, as a restored backup
     * of the watch has it (bridge LOGIKA-5 §11). The face on the watch takes it at once, as it holds it: the face
     * itself puts its own choice in place of whatever it doesn't know. Any other face has it kept for when it is next
     * chosen. One job of the host, as [setStyle]; false when the face on the watch didn't take it, or while its own
     * editor is open.
     */
    fun setKeptStyle(face: FaceId.Live, style: UserStyleData?): Deferred<Boolean> = scope.async {
        // A face that is starting has read its kept style already: it is given the new one once it runs, or kept it
        // for another time when it doesn't
        if (_state.value.let { it is FaceState.Starting && it.face == face }) _state.first { it !is FaceState.Starting || it.face != face }
        val current = connection?.takeIf { it.face == face }
        if (current != null) {
            if (editing) return@async false
            val taken = withContext(Dispatchers.IO) {
                try {
                    current.client.updateWatchFaceInstance(instanceId(face.component), style ?: UserStyleData(emptyMap()))
                    true
                } catch (e: Exception) {
                    // What went wrong, not its words: they may be the face's, about a style
                    Log.w(TAG, "Watch face's kept style not set: ${e.javaClass.simpleName}")
                    false
                }
            }
            if (!taken || connection !== current) return@async false
        }
        if (style == null) settings.clearFaceStyle(face) else settings.setFaceStyle(face, style)
        if (current != null) _look.update { it + 1 }
        true
    }

    /** The running face as a picture of it with [style] in place of its own, nothing applied: how an option would look. */
    suspend fun renderStyled(face: FaceId.Live, style: UserStyle): Bitmap? {
        if (connection?.face != face || editing) return null
        return render(LocalDate.now().atTime(10, 8, 32).toInstant(ZoneOffset.UTC), style, sample = true)
    }

    /**
     * [sample]: a picture that isn't of this moment – its slots show sample data (a full battery), not what they hold
     * now; otherwise the face as it is.
     */
    private suspend fun render(instant: Instant, style: UserStyle? = null, sample: Boolean = false): Bitmap? {
        val client = connection?.client ?: return null
        // A blocking binder call: it runs apart, and a face that hangs only costs the picker its entrance image
        val rendering = scope.async(Dispatchers.IO) {
            try {
                client.renderWatchFaceToBitmap(RenderParameters.DEFAULT_INTERACTIVE, instant, style, if (sample) slots.sample(client.complicationSlotsState) else null)
            } catch (e: Exception) {
                Log.w(TAG, "Watch face not rendered", e)
                null
            }
        }
        return withTimeoutOrNull(RENDER_MS) { rendering.await() }
    }

    /**
     * The face's own editor (LOGIKA §4), for the current running face: it runs in the face's process, finds our
     * instance by its id and changes it live; on commit the style comes back through the editor listener.
     */
    fun editIntent(face: FaceId.Live) = WatchFaceEditorContract().createIntent(
        context,
        EditorRequest(
            watchFaceComponentName = face.component,
            editorPackageName = face.component.packageName,
            initialUserStyle = null,
            watchFaceId = WatchFaceId(instanceId(face.component)),
            headlessDeviceConfig = null,
            previewScreenshotParams = null,
        ),
    )

    private fun instanceId(face: ComponentName) = "secondos:${face.flattenToShortString()}"

    /** Closes the current connection; each call may fail on a dead face process (DeadObjectException). */
    private fun close() {
        liveClient = null
        slots.clear()
        editing = false
        _schema.value = null
        val current = connection ?: return
        connection = null
        quietly { current.client.removeClientDisconnectListener(current.disconnectListener) }
        quietly { current.client.removeOnWatchFaceReadyListener(current.readyListener) }
        quietly { current.editor?.removeListener(current.editorListener) }
        quietly { current.client.close() }
        quietly { current.control.close() }
    }
}

/** Runs a call on a face's process that may fail when the process is gone; the failure is only logged. */
private inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "Call to the watch face failed", e)
    }
}
