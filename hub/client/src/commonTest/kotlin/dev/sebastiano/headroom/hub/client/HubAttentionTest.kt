package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HubAttentionTest {
    private val connected = HubState.Connected("hub.local:8750", "1.7.0", HubHealth.Fine)
    private val nothing =
        HubMoveUi(
            step = HubMoveStep.None,
            canStart = false,
            waiting = emptyList(),
            problem = null,
            problemAccount = null,
            moved = emptyList(),
            lostProviders = emptyList(),
        )
    private val waiting =
        nothing.copy(
            canStart = true,
            waiting = listOf(WaitingAccountUi("a", "claude", "Claude", isOnHub = true)),
        )

    private fun needsUser(
        state: HubState? = connected,
        move: HubMoveUi? = nothing,
        hasResetsToCheck: Boolean = false,
    ) = hubNeedsUser(state, move, hasResetsToCheck)

    @Test
    fun `a hub that works needs nothing and no hub needs nothing either`() {
        assertFalse(needsUser())
        assertFalse(needsUser(state = null, move = null))
        assertFalse(needsUser(state = HubState.NotConnected()))
    }

    @Test
    fun `accounts that can go to the hub wait for the user`() {
        assertTrue(needsUser(move = waiting))
        assertFalse(needsUser(move = waiting.copy(canStart = false)))
    }

    @Test
    fun `a move with a problem and held resets wait for the user`() {
        assertTrue(needsUser(move = nothing.copy(problem = HubMoveProblem.CouldNotRemove)))
        assertTrue(needsUser(move = nothing.copy(lostProviders = listOf("Claude"))))
    }

    @Test
    fun `resets that nobody has checked wait for the user`() {
        assertTrue(needsUser(hasResetsToCheck = true))
    }

    @Test
    fun `only trouble that does not pass by itself waits for the user`() {
        val passing = setOf(HubHealth.Unknown, HubHealth.Fine, HubHealth.Unreachable)
        HubHealth.entries.forEach { health ->
            assertEquals(health !in passing, needsUser(connected.copy(health = health)), "$health")
        }
    }

    @Test
    fun `an old hub that updates itself needs nothing`() {
        val old = connected.copy(health = HubHealth.HubTooOld)
        val updating = HubUpdate(HubUpdateState.Downloading, "1.8.0")
        assertFalse(needsUser(old.copy(update = updating)))
        assertTrue(needsUser(old.copy(update = updating.copy(state = HubUpdateState.Failed))))
    }
}
