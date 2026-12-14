package sh.hnet.watch.launcher.face

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.service.wallpaper.WallpaperService

/** Category of the live wallpapers that are watch faces (Wear OS's, kept by androidx.wear.watchface). */
private const val CATEGORY_WATCH_FACE = "com.google.android.wearable.watchface.category.WATCH_FACE"

/** The installed watch faces. */
fun installedWatchFaces(context: Context): List<ComponentName> {
    val intent = Intent(WallpaperService.SERVICE_INTERFACE).addCategory(CATEGORY_WATCH_FACE)
    val services: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        // Android 11 (SecondOS on the Summit 3) has only the int-flags form
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentServices(intent, 0)
    }
    return services.map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
}

/** The live wallpaper set now, or null for a static one. */
fun currentWallpaper(context: Context): ComponentName? =
    WallpaperManager.getInstance(context).wallpaperInfo?.component

/**
 * Sets a live wallpaper. WallpaperManager.setWallpaperComponent is a system API (not in the public SDK);
 * the launcher is signed with the platform key, which exempts it from the hidden API restrictions, and holds
 * SET_WALLPAPER_COMPONENT as a privileged app.
 */
fun setWallpaper(context: Context, component: ComponentName) {
    WallpaperManager::class.java
        .getMethod("setWallpaperComponent", ComponentName::class.java)
        .invoke(WallpaperManager.getInstance(context), component)
}
