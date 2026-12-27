package dev.sebastiano.headroom.hub.server

import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

public fun main() {
    val hub =
        try {
            runBlocking { Hub.start(HubConfig.from(System.getenv())) }
        } catch (error: HubStartException) {
            LoggerFactory.getLogger("dev.sebastiano.headroom.hub").error(error.message)
            exitProcess(1)
        }
    Runtime.getRuntime().addShutdownHook(Thread(hub::close))
    // The server's own threads do not keep the program alive.
    Thread.currentThread().join()
}
