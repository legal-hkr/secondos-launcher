package sh.hnet.watch.launcher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What is being played, as the playback screen and the card show it (watch link SPEC §4.2, §4.3).
 *
 * @param fromPhone The bridge's session: what the phone plays
 * @param linkLost The phone's playback as it was when the link went; what the phone does now isn't known
 * @param positionAt When [position] was true, in elapsed real time; the position counts on from there by [speed] while playing
 * @param volumeMax 0 when the volume can't be changed from here
 */
class PlaybackInfo(
    val fromPhone: Boolean,
    val linkLost: Boolean,
    val appName: String?,
    val appIcon: Bitmap?,
    val title: String?,
    val artist: String?,
    val album: String?,
    val cover: Bitmap?,
    val playing: Boolean,
    val buffering: Boolean,
    val position: Long,
    val positionAt: Long,
    val speed: Float,
    /** Milliseconds; 0 when the length isn't known (a live stream). */
    val duration: Long,
    val canPlay: Boolean,
    val canPause: Boolean,
    val canPrevious: Boolean,
    val canNext: Boolean,
    val volume: Int,
    val volumeMax: Int,
) {
    /** Where the playback is at [now] (elapsed real time). */
    fun positionAt(now: Long): Long {
        val moved = if (playing) position + ((now - positionAt) * speed).toLong() else position
        return if (duration > 0) moved.coerceIn(0, duration) else moved.coerceAtLeast(0)
    }

    /**
     * Still something to show at [now]: playing, or paused for no longer than [PAUSED_SHOWN_MS] (owner, D71: the card
     * goes a minute after a pause and is back when the playback goes on).
     */
    fun shownAt(now: Long): Boolean = playing || buffering || now - positionAt < PAUSED_SHOWN_MS

    companion object {
        const val PAUSED_SHOWN_MS = 60_000L
    }
}

/**
 * The media session the watch shows and controls (watch link SPEC §4.2): of Android's active sessions the first that
 * plays, else the first that is paused – Android lists the one last used first. The phone's playback is one of them,
 * the bridge's session (LOGIKA-4 §4); a player on the watch itself would be another, shown the same way.
 *
 * Android shows an app other apps' sessions while its notification listener is connected: followed from then.
 */
