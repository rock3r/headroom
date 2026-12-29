package dev.sebastiano.headroom.hub.server

import java.io.BufferedReader
import java.io.PrintStream

/**
 * Speaks with the program that has started the hub, when that is Headroom's launcher. The design,
 * in docs/design/HUB.md, lists all lines.
 */
internal class LauncherPipe(
    private val launcher: String,
    private val input: BufferedReader,
    private val output: PrintStream,
) {
    /**
     * Call this with the folder locked. A launcher that is gone may have a successor, which can
     * have restored the database already.
     */
    fun checkPresent() {
        val parent = ProcessHandle.current().parent().orElse(null)
        if (parent?.pid()?.toString() != launcher) throw gone()
    }

    /**
     * Waits for the first line.
     *
     * @return the value to repeat after a successful trial, or null to start as usual.
     */
    fun awaitStart(): String? {
        val line = input.readLine() ?: throw gone()
        if (line == "start") return null
        if (!line.startsWith(TRIAL)) {
            throw HubStartException("The launcher sent a line that this hub does not know.")
        }
        return line.removePrefix(TRIAL)
    }

    fun tested(proof: String) = output.println("tested $proof")

    /** Waits until this version is accepted. */
    fun awaitOpen() {
        if (input.readLine() != "open") throw gone()
    }

    /** Says that a downloaded release is in the folder. */
    fun offerUpdate() = output.println("update")

    /**
     * Waits until the hub must end, because the launcher says so or is gone.
     *
     * @param onRefused gets the reason when the launcher does not install a release.
     */
    fun awaitFinish(onRefused: (String) -> Unit) {
        while (true) {
            val line = input.readLine() ?: return
            if (line == "finish") return
            if (line.startsWith(REFUSED)) onRefused(line.removePrefix(REFUSED))
        }
    }

    private fun gone() = HubStartException("The launcher has ended.")

    companion object {
        private const val TRIAL = "trial "
        private const val REFUSED = "refused "

        /** The launcher sets this to its process number for the server that it starts. */
        private const val VARIABLE = "HEADROOM_HUB_LAUNCHER"

        /**
         * Null when the hub runs without the launcher. With it, only the lines for the launcher go
         * to the standard output. Everything else that a library prints goes to the log.
         */
        fun from(environment: Map<String, String>): LauncherPipe? {
            val launcher = environment[VARIABLE] ?: return null
            val output = PrintStream(System.out, true)
            System.setOut(System.err)
            return LauncherPipe(launcher, System.`in`.bufferedReader(), output)
        }
    }
}
