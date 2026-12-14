package sh.hnet.watch.launcher

import android.app.Application
import kotlinx.coroutines.MainScope
import sh.hnet.watch.launcher.face.FaceHost

/** The launcher's process lives as long as the watch runs; the face host belongs to it, not to an activity. */
class LauncherApplication : Application() {
    val scope = MainScope()
    val faceHost by lazy { FaceHost(this, scope) }
}
