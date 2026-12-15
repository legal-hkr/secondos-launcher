package sh.hnet.watch.launcher.quick

import android.util.Log

private const val TAG = "SystemApi"

/**
 * Calls a system API (not in the public SDK) by reflection. The launcher is signed with the platform key, which
 * exempts it from the hidden API restrictions, and holds the permissions these calls need. A failure is logged and
 * reported as false: a quick setting that can't switch stays as it is.
 */
internal fun callSystemApi(target: Any, name: String, types: Array<Class<*>>, vararg args: Any?): Any? =
    try {
        target.javaClass.getMethod(name, *types).invoke(target, *args)
    } catch (e: Exception) {
        Log.e(TAG, "System API failed: ${target.javaClass.simpleName}.$name", e)
        null
    }

internal val BOOLEAN: Class<*> = Boolean::class.javaPrimitiveType!!
internal val INT: Class<*> = Int::class.javaPrimitiveType!!
