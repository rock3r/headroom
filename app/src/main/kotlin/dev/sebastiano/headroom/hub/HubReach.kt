package dev.sebastiano.headroom.hub

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import dev.sebastiano.headroom.ui.hub.HubObstacle

/** What this device lacks to reach a hub. */
class HubReach(private val context: Context) {
    /**
     * The permission to ask for before the first contact, or null when there is none to ask for.
     */
    fun missingPermission(): String? {
        // Android 16 has no such permission, and gives access to every app.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return null
        val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
        val isGranted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return permission.takeUnless { isGranted }
    }

    /** Why a hub does not answer, when it is not the hub's fault. */
    fun obstacle(): HubObstacle? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return when {
            connectivity?.activeNetwork == null -> HubObstacle.Offline
            missingPermission() != null -> HubObstacle.NotAllowed
            else -> null
        }
    }

    /** What the user calls this device. */
    fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf(String::isNotBlank) ?: Build.MODEL
}
