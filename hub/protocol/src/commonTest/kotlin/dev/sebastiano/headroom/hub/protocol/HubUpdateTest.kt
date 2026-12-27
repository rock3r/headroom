package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HubUpdateTest {
    @Test
    fun `only idle and failed are not in progress`() {
        val still = HubUpdateState.entries.filterNot { it.isInProgress }
        assertEquals(listOf(HubUpdateState.Idle, HubUpdateState.Failed), still)
    }

    @Test
    fun `a state from a later hub counts as in progress`() {
        val update = HubJson.decodeFromString<HubUpdate>("""{"state":"polishing"}""")
        assertEquals(HubUpdateState.Unknown, update.state)
        assertTrue(update.state.isInProgress)
    }

    @Test
    fun `an idle hub names no version and gives no message`() {
        val json = HubJson.encodeToString(HubUpdate(HubUpdateState.Idle))
        assertEquals("""{"state":"idle"}""", json)
        assertFalse("null" in json)
    }
}
