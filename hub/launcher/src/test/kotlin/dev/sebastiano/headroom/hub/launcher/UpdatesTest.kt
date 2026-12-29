package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class UpdatesTest {
    @TempDir lateinit var temp: Path

    private val old = Installed("1.8.0", 10, 100, "aa")
    private val new = Installed("1.9.0", 11, 110, "bb")
    private val servers = FakeServers()
    private var ids = 0

    private lateinit var folder: Path

    private val database
        get() = folder.resolve("hub.db")

    @BeforeEach fun setUp() = newHub()

    @Test
    fun `an update that works keeps the new data`() {
        val server = updates().install(new)
        assertNotNull(server)
        assertEquals("old, tried by 11, used by 11", database.readText())
        assertEquals(new, updates().recover()?.current)
        assertEquals("old, tried by 11, used by 11", database.readText())
    }

    @Test
    fun `the server opens only after the journal says accepted`() {
        servers.onOpen = { assertEquals(Step.Accepted, journal().read()?.update?.step) }
        updates().install(new)
        assertEquals(listOf("start 11", "open 11"), servers.calls)
    }

    @Test
    fun `a failed trial brings back the old data and version`() {
        servers.passes = false
        // The new server may leave these behind. SQLite would apply them to the old data.
        servers.onStart = {
            for (end in listOf("-wal", "-shm", "-journal")) beside(end).writeText("new")
        }
        assertNull(updates().install(new))
        assertEquals(listOf("start 11", "kill 11"), servers.calls)
        assertEquals("old", database.readText())
        for (end in listOf("-wal", "-shm", "-journal")) assertFalse(beside(end).exists(), end)
        val journal = assertNotNull(updates().recover())
        assertEquals(old, journal.current)
        assertEquals(11, journal.failedBuild)
    }

    @Test
    fun `a server that cannot start counts as a failed trial`() {
        servers.onStart = { refuse("The archive is damaged.") }
        assertNull(updates().install(new))
        assertEquals("old", database.readText())
        assertEquals(old, updates().recover()?.current)
    }

    @Test
    fun `the copy is never used again after a rollback`() {
        servers.passes = false
        updates().install(new)
        database.writeText("old, used by 10")
        updates().recover()
        assertEquals("old, used by 10", database.readText())
    }

    @Test
    fun `a damaged copy is never restored`() {
        servers.onStart = { copies().single().writeText("damaged") }
        servers.passes = false
        val error = assertFailsWith<LauncherException> { updates().install(new) }
        assertContains(error.message!!, "missing or damaged")
        assertEquals("old, tried by 11", database.readText())
        assertFailsWith<LauncherException> { updates().recover() }
    }

    @Test
    fun `an update does not begin while the database is not closed`() {
        beside("-journal").writeText("")
        beside("-wal").writeText("open")
        refused("has not closed") { updates().install(new) }
        beside("-wal").deleteExisting()
        database.deleteExisting()
        refused("no database") { updates().install(new) }
        assertEquals(emptyList(), servers.calls)
        assertEquals(Journal(old), updates().recover())
    }

    @Test
    fun `an older or equal version is refused`() {
        refused("not newer") { updates().install(old) }
        refused("not newer") { updates().install(new.copy(build = 9)) }
        assertEquals(emptyList(), servers.calls)
    }

    @Test
    fun `only the newest copy is kept`() {
        updates().install(new)
        updates().install(new.copy(build = 12))
        assertEquals(listOf("hub-2.db"), copies().map { it.name })
        assertEquals("old, tried by 11, used by 11", copies().single().readText())
    }

    @Test
    fun `a damaged journal stops the launcher`() {
        val good = folder.resolve("journal").readText()
        for (bad in listOf("", "x\n", good.replace(" 10 ", " ten "), good + "1\n", "x$good")) {
            folder.resolve("journal").writeText(bad)
            assertFailsWith<LauncherException>(bad) { updates().recover() }
        }
    }

    @Test
    fun `a power failure at any point leaves the right data`() {
        for (passes in listOf(true, false)) {
            for (kept in listOf(true, false)) {
                var failures = 0
                while (updateWithFailure(passes, kept, after = failures)) failures++
                // The copy, the three first entries of the journal, and more for a rollback.
                assertTrue(failures >= 4, "Only $failures points were tried")
            }
        }
    }

    @Test
    fun `a power failure during the restore does not matter either`() {
        servers.passes = false
        var failures = 0
        do {
            newHub()
            failing(1000).also { assertNull(updates(it).install(new)) }
            // As it was in the middle of the trial.
            val saved = journal().read()!!
            journal().write(saved.copy(update = saved.update!!.copy(step = Step.TrialStarted)))
            database.writeText("old, tried by 11")
            beside("-wal").writeText("new")
            val disk = failing(failures++)
            val failed = runCatching { updates(disk).recover() }.isFailure
            assertEquals(old, updates().recover()?.current)
            assertEquals("old", database.readText())
            assertFalse(beside("-wal").exists())
        } while (failed)
        assertTrue(failures > 3, "Only $failures points were tried")
    }

    /**
     * One update with a power failure instead of the change number [after].
     *
     * @param kept whether that change still reached the disk.
     * @return false when the update needed fewer changes, so nothing failed.
     */
    private fun updateWithFailure(passes: Boolean, kept: Boolean, after: Int): Boolean {
        newHub()
        servers.passes = passes
        val failed = runCatching { updates(failing(after, kept)).install(new) }.exceptionOrNull()
        if (failed != null && failed !is PowerFailure && failed.cause !is PowerFailure) throw failed
        val used = servers.calls.any { it.startsWith("open") }
        val point = "passes $passes, kept $kept, change $after"
        // The next start.
        val journal = assertNotNull(updates().recover(), point)
        if (used) assertEquals(new, journal.current, point)
        val expected =
            when {
                used -> "old, tried by 11, used by 11"
                journal.current == new -> "old, tried by 11"
                else -> "old"
            }
        assertEquals(expected, database.readText(), point)
        return failed != null
    }

    private fun newHub() {
        folder = temp.resolve("hub${temp.listDirectoryEntries().size}").createDirectory()
        folder.resolve("copies").createDirectory()
        database.writeText("old")
        servers.calls.clear()
        updates().installFirst(old)
    }

    private fun updates(disk: Disk = RealDisk) =
        Updates(
            journal(disk),
            HubData(folder, folder.resolve("copies"), disk),
            servers,
            newId = { "${++ids}" },
        )

    private fun journal(disk: Disk = RealDisk) = JournalFile(folder.resolve("journal"), disk)

    private fun beside(end: String) = folder.resolve("hub.db$end")

    private fun copies() = folder.resolve("copies").listDirectoryEntries()

    private fun failing(after: Int, kept: Boolean = false) = FailingDisk(after, kept)

    private fun refused(why: String, block: () -> Unit) {
        assertContains(assertFailsWith<ReleaseRefusedException> { block() }.message!!, why)
    }

    private inner class FakeServers : Servers {
        val calls = mutableListOf<String>()
        var passes = true
        var onStart: () -> Unit = {}
        var onOpen: () -> Unit = {}

        override fun start(version: Installed, trial: Boolean): RunningServer {
            calls += "start ${version.build}"
            assertTrue(trial)
            onStart()
            database.writeText(database.readText() + ", tried by ${version.build}")
            return object : RunningServer {
                override fun passesTrial(limit: Duration) = passes

                override fun open() {
                    calls += "open ${version.build}"
                    onOpen()
                    database.writeText(database.readText() + ", used by ${version.build}")
                }

                override fun awaitNews() = error("Not part of an update")

                override fun refuseUpdate(why: String) = error("Not part of an update")

                override fun finish() = error("Not part of an update")

                override fun kill() {
                    calls += "kill ${version.build}"
                }
            }
        }
    }
}

private class PowerFailure : IOException("Power failure")

/** Does [after] changes, then fails. With [kept], the last change is still on the disk. */
private class FailingDisk(private val after: Int, private val kept: Boolean) : Disk {
    private var done = 0

    override fun write(file: Path, content: ByteArray) = change { RealDisk.write(file, content) }

    override fun copy(from: Path, to: Path) = change { RealDisk.copy(from, to) }

    override fun delete(file: Path) = change { RealDisk.delete(file) }

    private fun change(block: () -> Unit) {
        if (done > after) throw PowerFailure()
        if (done++ < after) return block()
        if (kept) block()
        throw PowerFailure()
    }
}
