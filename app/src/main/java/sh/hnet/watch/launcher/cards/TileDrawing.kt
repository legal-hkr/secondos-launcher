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
import androidx.wear.protolayout.StateBuilders.State
import androidx.wear.protolayout.expression.pipeline.StateStore
import androidx.wear.protolayout.renderer.ProtoLayoutVisibilityState
import androidx.wear.protolayout.renderer.impl.ProtoLayoutViewInstance
import androidx.wear.protolayout.renderer.inflater.StandardResourceResolvers
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.CancellationException

/**
 * The view one app's tile is drawn in: [frame], with whatever [draw] was given last. [onTap]: a tap that asks the app
 * for the next layout, with the state it leaves. Main thread; [close] lets go of everything.
 */
class TileDrawing(context: Context, private val packageName: String, onTap: (State) -> Unit) : AutoCloseable {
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
        try {
            states.setAppStateEntryValues(look.state?.keyToValueMapping.orEmpty())
            Futures.addCallback(instance.renderAndAttach(look.layout.toProto(), look.resources.toProto(), frame), told, here)
        } catch (e: RuntimeException) {
            told.onFailure(e)
        }
    }

    private val told = object : FutureCallback<Any?> {
        override fun onSuccess(result: Any?) = Unit

        override fun onFailure(t: Throwable) {
            // Canceled: a newer look came before this one was in place
            if (t !is CancellationException) Log.w(TAG, "Not drawn: $packageName, ${t.javaClass.simpleName}")
        }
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
    }
}
