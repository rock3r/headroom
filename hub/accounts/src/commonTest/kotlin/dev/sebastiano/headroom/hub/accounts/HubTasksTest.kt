package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import kotlin.test.Test
import kotlin.test.assertEquals

class HubTasksTest {
    private val known = LiveAccount("known", "claude", "Claude", "alex@example.com")
    private val moved = known.copy(id = "moved", can = setOf(LiveCapability.CONFIRM_RESETS))
    private val new = known.copy(id = "new", provider = "tomorrow", providerName = "Tomorrow AI")

    private fun view(vararg accounts: LiveAccount, isLive: Boolean = true) =
        HubView(LiveState(1, accounts.toList(), LiveSettings(60, false)), isLive)

    @Test
    fun `only the moved accounts wait for the user`() {
        val tasks = view(known, moved).tasks()
        assertEquals(listOf("moved"), tasks.toCheck.map { it.account.id })
        assertEquals(emptyList(), tasks.unknown)
    }

    @Test
    fun `an account of an unknown provider is only in its own list`() {
        val tasks = view(known, new.copy(can = moved.can)).tasks()
        assertEquals(emptyList(), tasks.toCheck)
        assertEquals(listOf("Tomorrow AI"), tasks.unknown.map { it.providerName })
    }

    @Test
    fun `a hub that never sent anything needs nothing`() {
        assertEquals(HubTasks(), HubView(null, isLive = false).tasks())
    }
}
