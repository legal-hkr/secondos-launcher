package sh.hnet.watch.launcher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import sh.hnet.watch.launcher.device.DeviceProfile
import sh.hnet.watch.launcher.face.FacesProvider
import sh.hnet.watch.launcher.settings.optionsUri

/** An app in the list (SPEC §3.5). */
data class AppEntry(val component: ComponentName, val label: String, val user: UserHandle)

/**
 * The apps with an icon to show, without the manufacturer's apps named in the watch profile and without the
 * launcher itself, sorted A–Z in the current language. Kept current by LauncherApps' callbacks.
 */
class AppRepository(private val context: Context, private val profile: DeviceProfile) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    /**
     * Counts the readings of the list: an app updated in place – another icon under the same name – leaves the list
     * equal, and what is made from the apps (their pictures for the phone) is made again by this.
     */
    val reading: Int get() = _readings.value
    private val _readings = MutableStateFlow(0)

    /** [reading], to follow. */
    val readings: StateFlow<Int> = _readings.asStateFlow()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
        override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
    }

    fun start() {
        launcherApps.registerCallback(callback, Handler(Looper.getMainLooper()))
        reload()
    }

    /** Sorts again in the new language (Ł after L in Polish). */
    fun reload() {
        val collator = Collator.getInstance(Locale.getDefault())
        _apps.value = launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.applicationInfo.packageName != context.packageName && !profile.isHiddenApp(it.applicationInfo.packageName) }
            .map { AppEntry(it.componentName, it.label.toString(), it.user) }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
        _readings.update { it + 1 }
        // The buttons' choices are these apps: the phone's list follows (the options' provider)
        context.contentResolver.notifyChange(optionsUri, null)
        // A face may have come or gone with a package
        context.contentResolver.notifyChange(FacesProvider.URI, null)
    }

    fun icon(app: AppEntry): Drawable? = activityInfo(app)?.getIcon(context.resources.displayMetrics.densityDpi)

    /** An app's icon by its package (notifications), or null when it isn't there. */
    fun packageIcon(packageName: String): Drawable? = try {
        context.packageManager.getApplicationIcon(packageName)
    } catch (e: Exception) {
        null
    }

    /** Opens the app; false when it can't be opened (removed meanwhile, disabled). */
    fun open(app: AppEntry, options: Bundle?): Boolean = try {
        launcherApps.startMainActivity(app.component, app.user, null, options)
        true
    } catch (e: Exception) {
        false
    }

    private fun activityInfo(app: AppEntry): LauncherActivityInfo? =
        launcherApps.getActivityList(app.component.packageName, app.user).firstOrNull { it.componentName == app.component }
}
