package dev.sebastiano.headroom.hub.launcher

import kotlin.time.Duration

/** Starts a version of the server. */
internal fun interface Servers {
    /**
     * @param trial keeps the server closed: no provider, app or browser can use it before
     *   [RunningServer.open].
     */
    fun start(version: Installed, trial: Boolean): RunningServer
}

internal interface RunningServer {
    /** Whether the server has tested itself within this time. */
    fun passesTrial(limit: Duration): Boolean

    /** Ends the trial. From now on the server may use its data for good. */
    fun open()

    /** Waits until the server has downloaded a release, or has ended. */
    fun awaitNews(): ServerNews

    /** Tells the server why its release was not installed. It continues to run. */
    fun refuseUpdate(why: String)

    /** Asks the server to finish its work and end, and waits until it is gone. */
    fun finish()

    /** Ends the server and waits until it is gone. */
    fun kill()
}

internal sealed interface ServerNews {
    data object UpdateReady : ServerNews

    data class Ended(val exitCode: Int) : ServerNews
}
