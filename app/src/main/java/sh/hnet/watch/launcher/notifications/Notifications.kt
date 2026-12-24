package sh.hnet.watch.launcher.notifications

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.os.BundleCompat
import java.io.IOException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import android.app.RemoteInput
import android.content.Intent
import android.os.Handler
import android.os.Looper
import sh.hnet.watch.launcher.device.BridgeContract
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import sh.hnet.watch.launcher.LauncherApplication
import sh.hnet.watch.launcher.system.LockscreenVisibility

private const val TAG = "Notifications"

/** A notification's action as a button (SPEC §3.7.3). [reply]: it takes a text first. */
data class NotificationAction(val title: String, val icon: Icon?, val intent: PendingIntent, val reply: ReplyInput? = null)

/** What a reply takes (the action's `RemoteInput`): one of the app's own suggestions, or with [freeForm] any text. */
data class ReplyInput(val resultKey: String, val choices: List<String>, val freeForm: Boolean)

/** A notification as the list and its screen show it (LOGIKA §15). */
data class NotificationItem(
    val key: String,
    /** Android's group (setGroup) of the app, or null. */
    val groupKey: String?,
    val packageName: String,
    val appName: String,
    val time: Long,
    val title: String,
    /** The short text (up to two lines in the list). */
    val text: String,
    /** The whole text: the big text or the messages, in full. */
    val fullText: String,
    val ongoing: Boolean,
    val clearable: Boolean,
    val actions: List<NotificationAction>,
    val contentIntent: PendingIntent?,
    /** Opening it removes it (FLAG_AUTO_CANCEL), as SystemUI does on a tap. */
    val autoCancel: Boolean,
    val hasPicture: Boolean,
    /** What the app and the user said about it on a locked watch (D36 B). */
    val lockscreen: LockscreenFacts = LockscreenFacts(),
    /** The app's public version (`Notification.publicVersion`), shown on a locked watch instead of a private one. */
    val publicVersion: PublicVersion? = null,
    /**
     * From the phone (SPEC §3.7.7): posted by the bridge under the phone app's name. [icon] is then the phone app's icon,
     * which the notification carries – the app isn't on the watch.
     */
    val fromPhone: Boolean = false,
    val icon: PhoneIcon? = null,
    /**
     * Whose it is (the notification's large icon: in a conversation the other person's or the group's picture), shown
     * round in the app icon's place (bridge LOGIKA-4 D76). For one from the phone the same picture is the same hash;
     * a watch app's is taken as new with each post.
     */
    val avatar: PhoneIcon? = null,
    /** A conversation's messages, oldest first (`MessagingStyle`), for its own screen; empty for anything else. */
    val messages: List<NotificationMessage> = emptyList(),
    /** The time the notification counts, in place of when it came; null for most. */
    val chronometer: Chronometer? = null,
    /** A workout under way: ongoing, of Android's category for one, and leading to it. The face shows it by a mark, and a waking watch stays with it (Zdrowie's LOGIKA §52). */
    val workout: Boolean = false,
    /** Shown as a locked watch shows a private notification: the public version or "New notification" ([forLockedWatch]). */
    val redacted: Boolean = false,
)

/** A time that runs (`Notification.Builder.setUsesChronometer`): since [base] (ms since 1970), or [down] to it. */
data class Chronometer(val base: Long, val down: Boolean)

/**
 * One message of a conversation. [sender]: who wrote it, the user included; null where the notification's title
 * already names them (a chat between two). [time]: when it was sent, 0 when the app didn't say. [text]: its words, if it has any. [picture]: the picture it carries, by
 * address ([Notifications.messagePicture]); [pictureText] stands in for it where the picture can't be shown, as
 * Android has it.
 */
data class NotificationMessage(val sender: String?, val time: Long, val text: String, val picture: Uri? = null, val pictureText: String = "")

/**
 * A phone app's icon as a notification from the phone carries it. The same icon is the same [hash] (the bridge names
 * it): Android's [Icon] has no equality of its own, and without one every change of the list would read each row's
 * picture again (review).
 */
