package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * A server as its own process.
 *
 * The launcher writes lines to its standard input, and reads lines from its standard output. The
 * server's log goes to the standard error. When the input ends, the launcher is gone, and the
 * server must stop.
 *
 * @param proof is the random value that the server must repeat after its trial.
 */
internal class ServerProcess
private constructor(
    private val process: Process,
    private val proof: String?,
    private val patience: Duration,
) : RunningServer {
    private val input = process.outputWriter()
    private val lines = LinkedBlockingQueue<String>()

    init {
        thread(isDaemon = true, name = "server-output") {
            try {
                process.inputReader().forEachLine(lines::put)
            } catch (_: IOException) {
                // The process was ended while this thread was reading.
            }
            lines.put(END)
        }
    }

    override fun passesTrial(limit: Duration): Boolean {
        val end = TimeSource.Monotonic.markNow() + limit
        while (true) {
            val left = -end.elapsedNow()
            // The queue gives a waiting line even when no time is left.
            if (!left.isPositive()) return false
            val line = lines.poll(left.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            if (line == null || line == END) return false
            if (line.startsWith("$TESTED ")) {
                return proof != null && line == "$TESTED $proof" && process.isAlive
            }
        }
    }

    override fun open() = tell(OPEN)

    override fun awaitNews(): ServerNews {
        while (true) {
            when (lines.take()) {
                UPDATE -> return ServerNews.UpdateReady
                END -> return ServerNews.Ended(process.waitFor())
            }
        }
    }

    override fun refuseUpdate(why: String) = tell("$REFUSED ${why.replace('\n', ' ')}")

    override fun finish() {
        tell(FINISH)
        if (!process.waitFor(patience.inWholeMilliseconds, TimeUnit.MILLISECONDS)) kill()
    }

    override fun kill() {
        process.destroyForcibly().waitFor()
    }

    /** A server that is already gone is noticed where the launcher waits for it. */
    private fun tell(line: String) {
        try {
            input.write("$line\n")
            input.flush()
        } catch (_: IOException) {
            return
        }
    }

    companion object {
        const val START = "start"
        const val TRIAL = "trial"
        const val TESTED = "tested"
        const val OPEN = "open"
        const val UPDATE = "update"
        const val REFUSED = "refused"
        const val FINISH = "finish"

        /**
         * Has the launcher's process number. The server sees with it whether its launcher is gone.
         */
        const val VARIABLE = "HEADROOM_HUB_LAUNCHER"

        /** Not a line that a server can send. */
        private const val END = "\n"
        private val PATIENCE = 5.minutes

        /**
         * Runs the server in [folder]. Its file `arguments` has the arguments for Java, so a new
         * version can change them without a new launcher.
         */
        fun start(
            folder: Path,
            environment: Map<String, String>,
            proof: String?,
            patience: Duration = PATIENCE,
        ): ServerProcess {
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            val builder =
                ProcessBuilder(java, "@arguments")
                    .directory(folder.toFile())
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
            builder.environment() += environment + (VARIABLE to "${ProcessHandle.current().pid()}")
            val process =
                try {
                    builder.start()
                } catch (error: IOException) {
                    throw LauncherException("Java cannot start the server.", error)
                }
            return ServerProcess(process, proof, patience).apply {
                tell(if (proof == null) START else "$TRIAL $proof")
            }
        }
    }
}
