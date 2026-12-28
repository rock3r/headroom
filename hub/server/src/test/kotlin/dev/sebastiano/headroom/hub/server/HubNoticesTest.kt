package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

class HubNoticesTest {
    @TempDir lateinit var folder: Path

    private var now = START
    private val clock =
        object : Clock {
            override fun now(): Instant = this@HubNoticesTest.now
        }

    @Test
    fun `an app gets what it has not seen and hears when some are gone`() = runTest {
        val database = HubDatabase.open(folder)
        try {
            val notices = HubNotices(database.noticeDao(), clock)
            assertEquals(0, notices.last.first())
            assertFalse(notices.after(0).isIncomplete)
            repeat(2) { notices.add(notice()) }
            assertEquals(listOf(2L), notices.after(1).notices.map { it.number })
            assertTrue(notices.after(2).notices.isEmpty())

            now += 31.days
            notices.add(notice())
            assertEquals(3, notices.last.first())
            assertTrue(notices.after(1).isIncomplete)
            assertFalse(notices.after(2).isIncomplete)
            assertEquals(listOf(3L), notices.after(0).notices.map { it.number })
        } finally {
            database.close()
        }
    }

    private fun notice() =
        NoticeEntity(
            at = now.toEpochMilliseconds(),
            kind = LiveNoticeKind.ResetUsed,
            accountId = ACCOUNT,
            provider = "codex",
            accountName = "Work",
            poolId = POOL,
            poolLabel = "Reset",
            expiresAt = now.toEpochMilliseconds(),
        )
}
