package dev.sebastiano.headroom.island

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the device is doing right now, as far as the island cares. */
internal interface IslandEnvironment {
    fun isScreenOn(): Boolean

    fun isLandscape(): Boolean

    fun isDoNotDisturb(): Boolean

    fun isAppInForeground(): Boolean

    /** The device is locked, or showing the lock screen. */
    fun isKeyguardLocked(): Boolean
}

/** Counts the started activities, so the app knows whether the user can see it. */
internal class ForegroundTracker : Application.ActivityLifecycleCallbacks {
    private var started = 0

    private val visible = MutableStateFlow(false)

    /** Whether the user can see the app, for whoever has to act when that changes. */
    val isVisible: StateFlow<Boolean> = visible.asStateFlow()

    val isForeground: Boolean
        get() = visible.value

    override fun onActivityStarted(activity: Activity) {
        count(1)
    }

    override fun onActivityStopped(activity: Activity) {
        count(-1)
    }

    private fun count(change: Int) {
        started = (started + change).coerceAtLeast(0)
        visible.value = started > 0
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** The real device. */
internal class AndroidIslandEnvironment(
    private val context: Context,
    private val foreground: ForegroundTracker,
) : IslandEnvironment {
    private val power = context.getSystemService(PowerManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    override fun isScreenOn(): Boolean = power.isInteractive

    override fun isLandscape(): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Any filter but "all" is some form of Do Not Disturb: priority only, alarms only, or none.
    override fun isDoNotDisturb(): Boolean =
        when (notifications.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_ALL,
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> false
            else -> true
        }

    override fun isAppInForeground(): Boolean = foreground.isForeground

    override fun isKeyguardLocked(): Boolean = keyguard.isKeyguardLocked
}
