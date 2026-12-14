package sh.hnet.watch.launcher.face

import android.graphics.Color
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

/** A black wallpaper (see the manifest). */
class BlankWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = BlankEngine()

    private inner class BlankEngine : Engine() {
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            val canvas = holder.lockCanvas() ?: return
            canvas.drawColor(Color.BLACK)
            holder.unlockCanvasAndPost(canvas)
        }
    }
}
