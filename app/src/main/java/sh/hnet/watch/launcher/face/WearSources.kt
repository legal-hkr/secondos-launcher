// The wire interfaces of Wear's complication data sources and the conversion of what comes over them are kept by
// androidx for its own libraries (@RestrictTo(LIBRARY)): the host of the faces is Wear OS's own home. On SecondOS that
// host is this app, and this file is the one place that speaks to a source (owner's D149, LOGIKA §31).
@file:SuppressLint("RestrictedApi")

package sh.hnet.watch.launcher.face

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.wearable.complications.IComplicationManager
import android.support.wearable.complications.IComplicationProvider
import android.util.Log
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.toApiComplicationData
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import android.support.wearable.complications.ComplicationData as WireData

/**
 * The sources of data that apps offer for watch faces' slots – Wear's complication data sources: a service in the
 * app, which whoever hosts the faces binds and asks. Each call here binds the service, makes its call on [calls] –
 * apart from the main thread, since the calls wait for the app, and one after another, so that an app hears them in
 * the order they were made – and lets go again; an app that doesn't answer in [TIMEOUT_MS] has nothing to say.
 */
class WearSources(private val context: Context, private val calls: Executor) {
    private val main = Handler(Looper.getMainLooper())

    /**
     * The kinds of data [component] gives, as its manifest says them; none when it isn't such a source or isn't on
     * the watch – also before the first unlock, for a source that waits for it.
     */
    fun offered(component: ComponentName): List<ComplicationType> {
        val intent = Intent(ACTION_UPDATE_REQUEST).setComponent(component)
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            // Android 11 (SecondOS on the Summit 3) has only the int-flags form
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }
        val said = found.firstOrNull()?.serviceInfo?.metaData?.getString(META_SUPPORTED_TYPES) ?: return emptyList()
        return said.split(',').mapNotNull { TYPES[it.trim()] }
    }

    /**
     * Asks [component] for the data of the slot it knows as [id], as [type]. [answer] is called once, on some
     * thread: with the data, or with null when the source has nothing new, can't be reached, sends what can't be
     * read or doesn't answer in time.
     */
    fun ask(component: ComponentName, id: Int, type: ComplicationType, answer: (ComplicationData?) -> Unit) {
        val answered = AtomicBoolean()
        fun once(data: ComplicationData?) {
            if (answered.compareAndSet(false, true)) answer(data)
        }
        val kind = type.toWireComplicationType()
        with(component, failed = { once(null) }) { source, done ->
            val manager = object : IComplicationManager.Stub() {
                override fun updateComplicationData(complicationId: Int, data: WireData?) {
                    once(
                        when {
                            data == null -> null
                            // Only the kind asked for, or the source's word that it has none: a face is never handed
                            // a kind its slot didn't name (androidx sources keep to this themselves; review)
                            data.type != kind && data.type != WireData.TYPE_NO_DATA -> null
                            // What an app sends is the app's making: what can't be read counts as nothing. (The
                            // library itself logs what it couldn't read, contents included, before it throws.)
                            else -> try {
                                data.toApiComplicationData()
                            } catch (e: Exception) {
                                Log.w(TAG, "Unreadable data from ${component.flattenToShortString()}: ${e.javaClass.simpleName}")
                                null
                            }
                        },
                    )
                    done()
                }
            }
            source.onUpdate(id, kind, manager)
        }
    }

    /** Tells [component] that a face now shows its data in the slot it will know as [id]. */
    fun activated(component: ComponentName, id: Int, type: ComplicationType) = with(component) { source, done ->
        source.onComplicationActivated(id, type.toWireComplicationType(), NoAnswer)
        done()
    }

    /** Tells [component] that the slot [id] no longer shows its data. */
    fun deactivated(component: ComponentName, id: Int) = with(component) { source, done ->
        source.onComplicationDeactivated(id)
        done()
    }

    /**
     * Binds [component] and runs [call] with it; [call] says when it is done with the binding. Whatever goes wrong –
     * no such service, no permission, the app's process gone, no word in time – is [failed], once.
     */
    private fun with(component: ComponentName, failed: () -> Unit = {}, call: (IComplicationProvider, done: () -> Unit) -> Unit) {
        val connection = object : ServiceConnection {
            private var over = false

            /** On the main thread, once: the binding is let go. */
            fun end(asFailure: Boolean) {
                if (over) return
                over = true
                main.removeCallbacksAndMessages(this)
                try {
                    context.unbindService(this)
                } catch (e: IllegalArgumentException) {
                    // Never bound
                }
                if (asFailure) failed()
            }

            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                val source = IComplicationProvider.Stub.asInterface(service)
                calls.execute {
                    try {
                        call(source) { main.post { end(asFailure = false) } }
                    } catch (e: Exception) {
                        Log.w(TAG, "No answer from ${component.flattenToShortString()}: ${e.javaClass.simpleName}")
                        main.post { end(asFailure = true) }
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = end(asFailure = true)

            override fun onNullBinding(name: ComponentName) = end(asFailure = true)

            override fun onBindingDied(name: ComponentName) = end(asFailure = true)
        }
        main.post {
            val bound = try {
                context.bindService(Intent(ACTION_UPDATE_REQUEST).setComponent(component), connection, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                Log.w(TAG, "May not bind ${component.flattenToShortString()}")
                false
            }
            if (bound) main.postDelayed({ connection.end(asFailure = true) }, connection, TIMEOUT_MS) else connection.end(asFailure = true)
        }
    }

    /** The answering side for a call that expects no data. */
    private object NoAnswer : IComplicationManager.Stub() {
        override fun updateComplicationData(complicationId: Int, data: WireData?) = Unit
    }

    companion object {
        /** The action a source's service answers (androidx `ComplicationDataSourceService`). */
        const val ACTION_UPDATE_REQUEST = "android.support.wearable.complications.ACTION_COMPLICATION_UPDATE_REQUEST"
        private const val META_SUPPORTED_TYPES = "android.support.wearable.complications.SUPPORTED_TYPES"

        // The names a source's manifest uses for the kinds of data; the kinds Android 13 added aren't the watch's
        private val TYPES = mapOf(
            "SHORT_TEXT" to ComplicationType.SHORT_TEXT,
            "LONG_TEXT" to ComplicationType.LONG_TEXT,
            "RANGED_VALUE" to ComplicationType.RANGED_VALUE,
            "ICON" to ComplicationType.MONOCHROMATIC_IMAGE,
            "SMALL_IMAGE" to ComplicationType.SMALL_IMAGE,
            "LARGE_IMAGE" to ComplicationType.PHOTO_IMAGE,
        )

        /** A source gathers its answer itself (Zdrowie has the step counter hand over what it holds: up to 2 s). */
        private const val TIMEOUT_MS = 5_000L
        private const val TAG = "WearSources"
    }
}
