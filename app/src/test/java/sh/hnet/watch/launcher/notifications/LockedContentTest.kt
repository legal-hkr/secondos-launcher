package sh.hnet.watch.launcher.notifications

import android.app.Notification
import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.watch.launcher.system.LockscreenVisibility

class LockedContentTest {
    private val defaults = LockscreenSettings(showNotifications = true, allowPrivate = false, showSilent = true)

    private fun facts(
        visibility: Int = Notification.VISIBILITY_PRIVATE,
        override: Int = LockscreenVisibility.NO_OVERRIDE,
        channel: Int = LockscreenVisibility.NO_OVERRIDE,
        importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    ) = LockscreenFacts(visibility, override, channel, importance)

    @Test
    fun appChoiceDecidesWithoutUserChoice() {
        assertEquals(LockedContent.FULL, lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC)))
        assertEquals(LockedContent.REDACTED, lockedContent(defaults, facts(Notification.VISIBILITY_PRIVATE)))
        assertEquals(LockedContent.HIDDEN, lockedContent(defaults, facts(Notification.VISIBILITY_SECRET)))
    }

    @Test
    fun privateInFullWhenAllowed() {
        val full = defaults.copy(allowPrivate = true)
        assertEquals(LockedContent.FULL, lockedContent(full, facts(Notification.VISIBILITY_PRIVATE)))
        // The user's choice and secret notifications stay as they are
        assertEquals(LockedContent.REDACTED, lockedContent(full, facts(Notification.VISIBILITY_PUBLIC, override = Notification.VISIBILITY_PRIVATE)))
        assertEquals(LockedContent.HIDDEN, lockedContent(full, facts(Notification.VISIBILITY_SECRET)))
    }

    @Test
    fun nothingWhenNotificationsAreOff() {
        val off = defaults.copy(showNotifications = false, allowPrivate = true)
        assertEquals(LockedContent.HIDDEN, lockedContent(off, facts(Notification.VISIBILITY_PUBLIC)))
    }

    @Test
    fun userChoiceWinsOverTheApp() {
        assertEquals(LockedContent.HIDDEN, lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC, override = Notification.VISIBILITY_SECRET)))
        assertEquals(LockedContent.REDACTED, lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC, override = Notification.VISIBILITY_PRIVATE)))
        // A public override doesn't reveal what the app keeps private (SystemUI checks only private and secret)
        assertEquals(LockedContent.REDACTED, lockedContent(defaults, facts(Notification.VISIBILITY_PRIVATE, override = Notification.VISIBILITY_PUBLIC)))
    }

    @Test
    fun channelCountsWhenTheRankingHasNoOverride() {
        assertEquals(LockedContent.HIDDEN, lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC, channel = Notification.VISIBILITY_SECRET)))
        assertEquals(LockedContent.REDACTED, lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC, channel = Notification.VISIBILITY_PRIVATE)))
        // The ranking's override is the newer word
        assertEquals(
            LockedContent.FULL,
            lockedContent(defaults, facts(Notification.VISIBILITY_PUBLIC, override = Notification.VISIBILITY_PUBLIC, channel = Notification.VISIBILITY_SECRET)),
        )
    }

    @Test
    fun silentOnlyWhenAllowed() {
        val silent = facts(Notification.VISIBILITY_PUBLIC, importance = NotificationManager.IMPORTANCE_LOW)
        assertEquals(LockedContent.FULL, lockedContent(defaults, silent))
        assertEquals(LockedContent.HIDDEN, lockedContent(defaults.copy(showSilent = false), silent))
        assertEquals(LockedContent.FULL, lockedContent(defaults.copy(showSilent = false), facts(Notification.VISIBILITY_PUBLIC)))
    }

    private fun item(visibility: Int, publicVersion: PublicVersion? = null) = NotificationItem(
        key = "k",
        groupKey = null,
        packageName = "p",
        appName = "App",
        time = 0L,
        title = "Anna",
        text = "Secret text",
        fullText = "Secret text in full",
        ongoing = false,
        clearable = true,
        actions = emptyList(),
        contentIntent = null,
        autoCancel = false,
        hasPicture = true,
        lockscreen = facts(visibility),
        publicVersion = publicVersion,
    )

    @Test
    fun redactedShowsThePublicVersion() {
        val shown = item(Notification.VISIBILITY_PRIVATE, PublicVersion("2 new messages", "Open to read")).forLockedWatch(defaults)!!
        assertTrue(shown.redacted)
        assertEquals("2 new messages", shown.title)
        assertEquals("Open to read", shown.text)
        assertEquals("Open to read", shown.fullText)
        assertEquals(false, shown.hasPicture)
        assertEquals("App", shown.appName)
    }

    @Test
    fun redactedWithoutPublicVersionShowsNothingOfTheContent() {
        val shown = item(Notification.VISIBILITY_PRIVATE).forLockedWatch(defaults)!!
        assertTrue(shown.redacted)
        assertEquals("", shown.title)
        assertEquals("", shown.text)
        assertEquals("", shown.fullText)
        assertTrue(shown.actions.isEmpty())
    }

    @Test
    fun fullAndHiddenItems() {
        val public = item(Notification.VISIBILITY_PUBLIC)
        assertSame(public, public.forLockedWatch(defaults))
        assertNull(item(Notification.VISIBILITY_SECRET).forLockedWatch(defaults))
    }
}
