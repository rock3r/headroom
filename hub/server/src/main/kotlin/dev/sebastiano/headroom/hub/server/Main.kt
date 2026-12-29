package dev.sebastiano.headroom.hub.server

import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

public fun main() {
    val launcher = LauncherPipe.from(System.getenv())
    val updates =
        try {
            val updater = launcher?.let { Updater(releases(), it::offerUpdate) }
            val config = HubConfig.from(System.getenv())
            val hub = runBlocking {
                Hub.prepare(config, updater = updater) { launcher?.checkPresent() }
            }
            // Also after a failure below.
            Runtime.getRuntime().addShutdownHook(Thread(hub::close))
            launcher?.awaitStart()?.let { proof ->
                runBlocking { hub.test() }
                launcher.tested(proof)
                launcher.awaitOpen()
            }
            hub.open()
            hub.updates
        } catch (error: HubStartException) {
            LoggerFactory.getLogger("dev.sebastiano.headroom.hub").error(error.message)
            exitProcess(1)
        }
    if (launcher == null) {
        // The server's own threads do not keep the program alive.
        Thread.currentThread().join()
    } else {
        launcher.awaitFinish(updates::refused)
        updates.restarting()
        exitProcess(0)
    }
}

/**
 * Only the arguments in a server's archive can set another address, and a release key signs the
 * archive. The launcher checks every release anyway.
 */
private fun releases(): ReleaseSource =
    System.getProperty("headroom.hub.releases")?.let(::WebReleases) ?: WebReleases()
