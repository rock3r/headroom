package dev.sebastiano.headroom.hub.server

import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

public fun main() {
    val launcher = LauncherPipe.from(System.getenv())
    try {
        val hub = runBlocking {
            Hub.prepare(HubConfig.from(System.getenv())) { launcher?.checkPresent() }
        }
        // Also after a failure below.
        Runtime.getRuntime().addShutdownHook(Thread(hub::close))
        launcher?.awaitStart()?.let { proof ->
            runBlocking { hub.test() }
            launcher.tested(proof)
            launcher.awaitOpen()
        }
        hub.open()
    } catch (error: HubStartException) {
        LoggerFactory.getLogger("dev.sebastiano.headroom.hub").error(error.message)
        exitProcess(1)
    }
    if (launcher == null) {
        // The server's own threads do not keep the program alive.
        Thread.currentThread().join()
    } else {
        launcher.awaitFinish()
        exitProcess(0)
    }
}
