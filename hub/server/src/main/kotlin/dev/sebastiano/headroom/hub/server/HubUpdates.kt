package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * What a hub needs to update itself. Only a hub that the launcher runs has it.
 *
 * @property tellLauncher says that a downloaded release is in the folder.
 */
internal class Updater(val source: ReleaseSource, val tellLauncher: () -> Unit)

/**
 * How things stand with the hub's own version.
 *
 * @property newer the newest release, when it is newer than this hub.
 * @property lookedAt when the hub last read which release is the newest.
 * @property couldNotLook whether it has tried again since then, without an answer.
 */
internal data class UpdateStatus(
    val step: HubUpdateState = HubUpdateState.Idle,
    val newer: HubVersion? = null,
    val message: String? = null,
    val lookedAt: Instant? = null,
    val couldNotLook: Boolean = false,
) {
    val forApps: HubUpdate
        get() = HubUpdate(step, newer?.name, message)
}

/**
 * Finds newer releases of the hub, and downloads one when the user wants it. The launcher then
 * checks and installs it. Nothing is installed without the user.
 */
internal class HubUpdates(
    val current: HubVersion,
    launcherFolder: Path,
    private val updater: Updater?,
    private val clock: Clock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val folder = OfferedFolder(launcherFolder)
    private val now = MutableStateFlow(UpdateStatus())
    private val scope = CoroutineScope(SupervisorJob() + io)

    val status: StateFlow<UpdateStatus> = now.asStateFlow()

    val canUpdate: Boolean = updater != null

    /** Starts to look for a new release, once a day. */
    fun start() {
        if (updater == null) return
        readLastUpdate()
        scope.launch {
            // The hub has more important work when it starts.
            delay(FIRST_LOOK)
            while (true) {
                val last = now.value.lookedAt
                if (last == null || clock.now() - last >= PERIOD) look()
                // Asks the clock often, because a computer that sleeps does not count that time.
                delay(PAUSE)
            }
        }
    }

    /** Reads which release is the newest. */
    suspend fun look() {
        if (updater == null) return
        try {
            withTimeoutOrNull(LOOK_LIMIT) { findNewer(updater.source) }
                ?: throw IOException("There was no answer in $LOOK_LIMIT.")
        } catch (error: IOException) {
            log.warn("The hub cannot look for a new version: ${error.message}")
            now.update { it.copy(couldNotLook = true) }
        }
    }

    /** @return false when an update already runs, or when this hub cannot update itself. */
    fun begin(): Boolean {
        if (updater == null) return false
        val before = now.getAndUpdate {
            if (it.step.isInProgress) it
            else it.copy(step = HubUpdateState.Downloading, message = null)
        }
        if (before.step.isInProgress) return false
        scope.launch { download(updater) }
        return true
    }

    /** The launcher does not install the release, and this version continues. */
    fun refused(reason: String) {
        folder.clear()
        fail("The hub did not accept the new version. $reason")
    }

    /** The launcher ends this version, and starts the new one. */
    fun restarting() = now.update { it.copy(step = HubUpdateState.Restarting) }

    suspend fun stop() = scope.coroutineContext.job.cancelAndJoin()

    private suspend fun download(updater: Updater) {
        try {
            val isDone =
                withTimeoutOrNull(DOWNLOAD_LIMIT) {
                    val release = findNewer(updater.source).release
                    if (release != null) {
                        runInterruptible { folder.download(release, updater.source) }
                    }
                    release != null
                }
            when (isDone) {
                null -> throw IOException("It took longer than $DOWNLOAD_LIMIT.")
                false -> now.update { it.copy(step = HubUpdateState.Idle) }
                true -> {
                    // First, because the launcher can answer at once.
                    now.update { it.copy(step = HubUpdateState.Waiting) }
                    updater.tellLauncher()
                }
            }
        } catch (error: UpdateProblem) {
            fail(error.message.orEmpty())
        } catch (error: IOException) {
            log.warn("The download of the new version failed: ${error.message}")
            fail("The hub could not download the new version. Check its internet connection.")
        }
    }

    private suspend fun findNewer(source: ReleaseSource): Found {
        val newest =
            runInterruptible(io) {
                OfferedRelease.read(source.readSmall(OfferedFolder.RELEASE))
            }
        val release = newest.takeIf { it.version.build > current.build }
        now.update {
            val isOther = it.step == HubUpdateState.Failed && it.newer != release?.version
            it.copy(
                step = if (isOther) HubUpdateState.Idle else it.step,
                message = if (isOther) null else it.message,
                newer = release?.version,
                lookedAt = clock.now(),
                couldNotLook = false,
            )
        }
        return Found(release)
    }

    private class Found(val release: OfferedRelease?)

    /** The release is still there when the launcher has gone back to this version. */
    private fun readLastUpdate() {
        try {
            val tried = folder.leftover()?.version
            if (tried != null && tried.build > current.build) {
                now.update { it.copy(newer = tried) }
                fail(
                    "Version ${tried.name} did not work here, so the hub still uses " +
                        "${current.name}. The hub's log says more.",
                )
            }
            folder.clear()
        } catch (error: IOException) {
            log.warn("The hub cannot read or delete its last download: ${error.message}")
        }
    }

    private fun fail(message: String) {
        log.warn(message)
        now.update { it.copy(step = HubUpdateState.Failed, message = message) }
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger("dev.sebastiano.headroom.hub")
        val FIRST_LOOK = 1.minutes
        val PAUSE = 1.hours
        val PERIOD = 1.days
        val LOOK_LIMIT = 1.minutes
        val DOWNLOAD_LIMIT = 30.minutes
    }
}
