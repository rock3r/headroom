package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.CredentialCodec
import dev.sebastiano.headroom.auth.CursorCredential
import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.data.StoredHistory
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MovedAttempt
import dev.sebastiano.headroom.hub.protocol.MovedEvent
import dev.sebastiano.headroom.hub.protocol.MovedPoint
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import okio.FileSystem
import okio.Path

class MoveExportTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val signIns = StubbornTokenStore(InMemoryTokenStore())
    private val records = TestRecords(signIns)
    private val export = MoveExport(records) { now }

    @Test
    fun `an account goes with its history`() = runTest {
        signIns.add("a")
        records.history =
            StoredHistory(
                listOf(UsagePointEntity("a", "weekly", 5, 12.5, 9)),
                listOf(
                    event("Used", "Headroom", key = "key", settled = false),
                    event("Expired", null, key = null, settled = true),
                ),
            )
        val moved = export("a", Provider.Codex)
        assertEquals("oauth", moved.signIn.kind)
        assertEquals("refresh of a", moved.signIn.refreshToken)
        assertEquals("Work", moved.nickname)
        assertTrue(moved.needsCheck)
        assertEquals(listOf(MovedPoint("weekly", 5, 12.5, 9)), moved.points)
        val (used, expired) = moved.events
        assertEquals(MovedEvent.USED, used.kind)
        assertTrue(used.isFromHeadroom)
        assertEquals("key", used.attemptKey)
        assertFalse(used.isSettled)
        assertEquals(mapOf(LiveWindowKind.Weekly to 80.0), used.givenBack)
        assertEquals(MovedEvent.EXPIRED, expired.kind)
        assertFalse(expired.isFromHeadroom)
    }

    @Test
    fun `only the second sign-in of its own provider goes along`() = runTest {
        listOf("a", ZCodeCredential.idFor("a"), CursorCredential.idFor("a")).forEach {
            signIns.add(it)
        }
        assertEquals(setOf(SignInRequest.ZCODE), export("a", Provider.ZAi).links.keys)
        assertEquals(setOf(SignInRequest.CURSOR), export("a", Provider.Grok).links.keys)
        assertEquals(emptySet(), export("a", Provider.Claude).links.keys)
    }

    @Test
    fun `every reset that was used or handled counts on the hub`() = runTest {
        signIns.add("a")
        val soon = now + 1.hours
        val later = now + 5.hours
        records.attempts =
            listOf(
                ResetAttempt("a", "pool", "open", now, ResetTarget("credit", soon, 2)),
                ResetAttempt(
                    "a",
                    "pool",
                    "used",
                    now,
                    ResetTarget("credit", soon),
                    ResetAttemptState.Used,
                    isAutomatic = true,
                ),
            )
        fun key(account: String, at: Instant) = "$account/pool/${at.toEpochMilliseconds()}"
        val handled =
            listOf(
                // The attempt "used" says it already.
                key("a", soon + 1.seconds),
                key("a", later),
                key("a", now - 1.hours),
                key("b", later),
                "nonsense",
            )
        val attempts = export("a", Provider.Codex, handled).attempts
        assertEquals(listOf("open", "used", "closed"), attempts.map { it.state })
        assertEquals(2, attempts.first().availableBefore)
        assertEquals("credit", attempts.first().targetId)
        val closed = attempts.last()
        assertEquals(later.toEpochMilliseconds(), closed.expiresAt)
        assertEquals("pool", closed.poolId)
        assertTrue(closed.isAutomatic)
        assertTrue(Regex("[0-9A-Za-z-]{16,64}").matches(closed.key))
        assertEquals(MovedAttempt.CLOSED, closed.state)
    }

    @Test
    fun `an account without a sign-in or with one that is locked cannot go`() = runTest {
        assertEquals("a", assertFailsWith<CannotExport> { export("a", Provider.ZAi) }.accountId)
        signIns.add("a")
        records.locked += ZCodeCredential.idFor("a")
        assertEquals("a", assertFailsWith<CannotExport> { export("a", Provider.ZAi) }.accountId)
    }

    @Test
    fun `the hub must have all of it`() = runTest {
        signIns.add("a")
        val request = MoveRequest(listOf(export("a", Provider.Codex)))
        assertTrue(listOf(MoveReceipt("a")).areFor(request))
        assertTrue(listOf(MoveReceipt("a", hadSignIn = true)).areFor(request))
        assertFalse(emptyList<MoveReceipt>().areFor(request))
        assertFalse(listOf(MoveReceipt("b")).areFor(request))
        assertFalse(listOf(MoveReceipt("a", points = 1)).areFor(request))
        assertFalse(listOf(MoveReceipt("a"), MoveReceipt("a")).areFor(request))
    }

    @Test
    fun `a sign-in that is there and cannot be read is not a missing one`() = runTest {
        val values = MemorySecureValueStore()
        val store = SecureTokenStore(values)
        assertNull(store.loadForSure("a"))
        store.save(fakeSignIn("a", "token"), expectedRevision = null)
        assertEquals("token", store.loadForSure("a")?.accessToken)
        values.entries["credential.a"] = "damaged"
        assertFailsWith<IOException> { store.loadForSure("a") }
        values.entries["credential.a"] = CredentialCodec.encode(fakeSignIn("a", "token"))
        values.refused += listOf("credential.a", "revision.a")
        assertFailsWith<IOException> { store.loadForSure("a") }
        values.refused.clear()
        assertEquals("token", store.loadForSure("a")?.accessToken)
        // Its revision stays, and that is no sign-in.
        store.delete("a")
        assertNull(store.loadForSure("a"))
    }

    @Test
    fun `the saved move survives a restart and a damaged one is no missing one`() {
        val file = temporaryFile()
        try {
            val store = FileMoveStore(file)
            assertNull(store.load())
            val move =
                SavedMove(
                    MovePhase.Cleanup,
                    "id",
                    "hub-1",
                    listOf(MovingAccount("a", "claude", "Claude")),
                    others = listOf("b"),
                    newIds = mapOf("a" to "new"),
                    removing = listOf("a", "b"),
                    lost = listOf(LostMove("old", "hub-0", setOf("codex"))),
                )
            assertTrue(store.save(move))
            assertEquals(move, FileMoveStore(file).load())
            FileSystem.SYSTEM.write(file) { writeUtf8("""{"phase":"Newer"}""") }
            assertTrue(FileMoveStore(file).load().closesGate)
            assertTrue(store.save(null))
            assertNull(FileMoveStore(file).load())
        } finally {
            FileSystem.SYSTEM.delete(file)
        }
    }

    private fun temporaryFile(): Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "headroom-move-${kotlin.uuid.Uuid.random()}.json"

    private suspend fun export(
        id: String,
        provider: Provider,
        handled: List<String> = emptyList(),
    ) =
        export
            .of(listOf(Account(id, provider, "me@example.com", "Work")), handled)
            .accounts
            .single()

    private fun event(kind: String, source: String?, key: String?, settled: Boolean) =
        ResetEventEntity(
            accountId = "a",
            provider = "codex",
            poolId = "pool",
            poolLabel = "Resets",
            kind = kind,
            atEpochMs = 7,
            expiresAtEpochMs = 8,
            source = source,
            givenBackSession = null,
            givenBackDaily = null,
            givenBackWeekly = 80.0,
            givenBackMonthly = null,
            givenBackEstimated = false,
            attemptKey = key,
            settled = settled,
        )
}
