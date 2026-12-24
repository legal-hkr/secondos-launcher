// androidx's public renderer of tiles (TileRenderer) looks a tile's pictures up among the resources of the app it runs
// in: it is made for an app's previews of its own tiles. What it stands on draws another app's tile as well, with that
// app's resources – for whoever hosts tiles, and kept by androidx for its own libraries (@RestrictTo): the host is Wear
// OS's own home. On SecondOS that host is this app, and this file is the one place that uses it (as face/WearSources
// is for the faces' data). Looked at again with each new version of the library.
@file:SuppressLint("RestrictedApi")

package sh.hnet.watch.launcher.cards

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.wear.protolayout.ResourceBuilders.ImageResource
import androidx.wear.protolayout.StateBuilders.State
import androidx.wear.protolayout.expression.pipeline.StateStore
import androidx.wear.protolayout.renderer.ProtoLayoutVisibilityState
import androidx.wear.protolayout.renderer.common.RenderingArtifact
import androidx.wear.protolayout.renderer.common.RenderingArtifact.FailedRenderingArtifact
import androidx.wear.protolayout.renderer.impl.ProtoLayoutViewInstance
import androidx.wear.protolayout.renderer.inflater.StandardResourceResolvers
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.CancellationException

/**
 * The view one app's tile is drawn in: [frame], with whatever [draw] was given last. [onTap]: a tap that asks the app
 * for the next layout, with the state it leaves. [onUndrawn]: it can't be drawn, and nothing stands in [frame]. Main
 * thread; [close] lets go of everything.
 */
class TileDrawing(context: Context, private val packageName: String, onTap: (State) -> Unit, private val onUndrawn: (TileLook) -> Unit) : AutoCloseable {
    val frame: ViewGroup = FrameLayout(context)
    private val states = StateStore(emptyMap())
    private val here = MoreExecutors.newDirectExecutorService()
    private val instance = ProtoLayoutViewInstance(
        ProtoLayoutViewInstance.Config.Builder(Taps(context), here, here, TileService.EXTRA_CLICKABLE_ID)
            .setAnimationEnabled(true)
            .setStateStore(states)
            .setLoadActionListener { next -> onTap(State.fromProto(next)) }
            .setResourceResolverProvider { host, pictures, executor, moving ->
                StandardResourceResolvers.forRemoteService(pictures, packageName, host.packageManager.getResourcesForApplication(packageName), host, executor, moving).build()
            }
            .build(),
    )

    /** Something was drawn already. */
    private var drawn = false

    init {
        // The library begins as if it were: a tile only shown small, or kept beside the one looked at, would count its seconds
        looked(false)
    }

    /** The tile is what is on the screen: it moves and follows the time; no longer: neither. */
    fun looked(at: Boolean) {
        instance.setLayoutVisibility(if (at) ProtoLayoutVisibilityState.VISIBILITY_STATE_FULLY_VISIBLE else ProtoLayoutVisibilityState.VISIBILITY_STATE_INVISIBLE)
        instance.setUpdatesEnabled(at)
    }

    /**
     * Draws [look], the first one before this returns; of a layout that was there already only what is new in it, once
     * what goes has moved out. One that can't be drawn leaves what there was: another app's mistake is not to take the
     * home screen down.
     */
    fun draw(look: TileLook) {
        val told = Told(look)
        try {
            require(look.resources.idToImageMapping.values.none(::tooLarge)) { "A picture is too large" }
            states.setAppStateEntryValues(look.state?.keyToValueMapping.orEmpty())
            // Not its renderAndAttach, which keeps to itself that a layout couldn't be drawn (1.4.2)
            Futures.addCallback(instance.renderLayoutAndAttach(look.layout.toProto(), look.resources.toProto(), frame), told, here)
        } catch (e: RuntimeException) {
            told.onFailure(e)
        }
    }

    private inner class Told(private val look: TileLook) : FutureCallback<RenderingArtifact> {
        override fun onSuccess(result: RenderingArtifact) {
            if (result is FailedRenderingArtifact) failed("a layout without content") else drawn = true
        }

        override fun onFailure(t: Throwable) {
            // Canceled: a newer look came before this one was in place
            if (t !is CancellationException) failed(t.javaClass.simpleName)
        }

        private fun failed(why: String) {
            Log.w(TAG, "Not drawn: $packageName, $why")
            if (!drawn) onUndrawn(look)
        }
    }

    /**
     * Android ends a process that draws too large a picture, which here is the home. The library keeps an app's
     * pictures within a limit, but those sent as a file's contents only from Android 12 on.
     */
    private fun tooLarge(picture: ImageResource): Boolean {
        val sent = picture.inlineResource ?: return false
        return sent.widthPx.toLong() * sent.heightPx > MOST_PIXELS
    }

    override fun close() = instance.close()

    /** Where a tap on the tile starts what its app says (the library lets through only what is open to every app). What can't be started isn't. */
    private class Taps(base: Context) : ContextWrapper(base) {
        override fun startActivity(intent: Intent) = try {
            super.startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Not started: ${intent.component?.packageName}, ${e.javaClass.simpleName}")
            Unit
        }
    }

    private companion object {
        const val TAG = "TileDrawing"

        /** The library's own limit, 20 MB at four bytes each. */
        const val MOST_PIXELS = 5L * 1024 * 1024
    }
}
