package sh.hnet.watch.launcher.cards

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.MainThread
import androidx.wear.tiles.TileService
import kotlinx.coroutines.CoroutineScope
import sh.hnet.watch.launcher.device.DeviceProfile

/**
 * The tiles that apps offer, Wear's own (`androidx.wear.tiles`): a service in the app, which whoever shows tiles – on
 * SecondOS the launcher – binds and asks. Any app's, not only SecondOS's own (as the sources of the faces' data, D149).
 * Main thread only.
 */
class WearTiles(private val context: Context, private val scope: CoroutineScope, private val profile: DeviceProfile) {
    private val tiles = HashMap<ComponentName, WearTile>()

    /** Every tile on the watch that this app may ask for, under its name. Not of the apps the watch's profile hides. */
    fun offered(): List<CardInfo> {
        val intent = Intent(TileService.ACTION_BIND_TILE_PROVIDER)
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            // Android 11 (SecondOS on the Summit 3) has only the int-flags form
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentServices(intent, 0)
        }
        return found.mapNotNull { one ->
            val service = one.serviceInfo
            val askable = service.exported && (service.permission == null || context.checkSelfPermission(service.permission) == PackageManager.PERMISSION_GRANTED)
            if (!askable || profile.isHiddenApp(service.packageName)) return@mapNotNull null
            val name = one.loadLabel(context.packageManager).toString()
            val app = service.applicationInfo.loadLabel(context.packageManager).toString()
            CardInfo(Card.Tile(ComponentName(service.packageName, service.name)), name, app.takeIf { it != name }, service)
        }
    }

    /** The tile of [component]: one for as long as the launcher runs, so a card comes back as it was last seen. */
    @MainThread
    fun of(component: ComponentName): WearTile = tiles.getOrPut(component) { WearTile(context, component, scope) }

    /** What isn't true any more is no longer there to be seen: for a home that comes back after a sleep. */
    @MainThread
    fun dropStale() = tiles.values.forEach(WearTile::dropStale)

    /** The app of [component] says its tile has something new: heard only by a tile that is looked at – any other is asked anyway once it is. */
    @MainThread
    fun changed(component: ComponentName) {
        tiles[component]?.changed()
    }
}
