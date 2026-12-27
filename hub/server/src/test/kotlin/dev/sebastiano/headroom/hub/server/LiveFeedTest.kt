package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import java.nio.file.Path
import java.time.Instant
import java.time.InstantSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class LiveFeedTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `a stream without changes shows that the hub is there and ends with the last state`() =
        runTest {
            val settings = LiveSettings(syncMinutes = 15, keepLongHistory = true)
            val states = MutableStateFlow<LiveState?>(LiveState(1, emptyList(), settings))
            val sent = mutableListOf<String>()
            val stream = launch { eventText(states).collect(sent::add) }
            runCurrent()
            assertTrue(sent.single().startsWith("data: {\"number\":1,"))
            assertTrue(sent.single().endsWith("}\n\n"))
            advanceTimeBy(41.seconds)
            assertEquals(listOf(": \n\n", ": \n\n"), sent.drop(1))
            states.value = null
            runCurrent()
            assertTrue(stream.isCompleted)
        }

    @Test
    fun `the first number is higher after each start and after an old backup`() = runTest {
        val database = HubDatabase.open(folder)
        try {
            val numbers =
                listOf(1000L, 1000L, 10L, 5000L).map {
                    firstStateNumber(database.hubDao(), clockAt(it))
                }
            assertEquals(listOf(1000L, 1001L, 1002L, 5000L).map { it * NUMBERS_PER_START }, numbers)
        } finally {
            database.close()
        }
    }

    private fun clockAt(second: Long) = InstantSource.fixed(Instant.ofEpochSecond(second))
}
