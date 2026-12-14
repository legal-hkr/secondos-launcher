package sh.hnet.watch.launcher.face

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.util.Log
import androidx.wear.watchface.editor.WatchFaceEditorContract

/** Category of the live wallpapers that are watch faces (Wear OS's, kept by androidx.wear.watchface). */
private const val CATEGORY_WATCH_FACE = "com.google.android.wearable.watchface.category.WATCH_FACE"

/** A face's preview images in its service's metadata (Wear OS's keys), the round one first. */
private val PREVIEW_KEYS = listOf("com.google.android.wearable.watchface.preview_circular", "com.google.android.wearable.watchface.preview")

/** Name of the launcher's own face, the same in every language (SPEC §3.3). */
const val OWN_FACE_NAME = "SecondOS"

private const val TAG = "WatchFaces"

/** An installed face, as the picker shows it. */
data class FaceInfo(
    val id: FaceId,
    val name: String,
    /** The face has its own editor (androidx WATCH_FACE_EDITOR in its package). */
    val hasEditor: Boolean,
)

/** The installed faces, the launcher's own face included. */
fun installedFaces(context: Context): List<FaceInfo> {
    val pm = context.packageManager
    val live = queryServices(context, Intent(WallpaperService.SERVICE_INTERFACE).addCategory(CATEGORY_WATCH_FACE)).map { info ->
        val component = ComponentName(info.serviceInfo.packageName, info.serviceInfo.name)
        FaceInfo(
            id = FaceId.Live(component),
            name = info.loadLabel(pm).toString(),
            hasEditor = hasEditor(context, component.packageName),
        )
    }
    return live + FaceInfo(FaceId.Own, OWN_FACE_NAME, hasEditor = false)
}

/** The face's preview image from its metadata, or null when it has none (SPEC §6: a placeholder is drawn). */
fun loadFacePreview(context: Context, face: FaceId.Live): Drawable? {
    val pm = context.packageManager
    return try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getServiceInfo(face.component, PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getServiceInfo(face.component, PackageManager.GET_META_DATA)
        }
        val res = PREVIEW_KEYS.firstNotNullOfOrNull { key -> info.metaData?.getInt(key)?.takeIf { it != 0 } } ?: return null
        pm.getResourcesForApplication(face.component.packageName).getDrawable(res, null)
    } catch (e: Exception) {
        Log.w(TAG, "No preview: ${face.component.flattenToShortString()}", e)
        null
    }
}

private fun hasEditor(context: Context, packageName: String): Boolean =
    queryActivities(context, Intent(WatchFaceEditorContract.ACTION_WATCH_FACE_EDITOR).setPackage(packageName)).isNotEmpty()

private fun queryServices(context: Context, intent: Intent): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        // Android 11 (SecondOS on the Summit 3) has only the int-flags form
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentServices(intent, 0)
    }

private fun queryActivities(context: Context, intent: Intent): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, 0)
    }

/** The live wallpaper set now, or null for a static one. */
fun currentWallpaper(context: Context): ComponentName? =
    WallpaperManager.getInstance(context).wallpaperInfo?.component

/**
 * Sets a live wallpaper. WallpaperManager.setWallpaperComponent is a system API (not in the public SDK); the
 * launcher is signed with the platform key, which exempts it from the hidden API restrictions, and holds
 * SET_WALLPAPER_COMPONENT as a privileged app.
 */
fun setWallpaper(context: Context, component: ComponentName) {
    WallpaperManager::class.java
        .getMethod("setWallpaperComponent", ComponentName::class.java)
        .invoke(WallpaperManager.getInstance(context), component)
}

/** The launcher's black wallpaper (BlankWallpaperService). */
fun blankWallpaper(context: Context) = ComponentName(context, BlankWallpaperService::class.java)