class PhoneIcon(val hash: String, val icon: Icon) {
    override fun equals(other: Any?) = other is PhoneIcon && other.hash == hash
    override fun hashCode() = hash.hashCode()
}

/** The title and text of a notification's public version. */
data class PublicVersion(val title: String, val text: String)

/** A row of the list: one notification, or a group shown as its newest notification with the count. */
data class NotificationEntry(val newest: NotificationItem, val count: Int, val keys: List<String>) {
    val isGroup get() = count > 1
}

/**
 * The watch's notifications (LOGIKA §15–§17): kept by the launcher's notification listener, grouped and ordered
 * for the list (ongoing first, then newest first), and the new ones that may peek.
 */
class Notifications(private val context: Context) {
    private val _items = MutableStateFlow<List<NotificationItem>>(emptyList())
    val items: StateFlow<List<NotificationItem>> = _items.asStateFlow()

    private val _unread = MutableStateFlow<Set<String>>(emptySet())
    /**
     * The notifications that arrived since the list was last opened, by key (the face's dot, SPEC §3.7.8): kept by key so a locked watch shows the dot only for one it shows (stage 4 review: a hidden one must not say that something arrived).
     */
    val unread: StateFlow<Set<String>> = _unread.asStateFlow()

    private val _peeks = MutableSharedFlow<Peek>(extraBufferCapacity = 4)
    /** New notifications that may be previewed ([Peeks] decides when and where; LOGIKA §17, §34). */
    val peeks: SharedFlow<Peek> = _peeks.asSharedFlow()

    /** A new notification that may peek, and when it came (a wrist raise within 10 s shows it). */
    data class Peek(val item: NotificationItem, val at: Long)

    private var listener: NotificationListenerService? = null

    /** Keys canceled but not yet gone: cancelNotification is asynchronous, they stay hidden until removed. */
    private val canceled = mutableSetOf<String>()

    /** The summary notification of each group (groupKey to key): dismissing a group takes its summary too. */
    private var summaries = emptyMap<String, String>()

    internal fun onConnected(service: NotificationListenerService) {
        listener = service
        reload()
    }

    internal fun onDisconnected(service: NotificationListenerService) {
        // An old instance going after a new one connected changes nothing
        if (listener !== service) return
        listener = null
        _items.value = emptyList()
    }

    internal fun onPosted(sbn: StatusBarNotification) {
        // Posted again after a cancel: it's back
        canceled -= sbn.key
        val known = _items.value.any { it.key == sbn.key }
        reload()
        if (sbn.packageName == context.packageName) return
        val n = sbn.notification
        // News as Android alerts for it (`NotificationManagerService.shouldMuteNotificationLocked`): a change of a
        // notification that alerts only once isn't, nor a group's notification that leaves the alert to another of the
        // group – how the bridge shows the phone's notifications again after a reconnection. A chat's next message
        // under the same notification is (review).
        if (known && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return
        if (sbn.isGroup && n.groupAlertBehavior == (if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) Notification.GROUP_ALERT_CHILDREN else Notification.GROUP_ALERT_SUMMARY)) return
        val item = _items.value.firstOrNull { it.key == sbn.key } ?: return
        if (item.ongoing) return
        _unread.value += sbn.key
        val service = listener ?: return
        val ranking = NotificationListenerService.Ranking()
        val ranked = service.currentRanking.getRanking(sbn.key, ranking)
        val dnd = service.currentInterruptionFilter.let { it != NotificationListenerService.INTERRUPTION_FILTER_ALL && it != NotificationListenerService.INTERRUPTION_FILTER_UNKNOWN }
        // No peek: Do not disturb, low importance and below (SPEC §3.7.6)
        if (!dnd && ranked && ranking.importance > NotificationManager.IMPORTANCE_LOW) {
            _peeks.tryEmit(Peek(item, SystemClock.elapsedRealtime()))
        }
    }

    internal fun onRemoved(sbn: StatusBarNotification) {
        canceled -= sbn.key
        _unread.value -= sbn.key
        reload()
    }

    internal fun onChanged() = reload()

    /** The list was opened: the face's dot goes. */
    fun markRead() {
        _unread.value = emptySet()
    }

