package dev.sebastiano.headroom.data.prefs

import dev.sebastiano.headroom.data.db.TestDirectory
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetAttemptState.Closed
import dev.sebastiano.headroom.model.ResetAttemptState.Used
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import okio.FileSystem
import okio.IOException

class FileResetAttemptStoreTest {
    private val folder = TestDirectory()

    @AfterTest
    fun tearDown() {
        folder.close()
    }

    private val at = Instant.parse("2026-10-10T12:00:00Z")

    @Test
    fun `reset attempts survive a new store on the same file`() {
        val file = folder.path / "attempts.json"
        val attempts =
            listOf(
                ResetAttempt("a", "pool", "key-1", at, ResetTarget("credit", at + 1.days, 2)),
                ResetAttempt("b", "pool", "key-2", at, ResetTarget("t", null), Used, true),
                ResetAttempt("c", "pool", "key-3", at, target = null, Closed),
            )

        assertTrue(FileResetAttemptStore(file).save(attempts))

        assertEquals(attempts, FileResetAttemptStore(file).load())
    }

    @Test
    fun `an attempt of an older version is open and has no target`() {
        val file = folder.path / "attempts.json"
        FileSystem.SYSTEM.write(file) {
            writeUtf8("""[{"accountId":"a","poolId":"p","key":"k","atEpochMs":1791633600000}]""")
        }

        assertEquals(
            listOf(ResetAttempt("a", "p", "k", at, target = null)),
            FileResetAttemptStore(file).load(),
        )
    }

    @Test
    fun `an attempt in a state of a newer version may have used its reset`() {
        val text =
            """[{"accountId":"a","poolId":"p","key":"k","atEpochMs":0,"state":"Lost","more":1}]"""

        assertEquals(ResetAttemptState.Open, ResetAttemptsCodec.decode(text).single().state)
    }

    @Test
    fun `a missing or unreadable file reads as empty`() {
        val file = folder.path / "broken.json"
        assertEquals(emptyList(), FileResetAttemptStore(file).load())

        FileSystem.SYSTEM.write(file) { writeUtf8("not json") }

        assertEquals(emptyList(), FileResetAttemptStore(file).load())
    }

    @Test
    fun `a file that cannot be written says so`() {
        val notAFolder = folder.path / "file"
        FileSystem.SYSTEM.write(notAFolder) { writeUtf8("") }

        assertFalse(FileResetAttemptStore(notAFolder / "attempts.json").save(emptyList()))
    }

    @Test
    fun `whoever needs all attempts hears that some cannot be read`() {
        val file = folder.path / "attempts.json"
        val store = FileResetAttemptStore(file)
        store.checkReadable()
        store.save(listOf(ResetAttempt("a", "pool", "key", at, target = null)))
        store.checkReadable()

        FileSystem.SYSTEM.write(file) { writeUtf8("not json") }
        assertFailsWith<IOException> { store.checkReadable() }
    }
}
