package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.ForgetfulMoveStore
import dev.sebastiano.headroom.hub.accounts.GatedAccounts
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.HubOrOwnAccounts
import dev.sebastiano.headroom.hub.accounts.HubOrOwnEvents
import dev.sebastiano.headroom.hub.accounts.HubOrOwnResets
import dev.sebastiano.headroom.hub.accounts.MoveKeeper
import dev.sebastiano.headroom.hub.accounts.MovePhase
import dev.sebastiano.headroom.hub.accounts.SavedMove
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubResetAnswer
import dev.sebastiano.headroom.hub.client.HubResetRequest
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveResetStatus
import dev.sebastiano.headroom.hub.protocol.LiveResets
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetEvent
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetEventLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What an app shows and does with a hub, and without one. */
@OptIn(ExperimentalCoroutinesApi::class)
class HubOrOwnTest {
    private val now = Instant.parse("2026-12-27T12:00:00Z")
    private val hub = FakeHub()
    private val own = MemoryAccountsRepository()
    private val ownResets = CountingResetProvider { now }
    private val follows = MutableStateFlow(true)
    private val theirs = Account("theirs", Provider.Grok, "alex@example.com")

    @Test
    fun `accounts that are being removed do not show`() = runTest {
        own.add(Account("mine", Provider.Claude, "me@example.com"))
        own.add(Account("gone", Provider.Grok, "me@example.com"))
        val store = ForgetfulMoveStore()
        store.save(SavedMove(MovePhase.Cleanup, "id", "hub", removing = listOf("gone")))
        val moves = MoveKeeper(store)
        val hubAccounts = HubAccounts(link().live, backgroundScope)
        val accounts =
            HubOrOwnAccounts(GatedAccounts(own, moves), hubAccounts, backgroundScope, moves)
        assertEquals(listOf("mine"), accounts.ids())
        settle()
        assertEquals(listOf("mine"), accounts.ids())
        assertEquals(listOf("mine"), accounts.current().map { it.account.id })
    }

    @Test
    fun `the accounts of the hub take the place of the own ones`() = runTest {
        own.add(Account("mine", Provider.Claude, "me@example.com"))
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        settle()
        assertEquals(listOf("mine"), accounts.ids())

        connect(link)
        assertEquals(emptyList(), accounts.ids())
        show(pool(1, "first"))
        assertEquals(listOf("theirs"), accounts.ids())
        assertEquals(listOf("theirs"), accounts.current().map { it.account.id })
        accounts.renameAccount("theirs", "Work")
        accounts.refresh("theirs")
        accounts.removeAccount("theirs")
        assertEquals(
            listOf(
                HubRequest.Rename("theirs", "Work"),
                HubRequest.Refresh("theirs"),
                HubRequest.Remove("theirs"),
            ),
            hub.requests,
        )
        assertEquals(emptyList(), own.refreshes)

        link.controller.leave()
        settle()
        assertEquals(listOf("mine"), accounts.ids())
        accounts.refresh("mine")
        assertEquals(listOf<String?>("mine"), own.refreshes)
    }

    @Test
    fun `an app that nobody looks at reads the hub once and asks it to sync nothing`() = runTest {
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        connect(link)
        show(pool(1, "first"))
        follows.value = false
        settle()

        show(pool(3, "second"))
        assertEquals(1, accounts.resetsLeft())
        accounts.refresh()
        settle()
        assertEquals(3, accounts.resetsLeft())
        assertEquals(emptyList(), hub.requests)
    }

    @Test
    fun `a refresh lasts until the hub has synced`() = runTest {
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        connect(link)
        show(pool(1, "first"))

        val refresh = launch { accounts.refresh() }
        settle()
        assertEquals(listOf<HubRequest>(HubRequest.Refresh(null)), hub.requests)
        assertTrue(refresh.isActive, "The hub has only said that it will sync")
        show(pool(1, "first"), isRefreshing = true)
        assertTrue(refresh.isActive, "The hub still syncs")
        show(pool(1, "first"))
        assertFalse(refresh.isActive)
    }

    @Test
    fun `a refresh ends when the hub goes away during the sync`() = runTest {
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        connect(link)
        show(pool(1, "first"))
        val refresh = launch { accounts.refresh() }
        settle()
        show(pool(1, "first"), isRefreshing = true)
        assertTrue(refresh.isActive)

        hub.goAway()
        settle()
        settle()
        assertEquals(false, link.live.view.value?.isLive)
        assertFalse(refresh.isActive)
    }

    @Test
    fun `a refresh ends when the hub never says that it syncs`() = runTest {
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        connect(link)
        show(pool(1, "first"))

        val refresh = launch { accounts.refresh() }
        settle()
        assertTrue(refresh.isActive)
        advanceTimeBy(10.seconds)
        assertFalse(refresh.isActive)
    }

