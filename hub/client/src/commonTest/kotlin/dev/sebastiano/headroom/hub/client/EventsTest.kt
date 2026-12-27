package dev.sebastiano.headroom.hub.client

import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class EventsTest {
    @Test
    fun `comments are skipped and an event that is cut off does not count`() = runTest {
        val lines =
            listOf(": ", "", "data: one", "", "id: 7", "data:two", "data: lines", "", "", ": ", "")
        val text = lines.joinToString("\n", postfix = "\ndata: cut off")
        assertEquals(listOf("one", "two\nlines"), ByteReadChannel(text).events().toList())
    }
}