    /** Dismisses notifications at once (owner, 16 Dec 2026: no Undo on the watch; "Clear all" asks first). */
    fun commitDismiss(keys: Collection<String>) {
        val service = listener
        keys.forEach { key ->
            if (service == null) return@forEach
            try {
                service.cancelNotification(key)
                // Hidden until the system confirms (the cancel is asynchronous)
                canceled += key
            } catch (e: Exception) {
                Log.w(TAG, "Not dismissed", e)
            }
        }
        reload()
    }

    /** Do not disturb on (priority only) or off, through the listener (LOGIKA §13). */
    fun setDoNotDisturb(enabled: Boolean) {
        listener?.requestInterruptionFilter(
            if (enabled) NotificationListenerService.INTERRUPTION_FILTER_PRIORITY else NotificationListenerService.INTERRUPTION_FILTER_ALL,
        )
    }

    /** Runs a notification's content intent; false when it was canceled meanwhile. */
    fun send(intent: PendingIntent): Boolean = try {
        intent.send()
        true
    } catch (e: PendingIntent.CanceledException) {
        false
    }

    /**
     * Runs an action, with [text] for a reply (handed over as Android's shade does, `RemoteInput`); false when it was
     * canceled meanwhile. [onResult]: called on the main thread with the result code the intent's receiver set – the
     * bridge sets what the phone answered for a phone notification's action ([BridgeContract]).
     */
    fun run(action: NotificationAction, text: String? = null, onResult: ((Int) -> Unit)? = null): Boolean = try {
        val fillIn = Intent()
        val reply = action.reply
        if (reply != null && text != null) {
            RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(reply.resultKey).build()), fillIn, Bundle().apply { putCharSequence(reply.resultKey, text) })
            RemoteInput.setResultsSource(fillIn, if (text in reply.choices) RemoteInput.SOURCE_CHOICE else RemoteInput.SOURCE_FREE_FORM_INPUT)
        }
        val finished = onResult?.let { result -> PendingIntent.OnFinished { _, _, code, _, _ -> result(code) } }
        action.intent.send(context, 0, fillIn, finished, Handler(Looper.getMainLooper()))
        true
    } catch (e: PendingIntent.CanceledException) {
        false
    }

    /** The list's rows: groups of two or more as one row (Android's groups, SPEC §3.7.1), ongoing first. */
    fun entries(items: List<NotificationItem>): List<NotificationEntry> {
        val (grouped, single) = items.partition { it.groupKey != null && items.count { o -> o.groupKey == it.groupKey } > 1 }
        val groups = grouped.groupBy { it.groupKey }.values.map { group ->
            NotificationEntry(group.maxBy { it.time }, group.size, group.filter { it.clearable }.map { it.key } + summaryOf(group.first()))
        }
        return (groups + single.map { NotificationEntry(it, 1, listOf(it.key) + summaryOf(it)) })
            .sortedWith(compareByDescending<NotificationEntry> { it.newest.ongoing }.thenByDescending { it.newest.time })
    }

    /** The group's summary key, to dismiss with the group's notifications. */
    private fun summaryOf(item: NotificationItem): List<String> = item.groupKey?.let { summaries[it] }?.let { listOf(it) } ?: emptyList()

    /** The big picture of a notification, only for its own screen (memory, LOGIKA §15). */
    fun picture(key: String): Bitmap? {
        val sbn = listener?.activeNotifications?.firstOrNull { it.key == key } ?: return null
        return BundleCompat.getParcelable(sbn.notification.extras, Notification.EXTRA_PICTURE, Bitmap::class.java)
    }

    /**
     * The picture a conversation's message carries ([NotificationMessage.picture]), for the notification's own screen.
     * Android lets a notification listener read what a notification names. Not on the main thread: it is read from
     * the notification's app.
     */
    fun messagePicture(uri: Uri): Bitmap? = try {
        // Read small: no larger than the screen
        val screen = context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) }
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longer = maxOf(info.size.width, info.size.height)
            if (longer > screen) decoder.setTargetSampleSize(longer / screen)
        }
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        // No access to it any more, or not a picture after all. The class only: a message could name the picture
        Log.w(TAG, "Picture not read: ${e.javaClass.simpleName}")
        null
    }

    private fun reload() {
        val service = listener ?: return
        val active = try {
            service.activeNotifications.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "No notifications", e)
            return
        }
        val ranking = service.currentRanking
        summaries = active.filter { it.notification.isGroupSummaryOf() }.associate { it.groupKey to it.key }
        _items.value = active
            .filter { it.key !in canceled || it.stays }
            // The launcher's own notifications aren't listed (LOGIKA §15)
            .filter { it.packageName != context.packageName }
            .filter { !it.notification.isGroupSummaryOf() }
            .mapNotNull { sbn ->
                val r = NotificationListenerService.Ranking()
                val ranked = ranking.getRanking(sbn.key, r)
                if (ranked && r.importance <= NotificationManager.IMPORTANCE_MIN) null else toItem(sbn, r.takeIf { ranked })
            }
    }

    /** The system doesn't let a listener take it away (`NotificationManagerService`): opened, it is still there (review). */
    private val StatusBarNotification.stays: Boolean
        get() = notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0

    private fun Notification.isGroupSummaryOf(): Boolean = flags and Notification.FLAG_GROUP_SUMMARY != 0

    /** An action as a button, or null for one the watch can't run: no intent, or an input that isn't text. */
    private fun action(action: Notification.Action): NotificationAction? {
        val intent = action.actionIntent ?: return null
        val inputs = action.remoteInputs.orEmpty()
        val reply = if (inputs.isEmpty()) {
            null
        } else {
            val input = inputs.firstOrNull { !it.isDataOnly } ?: return null
            val choices = input.choices.orEmpty().map { it.toString() }.filter { it.isNotBlank() }
            if (choices.isEmpty() && !input.allowFreeFormInput) return null
            ReplyInput(input.resultKey, choices, input.allowFreeFormInput)
        }
        return NotificationAction(action.title?.toString().orEmpty(), action.getIcon(), intent, reply)
    }

    private fun toItem(sbn: StatusBarNotification, ranking: NotificationListenerService.Ranking?): NotificationItem {
        val n = sbn.notification
        val extras: Bundle = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        // Who wrote each message, the user included; not the name the title already shows, as in a chat between two
        val posted = style?.messages.orEmpty()
        val conversation = buildList<NotificationMessage> {
            posted.forEachIndexed { index, m ->
                val sender = (m.person ?: style?.user)?.name?.toString()?.takeIf { it.isNotBlank() && it != title }
                val words = m.text?.toString().orEmpty()
                val picture = m.dataUri?.takeIf { m.dataMimeType?.startsWith("image/") == true }
                // An app posts a message's words and its picture as two messages of the same moment and sender (Android
                // shows a message's picture in place of its text): one message here (owner's test: they stood apart)
                val before = posted.getOrNull(index - 1)
                val last = lastOrNull()
                if (last != null && before != null && before.timestamp == m.timestamp && before.person?.key == m.person?.key && before.person?.name == m.person?.name && last.sender == sender && (last.picture == null) != (picture == null)) {
                    this[lastIndex] = if (picture != null) last.copy(picture = picture, pictureText = words) else last.copy(text = words)
                } else if (picture != null) {
                    add(NotificationMessage(sender, m.timestamp, "", picture, words))
                } else {
                    add(NotificationMessage(sender, m.timestamp, words))
                }
            }
            // Neither words nor a picture (a sound, a sticker without a text): nothing to show
        }.filter { it.text.isNotBlank() || it.picture != null }
        val messages = conversation.takeIf { it.isNotEmpty() }?.joinToString("\n") { m -> listOfNotNull(m.sender, listOf(m.text, m.pictureText).filter(String::isNotBlank).joinToString(" ").takeIf(String::isNotBlank)).joinToString(": ") }
        val pm = context.packageManager
        // Another app's name only from the bridge, which holds the system's permission for it: otherwise any app could pass for another
        val phoneApp = extras.getString(EXTRA_SUBSTITUTE_APP_NAME)?.takeIf {
            sbn.packageName == BRIDGE_PACKAGE && pm.checkPermission(PERMISSION_SUBSTITUTE_APP_NAME, sbn.packageName) == PackageManager.PERMISSION_GRANTED
        }
        val appName = phoneApp ?: try {
            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName
        }
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
        return NotificationItem(
            key = sbn.key,
            groupKey = if (sbn.isGroup && n.group != null) sbn.groupKey else null,
            packageName = sbn.packageName,
            appName = appName,
            time = n.`when`.takeIf { it > 0 } ?: sbn.postTime,
            title = title,
            text = text,
            fullText = messages?.takeIf { it.isNotBlank() } ?: big ?: text,
            ongoing = ongoing || n.flags and Notification.FLAG_NO_CLEAR != 0,
            clearable = sbn.isClearable,
            actions = n.actions.orEmpty().mapNotNull(::action),
            contentIntent = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            hasPicture = extras.containsKey(Notification.EXTRA_PICTURE),
            fromPhone = phoneApp != null,
            icon = if (phoneApp != null) extras.getString(EXTRA_ICON_HASH)?.let { hash -> n.smallIcon?.let { PhoneIcon(hash, it) } } else null,
            messages = conversation,
            avatar = n.getLargeIcon()?.let { PhoneIcon(extras.getString(EXTRA_AVATAR_HASH)?.takeIf { phoneApp != null } ?: "${sbn.key}@${sbn.postTime}", it) },
            chronometer = if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0) Chronometer(n.`when`, extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)) else null,
            workout = ongoing && n.category == CATEGORY_WORKOUT && n.contentIntent != null,
            lockscreen = LockscreenFacts(
                visibility = n.visibility,
                visibilityOverride = ranking?.let { LockscreenVisibility.override(it) } ?: LockscreenVisibility.NO_OVERRIDE,
                channelVisibility = ranking?.channel?.lockscreenVisibility ?: LockscreenVisibility.NO_OVERRIDE,
                importance = ranking?.importance ?: NotificationManager.IMPORTANCE_DEFAULT,
            ),
            publicVersion = n.publicVersion?.extras?.let { public ->
                PublicVersion(
                    title = public.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                    text = public.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
                )
            },
        )
    }

    companion object {
        /** `Notification.CATEGORY_WORKOUT`, which Android names from version 12 on. */
        private const val CATEGORY_WORKOUT = "workout"

        /** The phone link's bridge, and what lets it show a phone app's name (`Notification.EXTRA_SUBSTITUTE_APP_NAME`, system API). */
        private const val BRIDGE_PACKAGE = "sh.hnet.watch.bridge"
        private const val EXTRA_SUBSTITUTE_APP_NAME = "android.substName"

        /** The bridge's name for the phone app's icon in the notification (its `PhoneNotifications`); absent while the watch waits for the icon. */
        private const val EXTRA_ICON_HASH = "sh.hnet.watch.bridge.icon"

        /** The large icon's hash in a notification from the phone (the bridge's `PhoneNotifications`). */
        private const val EXTRA_AVATAR_HASH = "sh.hnet.watch.bridge.avatar"
        private const val PERMISSION_SUBSTITUTE_APP_NAME = "android.permission.SUBSTITUTE_NOTIFICATION_APP_NAME"

        fun listenerComponent(context: Context) = ComponentName(context, LauncherNotificationListener::class.java)
    }
}

/** The launcher's notification listener: hands everything to [Notifications]. */
class LauncherNotificationListener : NotificationListenerService() {
    private val notifications get() = (application as LauncherApplication).notifications

    private val playback get() = (application as LauncherApplication).playback

    override fun onListenerConnected() {
        notifications.onConnected(this)
        // Media sessions are shown to an app only while its listener is connected
        playback.onListenerConnected(ComponentName(this, LauncherNotificationListener::class.java))
    }

    override fun onListenerDisconnected() {
        notifications.onDisconnected(this)
        playback.onListenerDisconnected()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) = notifications.onPosted(sbn)
    override fun onNotificationRemoved(sbn: StatusBarNotification) = notifications.onRemoved(sbn)
    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = notifications.onChanged()
}
