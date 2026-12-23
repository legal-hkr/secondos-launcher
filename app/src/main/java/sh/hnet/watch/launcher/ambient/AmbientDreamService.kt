package sh.hnet.watch.launcher.ambient

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.face.FaceState
import sh.hnet.watch.launcher.system.DozingDream
import sh.hnet.watch.launcher.ui.LauncherTheme
import sh.hnet.watch.launcher.ui.OwnFaceAmbient
import sh.hnet.watch.launcher.ui.WindowOwner

private const val TAG = "AmbientDream"

/** What the always-on screen leaves in front as it is, no window over it: the face, the playback screen, an app's workout. */
enum class Stays { FACE, PLAYBACK, WORKOUT }

/** A dream whose window hasn't come up by then – or the face, brought in a workout's place – dozes with the screen off instead of leaving it on. */
private const val WINDOW_MS = 3000L

/**
 * The watch's doze component (`config_dozeComponent`): Android starts it every time the watch goes to sleep, and what
 * it asks for is what the sleeping watch's screen does ([Way]):
 * - Nothing to show – the option off, the watch off the wrist, saving its battery or locked ([AmbientDisplay.shows]):
 *   no window, the screen off, which is how the watch always slept.
 * - The face is what is on the screen (the home, nothing over the face): no window either – the face simply stays,
 *   and the home shows it in its ambient look (`FaceScreen`). A window put over it would cost a black moment: going
 *   to sleep, Android swaps windows without a transition, the old one gone before the new one has drawn (owner: the
 *   face vanished, came back, and only then dimmed).
 * - The playback screen is in front, which has a look of its own for this ([Stays.PLAYBACK]; owner, 22 Dec 2026), or
 *   an app's screen with a workout under way ([Stays.WORKOUT]), drawn by its app: they stay too, without a window of
 *   this dream's, and as with the face it is the one thing in front that counts. The workout over while the watch
 *   sleeps, the face is brought in front and stays instead.
 * - Something else is in front, an app or one of the launcher's screens: a window over it, see-through to what is
 *   under every window on a watch – the wallpaper, which is the face. The launcher's own face isn't a wallpaper and
 *   is drawn in that window, in its ambient look. Here the black moment stays: what was in front goes, the face comes.
 * What is shown, how bright and how often: [AmbientDisplay].
 *
 * The system keeps the screen as it was until this dream starts to doze: every way through here ends in a call that
 * does, or the screen of a sleeping watch would stay on. It all happens on the launcher's main thread, as a dream's
 * calls do: a main thread that hangs keeps the watch from sleeping until the system ends the process for it.
 */
class AmbientDreamService : DozingDream(), AmbientDisplay.Screen {
    private enum class Way { OFF, STAYS, COVERS }

    private val app get() = application as LauncherApplication
    private val handler = Handler(Looper.getMainLooper())
    private var way = Way.OFF

    /** What stays, [Way.STAYS]. */
    private var stays: Stays? = null
    private var started = false

    /** While something stays without a window over it: watching that it stays in front. */
    private var watching: Job? = null

    /** The window made see-through: each window once – a changed text size or language brings a new one. */
    private var prepared: Window? = null

    /** What Compose in the window now up lives by. */
    private var owner: WindowOwner? = null

    private val late = Runnable {
        if (started) return@Runnable
        Log.w(TAG, "No window in time: the screen goes off")
        if (dozes) off() else finish()
    }

