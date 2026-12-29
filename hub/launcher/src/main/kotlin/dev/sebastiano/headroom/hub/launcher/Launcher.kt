package dev.sebastiano.headroom.hub.launcher

import java.nio.file.Path

/**
 * Runs the hub's server, and replaces it with a newer one.
 *
 * @param bundled has the release that came with the image or package.
 * @param offered is where the running server puts a release that it has downloaded.
 * @param log takes lines for a person.
 */
internal class Launcher(
    private val releases: Releases,
    private val updates: Updates,
    private val servers: Servers,
    private val bundled: Path,
    private val offered: Path,
    private val log: (String) -> Unit,
) {
    /**
     * Returns when the server ends by itself. The host then decides whether to start again.
     *
     * @return the server's exit code.
     * @throws LauncherException if no server can start.
     */
    fun run(): Int {
        var journal = updates.recover()
        var running: RunningServer? = null
        if (journal == null) {
            journal = updates.installFirst(takeFirst())
        } else {
            running = takeBundled(journal)?.let(::install)
        }
        while (true) {
            val server = running ?: startCurrent()
            when (val news = server.awaitNews()) {
                is ServerNews.Ended -> return news.exitCode
                ServerNews.UpdateReady -> running = update(server)
            }
        }
    }

    private fun takeFirst(): Installed =
        try {
            releases.take(bundled, acceptedBuild = 0)
        } catch (error: ReleaseRefusedException) {
            throw LauncherException("The hub's own server cannot be used: ${error.message}", error)
        }

    /** A newer image or package brings a newer server. One that has failed is not tried again. */
    private fun takeBundled(journal: Journal): Installed? =
        try {
            releases.take(bundled, journal.current.build, journal.failedBuild)
        } catch (_: NotNewerException) {
            // The usual case: the hub has updated itself since then.
            null
        } catch (error: ReleaseRefusedException) {
            log("The server of this image or package is not installed: ${error.message}")
            null
        }

    /** @return the server that now runs, or null when the current one must start. */
    private fun update(server: RunningServer): RunningServer? {
        val target =
            try {
                releases.take(offered, current().build)
            } catch (error: ReleaseRefusedException) {
                log("The update was refused: ${error.message}")
                server.refuseUpdate(error.message.orEmpty())
                return server
            }
        server.finish()
        return install(target)
    }

    private fun install(target: Installed): RunningServer? {
        val before = current()
        log("Installing version ${target.version}.")
        val server =
            try {
                updates.install(target)
            } catch (error: ReleaseRefusedException) {
                log("The update did not begin: ${error.message}")
                return null
            }
        if (server == null) {
            log("Version ${target.version} did not work. Version ${before.version} starts again.")
        } else {
            log("Version ${target.version} is installed.")
        }
        return server
    }

    private fun startCurrent(): RunningServer {
        val current = current()
        releases.keepOnly(current)
        return try {
            servers.start(current, trial = false)
        } catch (error: ReleaseRefusedException) {
            throw LauncherException(
                "Version ${current.version} cannot start, and an older one must not use its " +
                    "data: ${error.message}",
                error,
            )
        }
    }

    private fun current(): Installed = checkNotNull(updates.recover()).current
}