class Playback(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val _info = MutableStateFlow<PlaybackInfo?>(null)

    /** Null while nothing plays or is paused. */
    val info: StateFlow<PlaybackInfo?> = _info.asStateFlow()

    private val _startedAt = MutableStateFlow(0L)

    /**
     * When the playback last started (elapsed real time; 0 – not yet): it went on after nothing had played for as
     * long as a paused playback's card stays ([PlaybackInfo.PAUSED_SHOWN_MS]). A new track, a player that stops for a
     * moment between two tracks, going on after a shorter pause or the phone's link coming back is no start. The
     * playback screen shows by itself from a start on (watch link SPEC §4.2.5; owner, 18 Dec 2026).
     */
    val startedAt: StateFlow<Long> = _startedAt.asStateFlow()

    private val _dismissedStart = MutableStateFlow(0L)

    /** The start ([startedAt]) whose playback screen the user left: not shown by itself again until the next start. */
    val dismissedStart: StateFlow<Long> = _dismissedStart.asStateFlow()

    /** The user left the playback screen. */
    fun dismissStart() {
        _dismissedStart.value = _startedAt.value
    }

    /** The playback screen is in front again, whoever brought it: a start left before counts anew, until the user leaves it once more. */
    fun recallStart() {
        _dismissedStart.value = 0L
    }

    // Main thread only
    private var listener: ComponentName? = null
    private val followed = HashMap<MediaSession.Token, Followed>()

    /**
     * A session being followed, with what its callback last brought: asking the controller instead is a call to the
     * system each time, and for the metadata a new copy of its pictures (review).
     */
    private class Followed(val controller: MediaController, val callback: MediaController.Callback) {
        var state: PlaybackState? = null
        var metadata: MediaMetadata? = null
        var cover: Bitmap? = null
        var icon: Bitmap? = null

        fun take(new: MediaMetadata?) {
            metadata = new
            cover = new?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: new?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            icon = new?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }
    }
    private var order: List<MediaSession.Token> = emptyList()
    private var current: MediaController? = null

    /** Until when something was last playing (elapsed real time). */
    private var lastActive = NEVER

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { controllers -> follow(controllers.orEmpty()) }

    fun onListenerConnected(component: ComponentName) = main.post {
        if (listener != null) return@post
        try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, component, main)
            listener = component
            // What plays already when the launcher starts to follow (a new process, the listener back) didn't start now
            follow(manager.getActiveSessions(component), counted = false)
        } catch (e: SecurityException) {
            Log.w(TAG, "Media sessions not followed: no access")
        }
    }

    fun onListenerDisconnected() = main.post {
        if (listener == null) return@post
        listener = null
        manager.removeOnActiveSessionsChangedListener(sessionsChanged)
        follow(emptyList())
    }

    private fun follow(controllers: List<MediaController>, counted: Boolean = true) {
        val tokens = controllers.mapTo(HashSet()) { it.sessionToken }
        followed.entries.removeAll { (token, session) -> (token !in tokens).also { gone -> if (gone) session.controller.unregisterCallback(session.callback) } }
        for (controller in controllers) {
            val token = controller.sessionToken
            if (token in followed) continue
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    followed[token]?.state = state
                    update()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    followed[token]?.take(metadata)
                    update()
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = update()
                override fun onExtrasChanged(extras: android.os.Bundle?) = update()
                override fun onSessionDestroyed() = follow(order.mapNotNull { followed[it]?.controller }.filter { it.sessionToken != token })
            }
            controller.registerCallback(callback, main)
            // As it is now; from here on the callback brings the changes
            followed[token] = Followed(controller, callback).apply {
                state = controller.playbackState
                take(controller.metadata)
            }
        }
        order = controllers.map { it.sessionToken }
        update(counted)
    }

    private fun update(counted: Boolean = true) {
        val sessions = order.mapNotNull { followed[it] }
        val chosen = sessions.firstOrNull { active(it.state) } ?: sessions.firstOrNull { it.state?.state == PlaybackState.STATE_PAUSED }
        current = chosen?.controller
        val before = _info.value
        val now = chosen?.let(::info)
        _info.value = now
        // Until when something was last playing: until this change, if it played up to now. The phone's playback
        // without the link counts as going on – the phone says what happened meanwhile when it is back (review: a
        // walk out of range was a new start). Buffering and skipping are neither playing nor a pause (review)
        val time = SystemClock.elapsedRealtime()
        when {
            before == null -> Unit
            before.playing || before.linkLost -> lastActive = time
            // Found paused, never seen playing: since its pause
            lastActive == NEVER && !before.buffering -> lastActive = before.positionAt
        }
        if (now?.playing == true) {
            if (!counted) lastActive = time else if (lastActive == NEVER || time - lastActive >= PlaybackInfo.PAUSED_SHOWN_MS) _startedAt.value = time
        }
    }

    private fun active(state: PlaybackState?): Boolean = when (state?.state) {
        PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
        PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> false
    }

    private fun info(session: Followed): PlaybackInfo? {
        val controller = session.controller
        val state = session.state ?: return null
        val metadata = session.metadata
        val fromPhone = controller.packageName == BRIDGE_PACKAGE
        val volume = controller.playbackInfo
        val actions = state.actions
        val extras = if (fromPhone) controller.extras else null
        val appName = if (fromPhone) {
            extras?.getString(EXTRA_PHONE_APP_NAME)
        } else {
            try {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(controller.packageName, 0)).toString()
            } catch (e: Exception) {
                null
            }
        }
        return PlaybackInfo(
            fromPhone = fromPhone,
            linkLost = extras?.getBoolean(EXTRA_PHONE_AWAY) == true,
            appName = appName,
            appIcon = session.icon,
            title = (metadata?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: metadata?.getText(MediaMetadata.METADATA_KEY_TITLE))?.toString()?.takeIf { it.isNotBlank() },
            artist = (metadata?.getText(MediaMetadata.METADATA_KEY_ARTIST) ?: metadata?.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.toString()?.takeIf { it.isNotBlank() },
            album = metadata?.getText(MediaMetadata.METADATA_KEY_ALBUM)?.toString()?.takeIf { it.isNotBlank() },
            cover = session.cover,
            playing = state.state == PlaybackState.STATE_PLAYING,
            buffering = state.state != PlaybackState.STATE_PLAYING && active(state),
            position = state.position,
            positionAt = state.lastPositionUpdateTime,
            speed = state.playbackSpeed.takeIf { it > 0f } ?: 1f,
            duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
            canPlay = actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            canPause = actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            canPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            volume = volume.currentVolume,
            volumeMax = if (volume.volumeControl == VolumeProvider.VOLUME_CONTROL_FIXED) 0 else volume.maxVolume,
        )
    }

    fun play() = control("play") { it.transportControls.play() }
    fun pause() = control("pause") { it.transportControls.pause() }
    fun previous() = control("previous") { it.transportControls.skipToPrevious() }
    fun next() = control("next") { it.transportControls.skipToNext() }

    private fun control(name: String, action: (MediaController) -> Unit) {
        main.post {
            val controller = current
            // The control's name only: nothing of what is played
            Log.i(TAG, "Control $name: ${if (controller != null) "to the session" else "no session"}")
            controller?.let(action)
        }
    }

    /** One step up or down, without Android's volume panel. */
    fun adjustVolume(up: Boolean) = main.post { current?.adjustVolume(if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0) }

    private companion object {
        const val TAG = "Playback"
        const val NEVER = Long.MIN_VALUE
        const val BRIDGE_PACKAGE = "sh.hnet.watch.bridge"

        /** The phone app's name in the bridge's session (its `PhoneMedia`). */
        const val EXTRA_PHONE_APP_NAME = "sh.hnet.watch.bridge.media.app"

        /** The bridge's session without the link to the phone (its `PhoneMedia`). */
        const val EXTRA_PHONE_AWAY = "sh.hnet.watch.bridge.media.away"
    }
}
