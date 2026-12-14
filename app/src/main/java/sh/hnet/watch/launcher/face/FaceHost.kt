package sh.hnet.watch.launcher.face

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.wear.watchface.client.DeviceConfig
import androidx.wear.watchface.client.InteractiveWatchFaceClient
import androidx.wear.watchface.client.WatchFaceControlClient
import androidx.wear.watchface.client.WatchUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "FaceHost"

/** The watch faces preferred until the face picker exists: the owner's Montblanc Modern, then UltraBlack. */
private val PREFERRED_FACES = listOf(
    ComponentName(
        "com.montblanc.smartwatch.configurator.x.s3.modern",
        "com.montblanc.smartwatch.configurator.mbframework.ui.watchface.service.MBModernWatchFaceService"
    ),
    ComponentName(
        "com.montblanc.smartwatch.configurator.x.s3.mgram.ultrablack",
        "com.montblanc.smartwatch.configurator.mbframework.ui.watchface.service.MBMGramWatchFaceService"
    )
)

/** Time the face's control service needs to note a pending instance (one binder call). */
private const val PENDING_MS = 1500L

/** Time the system needs to start the face's wallpaper engine, which takes the pending instance. */
private const val ENGINE_MS = 15_000L

/**
 * Hosts an androidx.wear.watchface watch face as Wear OS 3's home does. The face is a live wallpaper, but its
 * engine draws nothing until a host gives it an interactive instance: the host binds the face's control service
 * (WatchFaceControlClient), asks for the instance – the service keeps it pending –, then sets the face as the
 * wallpaper; the new engine takes the pending instance and starts drawing. The face saves the instance's
 * parameters, so after a reboot its engine starts by itself and the host only reconnects.
 */
class FaceHost(private val context: Context, private val scope: CoroutineScope) {
    private var job: Job? = null
    private var controlClient: WatchFaceControlClient? = null
    private var interactiveClient: InteractiveWatchFaceClient? = null

    /** Connects to the current face, choosing one first if needed; does nothing while connected or connecting. */
    fun start() {
        if (job?.isActive == true || interactiveClient != null) return
        job = scope.launch {
            val face = chooseFace()
            if (face == null) {
                Log.w(TAG, "No watch face installed")
                setWallpaper(context, ComponentName(context, BlankWallpaperService::class.java))
                return@launch
            }
            try {
                interactiveClient = connect(face)
                Log.i(TAG, "Watch face hosted: ${face.flattenToShortString()}")
            } catch (e: Exception) {
                Log.e(TAG, "Watch face not hosted: ${face.flattenToShortString()}", e)
                close()
                setWallpaper(context, ComponentName(context, BlankWallpaperService::class.java))
            }
        }
    }

    private fun chooseFace(): ComponentName? {
        val faces = installedWatchFaces(context)
        val current = currentWallpaper(context)
        return when {
            current in faces -> current
            else -> PREFERRED_FACES.firstOrNull { it in faces } ?: faces.firstOrNull()
        }
    }

    private suspend fun connect(face: ComponentName): InteractiveWatchFaceClient {
        val control = WatchFaceControlClient.createWatchFaceControlClient(context, face.packageName)
        controlClient = control
        val instance = scope.async {
            control.getOrCreateInteractiveWatchFaceClient(
                instanceId = "secondos:${face.flattenToShortString()}",
                deviceConfig = DeviceConfig(
                    hasLowBitAmbient = false,
                    // AMOLED
                    hasBurnInProtection = true,
                    analogPreviewReferenceTimeMillis = 0,
                    digitalPreviewReferenceTimeMillis = 0
                ),
                watchUiState = WatchUiState(inAmbientMode = false, interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL),
                userStyle = null,
                slotIdToComplicationData = null,
                previewImageUpdateRequestedExecutor = context.mainExecutor,
                previewImageUpdateRequestedListener = {}
            )
        }
        // The face's engine already runs this instance (after a reboot, or the launcher restarted)
        withTimeoutOrNull(PENDING_MS) { instance.await() }?.let { return it }
        // Otherwise the instance is pending: start the face's engine anew, so that it takes it. Setting the
        // same wallpaper again doesn't restart the engine, hence the blank one in between.
        setWallpaper(context, ComponentName(context, BlankWallpaperService::class.java))
        setWallpaper(context, face)
        try {
            return withTimeout(ENGINE_MS) { instance.await() }
        } catch (e: Exception) {
            instance.cancel()
            throw e
        }
    }

    private fun close() {
        interactiveClient?.close()
        interactiveClient = null
        controlClient?.close()
        controlClient = null
    }
}