    @Test
    fun `a refresh asks for a sync while the app looks for the hub again`() = runTest {
        val link = link()
        val accounts =
            HubOrOwnAccounts(own, HubAccounts(link.live, backgroundScope), backgroundScope)
        connect(link)
        show(pool(1, "first"))
        hub.goAway()
        settle()
        settle()
        assertEquals(false, link.live.view.value?.isLive)

        hub.isAway = false
        backgroundScope.launch { accounts.refresh() }
        runCurrent()
        assertEquals(listOf<HubRequest>(HubRequest.Refresh(null)), hub.requests)
    }

    @Test
    fun `a sheet uses a reset only with the numbers that it shows`() = runTest {
        val link = link()
        val accounts = HubAccounts(link.live, backgroundScope)
        val resets = HubOrOwnResets(ownResets, accounts)
        connect(link)
        show(pool(2, "first"))
        hub.onReset = {
            val key = (it as HubResetRequest.Use).key
            HubAnswer.Ok(
                HubResetAnswer.Attempt(
                    LiveAttempt(key, "pool", "Resets", LiveAttemptState.Used, at = 1_000),
                ),
            )
        }
        val shown = assertNotNull(resets.availability(theirs))
        val sheet = resets.forSheet(theirs, shown)
        show(pool(1, "second"))

        // It opens with the numbers from before, because the app has not drawn the new ones yet.
        val late = resets.forSheet(theirs, shown)
        assertIs<RedeemOutcome.Failed>(late.redeem(theirs, "pool", ResetAttemptKey("late")))
        assertEquals(emptyList(), hub.resetRequests)

        // Nobody saw any numbers for this one.
        assertIs<RedeemOutcome.Failed>(resets.redeem(theirs, "pool", ResetAttemptKey("blind")))
        assertEquals(emptyList(), hub.resetRequests)

        assertIs<RedeemOutcome.Success>(sheet.redeem(theirs, "pool", ResetAttemptKey("k")))
        val use = assertIs<HubResetRequest.Use>(hub.resetRequests.single())
        assertEquals("first", use.content.ticket)
        assertEquals(0, ownResets.redeems)
    }

    @Test
    fun `without a hub the resets are those of the own accounts`() = runTest {
        val link = link()
        val resets = HubOrOwnResets(ownResets, HubAccounts(link.live, backgroundScope))
        val mine = Account("mine", Provider.Grok, "me@example.com")
        val shown = resets.availability(mine) ?: ResetAvailability(emptyList())
        resets.forSheet(mine, shown).redeem(mine, "pool", ResetAttemptKey("k"))
        assertEquals(1, ownResets.redeems)
        assertEquals(emptyList(), hub.resetRequests)
    }

    @Test
    fun `the history of the own resets waits while there is a hub`() = runTest {
        val link = link()
        val log =
            RecordingLog(
                ResetEvent("mine", Provider.Grok, "pool", "Resets", ResetEventKind.Expired, now),
            )
        val events = HubOrOwnEvents(log, HubAccounts(link.live, backgroundScope))
        assertEquals(1, events.events(now).first().size)
        events.redeemed(theirs, "pool", ResetAttemptKey("a"))

        connect(link)
        assertEquals(emptyList(), events.events(now).first())
        events.redeemed(theirs, "pool", ResetAttemptKey("b"))
        assertEquals(listOf("a"), log.keys)
    }

    private class RecordingLog(private val event: ResetEvent) : ResetEventLog {
        val keys = mutableListOf<String>()

        override fun events(since: Instant): Flow<List<ResetEvent>> = flowOf(listOf(event))

        override suspend fun redeemed(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
            attemptedAt: Instant?,
        ) {
            keys += attemptKey.value
        }
    }

    private fun HubOrOwnAccounts.ids() = accounts.value.map { it.account.id }

    private fun HubOrOwnAccounts.resetsLeft() =
        accounts.value.single().snapshot?.resets?.pools?.single()?.available

    private fun TestScope.link() =
        HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), backgroundScope, follows)

    private fun TestScope.connect(link: HubLink) {
        link.controller.open(pairingLinkToHub.text)
        link.controller.confirm("Studio")
        settle()
        link.controller.enter("123456")
        settle()
    }

    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    private var number = 0L

    private suspend fun TestScope.show(pool: LiveResetPool, isRefreshing: Boolean = false) {
        val account =
            LiveAccount(
                id = "theirs",
                provider = "grok",
                providerName = "Grok",
                label = "alex@example.com",
                quota = LiveQuota(fetchedAt = 1, resets = LiveResets(listOf(pool))),
                isRefreshing = isRefreshing,
                can = setOf(LiveCapability.USE_RESET),
            )
        val settings = LiveSettings(syncMinutes = 15, keepLongHistory = true)
        hub.states.emit(HubAnswer.Ok(LiveState(++number, listOf(account), settings)))
        settle()
    }

    private fun pool(available: Int, ticket: String) =
        LiveResetPool(
            "pool",
            "Resets",
            available,
            status = LiveResetStatus.Ready,
            ticket = ticket,
        )
}
