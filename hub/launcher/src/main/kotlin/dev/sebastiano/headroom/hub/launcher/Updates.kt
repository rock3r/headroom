package dev.sebastiano.headroom.hub.launcher

import kotlin.time.Duration.Companion.minutes

/**
 * Installs a version, and goes back to the old one when it does not work.
 *
 * The journal says at each point which data is right. The rule behind the order of all steps: the
 * copy of the database is used only while no provider, app or browser can have used the new data.
 */
internal class Updates(
    private val journal: JournalFile,
    private val data: HubData,
    private val servers: Servers,
    private val newId: () -> String,
) {
    /**
     * Completes what a power failure or a crash has stopped. Must run before any server starts.
     *
     * @return null before the first server.
     */
    fun recover(): Journal? {
        val saved = journal.read() ?: return null
        val update = saved.update ?: return saved
        return when (update.step) {
            Step.BackupReady,
            Step.TrialStarted -> rollBack(saved, update)
            Step.RolledBack,
            Step.Accepted -> saved
        }
    }

    /** The first server of a new hub. There is no version to go back to. */
    fun installFirst(version: Installed): Journal = Journal(version).also(journal::write)

    /**
     * Tries [target], with the old server already gone.
     *
     * @return the new server, open for use, or null after a rollback. The old version must then
     *   start.
     * @throws ReleaseRefusedException if the update did not begin. Nothing has changed.
     */
    fun install(target: Installed): RunningServer? {
        val before = checkNotNull(journal.read()) { "There is no version to update." }
        if (target.build <= before.current.build) refuse("The version is not newer.")
        val id = newId()
        val update = Update(id, target, data.backUp(id), Step.BackupReady)
        journal.write(Journal(before.current, update))
        data.keepOnly(id)
        journal.write(Journal(before.current, update.copy(step = Step.TrialStarted)))
        val server =
            try {
                servers.start(target, trial = true)
            } catch (_: ReleaseRefusedException) {
                null
            }
        if (server != null && server.isAccepted(target, update)) {
            server.open()
            return server
        }
        rollBack(before, update)
        return null
    }

    private fun RunningServer.isAccepted(target: Installed, update: Update): Boolean {
        var accepted = false
        try {
            if (passesTrial(TRIAL)) {
                journal.write(Journal(target, update.copy(step = Step.Accepted)))
                accepted = true
            }
        } finally {
            // Also when the journal cannot be written. No server may run while its data can still
            // be thrown away.
            if (!accepted) kill()
        }
        return accepted
    }

    private fun rollBack(saved: Journal, update: Update): Journal {
        data.restore(update.id, update.backup)
        // Before the old server starts. Otherwise a later power failure could restore the copy
        // again, after that server has used a reset.
        val done = Journal(saved.current, update.copy(step = Step.RolledBack))
        journal.write(done)
        return done
    }

    private companion object {
        val TRIAL = 2.minutes
    }
}