    override fun onCreate() {
        super.onCreate()
        // No hold on the screen: what it does is the dozing's own matter
        isScreenBright = false
        way = try {
            when {
                !app.ambient.shows() -> Way.OFF
                else -> {
                    stays = app.staysInFront()
                    if (stays != null) Way.STAYS else Way.COVERS
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Not known whether to show the face", e)
            Way.OFF
        }
        if (way == Way.COVERS) handler.postDelayed(late, WINDOW_MS) else withoutWindow()
    }

    /**
     * The window's attributes are first set while its activity is being created, before the window is added to the
     * screen: made see-through then, it is see-through from its first frame – and drawn as a window that is, cleared
     * before each frame (review: one made so later keeps its last picture where nothing is drawn any more).
     */
    override fun onWindowAttributesChanged(attrs: WindowManager.LayoutParams) {
        super.onWindowAttributesChanged(attrs)
        prepare()
    }

    /** True when the window was made see-through by this call. */
    private fun prepare(): Boolean {
        val window = window ?: return false
        if (prepared === window) return false
        // First: the two calls below come back here
        prepared = window
        // The face is the wallpaper under this window; the dream's theme gives the window a black background
        window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val window = window ?: return
        // Made see-through only now: the window's callback is this service, not an activity, and nobody else hands
        // the changed attributes on to a window already added
        if (prepare()) window.windowManager.updateViewLayout(window.decorView, window.attributes)
        owner?.stop()
        val owner = WindowOwner().also { this.owner = it }
        setContentView(
            ComposeView(window.context).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    LauncherTheme {
                        val face by app.faceHost.state.collectAsStateWithLifecycle()
                        val now by app.ambient.now.collectAsStateWithLifecycle()
                        val status by app.status.status.collectAsStateWithLifecycle()
                        // A face that runs draws itself, as the wallpaper; without one the launcher's own is the face
                        if (face !is FaceState.Running) OwnFaceAmbient(now, status)
                    }
                }
            },
        )
        owner.start()
    }

    override fun onDetachedFromWindow() {
        owner?.stop()
        owner = null
        super.onDetachedFromWindow()
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        // Again for a window that came up anew: the dream is under way
        if (started) return
        started = true
        handler.removeCallbacks(late)
        if (!dozes) {
            // Started as a screen saver, which it isn't
            finish()
            return
        }
        if (way == Way.OFF) {
            off()
            return
        }
        try {
            app.ambient.begin(this, byApp = stays == Stays.WORKOUT)
            // What stays does so as it is, with no window of this dream's over it: whatever comes in front of it while
            // the watch sleeps – another app's screen, one of the launcher's own – would show on the always-on
            // screen as if the watch were awake. Then the screen goes off instead (review)
            if (way == Way.STAYS) {
                watching = app.scope.launch {
                    if (stays == Stays.WORKOUT) {
                        app.workoutInFrontNow.first { !it }
                        app.ambient.face(this@AmbientDreamService)
                        app.bringFace()
                        withTimeoutOrNull(WINDOW_MS) { app.homeStaysNow.first { it } }
                    }
                    app.homeStaysNow.first { !it }
                    app.ambient.lost(this@AmbientDreamService)
                }
            }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Always-on screen not started", e)
            off()
        }
    }

    /**
     * The watch wakes. The system says so here first; the dream's window goes only once the screen under it is up,
     * moments later (review). So at once: the face in its usual look, the face in front if that is what this waking
     * shows – under this window, which then gives way to it, not to the app left at sleep –, and no input kept by a
     * window on its way out.
     */
    override fun onWakeUp() {
        watching?.cancel()
        if (way != Way.OFF) {
            try {
                app.ambient.end(this)
                // Only once the launcher has heard of this sleep: until the system's broadcast said the screen went
                // off – which comes after the dozing began – what it knows of "asleep since" and "in front at sleep"
                // is the sleep before, and a watch woken within the moment would lose the app it was in (review)
                if (way == Way.COVERS && !app.wake.screenOn.value) app.faceIfWakingShowsIt()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Waking", e)
            }
        }
        window?.let { window ->
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            if (window.decorView.isAttachedToWindow) window.windowManager.updateViewLayout(window.decorView, window.attributes)
        }
        super.onWakeUp()
    }

    override fun onDreamingStopped() {
        watching?.cancel()
        handler.removeCallbacks(late)
        if (way != Way.OFF) app.ambient.end(this)
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        watching?.cancel()
        handler.removeCallbacks(late)
        owner?.stop()
        owner = null
        super.onDestroy()
    }

    override fun draw(brightness: Int) = doze(Display.STATE_DOZE, brightness)

    override fun rest(brightness: Int) = doze(Display.STATE_DOZE_SUSPEND, brightness)

    override fun off() = dozeOff()

    // What wakes the watch – the crown's press, the buttons, a touch where touches wake it – does so before it gets
    // here. Whatever does get here must do nothing: a dream ends on any input, and a dozing watch whose dream ends
    // goes to sleep with its screen off – the crown turned by a sleeve would turn the face off.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = true

    override fun dispatchKeyShortcutEvent(event: KeyEvent): Boolean = true

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = true

    override fun dispatchTrackballEvent(event: MotionEvent): Boolean = true

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = true
}
