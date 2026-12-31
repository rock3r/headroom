package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.CredentialExtras
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.auth.TokenStore
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.auth.markFor
import dev.sebastiano.headroom.data.StoredHistory
import dev.sebastiano.headroom.hub.accounts.AccountRecords
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.MovePhase
import dev.sebastiano.headroom.hub.accounts.MoveStore
import dev.sebastiano.headroom.hub.accounts.MovingAccount
import dev.sebastiano.headroom.hub.accounts.SavedMove
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubMoveAnswer
import dev.sebastiano.headroom.hub.client.HubMoveProblem
import dev.sebastiano.headroom.hub.client.HubMoveRequest
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveState
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AccountMoveTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val weekly =
        QuotaWindow(
            id = "weekly",
            label = "Weekly",
            kind = WindowKind.Weekly,
            usedPercent = 10.0,
            resetsAt = now + 3.days,
            length = 7.days,
        )
    private val hub = FakeHub()
    private val own = MemoryAccountsRepository()
    private val signIns = StubbornTokenStore()
    private val records = TestRecords(signIns)
    private val alerts = MemoryAlertPreferences()
    private val resets = CountingResetProvider { now }
    private val disk = TestMoveStore()
    private val memory: HubMemory = ForgetfulHubMemory()
    private val newIds = mutableMapOf<String, String>()

    @Test
    fun `the accounts are the hub's and the app keeps nothing of them`() = runTest {
        addAccounts()
        alerts.setEnabled("mine", weekly.id, false)
        val app = connected()
        hubSaysYes()

        app.moves.start(setOf("mine"), emptyList())
        settle()

        assertEquals(listOf("Prepare", "Commit"), hub.moveRequests.map { it.name })
        val sent = assertIs<HubMoveRequest.Prepare>(hub.moveRequests.first()).content
        assertEquals("token of mine", sent.accounts.single().signIn.accessToken)
        assertEquals(1, hub.moveRequests.map { it.id }.distinct().size)
        assertEquals(emptyList(), own.accounts.value)
        listOf("mine", "other").forEach { assertNull(signIns.load(it)) }
        assertNull(disk.saved)
        assertFalse(alerts.isEnabled("hub-mine", weekly).first())
        val ui = movesOf(app)
        assertEquals(HubMoveStep.None, ui.step)
        assertEquals(listOf("hub-mine"), ui.moved.map { it.hubId })
        assertEquals(listOf(Provider.Claude.id), ui.moved.map { it.providerId })
        assertTrue(ui.isDone && ui.fillsPage)
        assertEquals(emptyList(), ui.moving)
        assertNull(ui.problem)
        assertEquals(mapOf("mine" to "hub-mine"), newIds)
    }

    @Test
    fun `the second sign-ins go too`() = runTest {
        addAccounts()
        signIns.add(ZCodeCredential.idFor("mine"))
        val app = connected()
        hubSaysYes()
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertNull(signIns.load(ZCodeCredential.idFor("mine")))
    }

    @Test
    fun `nothing is read before the last sync of the app is over`() = runTest {
        addAccounts()
        val sync = CompletableDeferred<Unit>()
        own.refreshGate = sync
        val app = open()
        app.refresh(null)
        runCurrent()
        connect(app)
        hubSaysYes()

        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(emptyList(), hub.moveRequests)
        assertEquals(HubMoveStep.Sending, movesOf(app).step)

        signIns.replace("mine", "a newer token")
        sync.complete(Unit)
        settle()
        val sent = assertIs<HubMoveRequest.Prepare>(hub.moveRequests.first()).content
        assertEquals("a newer token", sent.accounts.single().signIn.accessToken)
    }

    @Test
    fun `a sign-in that ends after the user chose stops the move`() = runTest {
        addAccounts()
        val sync = CompletableDeferred<Unit>()
        own.refreshGate = sync
        val app = open()
        app.refresh(null)
        runCurrent()
        connect(app)
        hubSaysYes()
        app.moves.start(setOf("mine"), emptyList())
        settle()
        own.add(Account("new", Provider.Grok, "me@example.com"))
        sync.complete(Unit)
        settle()
        assertEquals(listOf("Abort"), hub.moveRequests.map { it.name })
        assertEquals(HubMoveProblem.Changed, movesOf(app).problem)
        assertEquals(listOf("mine", "other", "new"), movesOf(app).waiting.map { it.id })
        assertNull(disk.saved)
    }

    @Test
    fun `the user can cancel before the hub is asked to take over`() = runTest {
        addAccounts()
        val app = connected()
        hub.onMove = {
            if (it is HubMoveRequest.Prepare) CompletableDeferred<Nothing>().await()
            else HubAnswer.Unreachable
        }
        app.moves.start(setOf("mine"), emptyList())
        settle()
        app.moves.tryAgain()
        assertTrue(movesOf(app).canCancel)
        // Not the other one, which the user did not choose.
        assertEquals(1, movesOf(app).moving.size)

        app.moves.cancel()
        settle()
        assertEquals(MovePhase.Cancelled, disk.saved?.phase)
        assertEquals(HubMoveStep.None, movesOf(app).step)
        assertEquals(2, own.accounts.value.size)
        assertNotNull(signIns.load("mine"))

        hub.onMove = { ends(MoveState.Aborted) }
        advanceTimeBy(1.minutes)
        assertNull(disk.saved)
        assertFalse(hub.moveRequests.any { it is HubMoveRequest.Commit })
    }

    @Test
    fun `the user cannot cancel any more once the hub was asked`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(commit = { HubAnswer.Unreachable })
        app.moves.start(setOf("mine"), emptyList())
        settle()

        app.moves.cancel()
        app.hub.leave()
        settle()
        assertEquals(MovePhase.CommitPending, disk.saved?.phase)
        assertIs<HubState.Connected>(latest { app.hub.watch(it) })
        assertEquals(HubMoveProblem.Unreachable, movesOf(app).problem)
        assertEquals(2, own.accounts.value.size)
    }

    @Test
    fun `a commit whose answer is lost is asked about again after a restart`() = runTest {
        addAccounts()
        val first = Job()
        val app = connected(first)
        hubSaysYes(commit = { HubAnswer.Unreachable })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        first.cancel()

        hubSaysYes()
        open()
        settle()
        assertEquals(1, hub.moveRequests.map { it.id }.distinct().size)
        assertEquals(emptyList(), own.accounts.value)
        assertNull(disk.saved)
    }

    @Test
    fun `a move that stopped before the commit never happened`() = runTest {
        addAccounts()
        disk.saved = saved(MovePhase.Preparing)
        hub.onMove = { HubAnswer.Unreachable }
        val app = open()
        settle()
        assertNull(disk.saved)
        assertFalse(hub.moveRequests.any { it is HubMoveRequest.Commit })
        app.refresh(null)
        settle()
        assertEquals(listOf<String?>(null), own.refreshes)
    }

    @Test
    fun `nothing contacts a provider while nobody knows whose the accounts are`() = runTest {
        addAccounts()
        disk.saved = saved(MovePhase.CommitPending)
        val app = open()
        app.refresh(null)
        app.refreshAll()
        settle()
        assertEquals(emptyList(), own.refreshes)
        val mine = own.accounts.value.first().account
        val settling = app.resets.redeem.settling.of(mine)
        val key = ResetAttemptKey.mint()
        assertEquals(RedeemOutcome.Cooldown, settling.redeem(mine, "pool", key))
        assertEquals(RedeemOutcome.Unconfirmed, settling.check(mine, "pool", key))
        assertEquals(0, resets.redeems)
    }

    @Test
    fun `a saved move that cannot be read keeps the gate closed`() = runTest {
        addAccounts()
        disk.saved = SavedMove(MovePhase.CommitPending)
        val app = open()
        app.refresh(null)
        settle()
        assertEquals(emptyList(), own.refreshes)

        app.moves.giveUp()
        settle()
        assertEquals(emptyList(), own.accounts.value)
        assertEquals(listOf("Claude", "ChatGPT Codex"), movesOf(app).lostProviders)
    }

    @Test
    fun `the accounts are the app's again when the hub has aborted`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(commit = { ends(MoveState.Aborted) })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertNull(disk.saved)
        assertEquals(HubMoveProblem.TooLate, movesOf(app).problem)
        assertEquals(2, movesOf(app).waiting.size)
        assertTrue(movesOf(app).canStart)
    }

    @Test
    fun `a refused commit is ended before the app uses its accounts`() = runTest {
        addAccounts()
        val app = connected()
        val refusal = MoveRefusal(MoveProblem.OtherLink, "mine")
        hubSaysYes(commit = { HubAnswer.Ok(HubMoveAnswer.Refused(refusal)) })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(listOf("Prepare", "Commit", "Abort"), hub.moveRequests.map { it.name })
        assertNull(disk.saved)
        assertEquals(HubMoveProblem.OtherLink, movesOf(app).problem)
        assertEquals("Claude", movesOf(app).problemAccount)
    }

    @Test
    fun `an abort that comes too late means that the hub has the accounts`() = runTest {
        addAccounts()
        val app = connected()
        val refusal = MoveRefusal(MoveProblem.OtherLink)
        hubSaysYes(
            commit = { HubAnswer.Ok(HubMoveAnswer.Refused(refusal)) },
            abort = { ends(MoveState.Committed, receipts("mine", "hub-mine")) },
        )
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(emptyList(), own.accounts.value)
        assertNull(movesOf(app).problem)
    }

    @Test
    fun `a busy hub is asked again`() = runTest {
        addAccounts()
        val app = connected()
        var tries = 0
        hubSaysYes(
            commit = {
                if (tries++ < 2) {
                    HubAnswer.Ok(HubMoveAnswer.Refused(MoveRefusal(MoveProblem.Busy)))
                } else {
                    ends(MoveState.Committed, receipts("mine", "hub-mine"))
                }
            },
        )
        app.moves.start(setOf("mine"), emptyList())
        advanceTimeBy(20.seconds)
        assertEquals(emptyList(), own.accounts.value)
        assertFalse(hub.moveRequests.any { it is HubMoveRequest.Abort })
    }

    @Test
    fun `a hub that does not know the move proves nothing`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(
            commit = { HubAnswer.Ok(HubMoveAnswer.NotThere) },
            abort = { HubAnswer.Ok(HubMoveAnswer.NotThere) },
        )
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(MovePhase.CommitPending, disk.saved?.phase)
        assertEquals(HubMoveProblem.LostTrack, movesOf(app).problem)
    }

    @Test
    fun `the app asks for no commit when something is missing`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(prepare = { ends(MoveState.Prepared, listOf(MoveReceipt("mine", points = 3))) })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(HubMoveProblem.Incomplete, movesOf(app).problem)
        assertEquals(listOf("Prepare", "Abort"), hub.moveRequests.map { it.name })
        assertNull(disk.saved)
    }

    @Test
    fun `an account that cannot be read stops the move`() = runTest {
        addAccounts()
        records.locked += "mine"
        val app = connected()
        hubSaysYes()
        app.moves.start(setOf("mine", "other"), emptyList())
        settle()
        assertEquals(HubMoveProblem.CouldNotRead, movesOf(app).problem)
        assertEquals("Claude", movesOf(app).problemAccount)
        assertEquals(listOf("Abort"), hub.moveRequests.map { it.name })
        assertEquals(2, own.accounts.value.size)
    }

    @Test
    fun `the app asks for no commit that it could not save`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(
            prepare = {
                disk.isFull = true
                it.arrived()
            },
        )
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertFalse(hub.moveRequests.any { it is HubMoveRequest.Commit })
        // The gate is open only once that is saved too.
        assertEquals(HubMoveStep.Sending, movesOf(app).step)
        disk.isFull = false
        advanceTimeBy(10.seconds)
        assertEquals(HubMoveProblem.CouldNotSave, movesOf(app).problem)
        assertEquals(HubMoveStep.None, movesOf(app).step)
    }

    @Test
    fun `old sign-ins are hidden and removed until they are gone`() = runTest {
        addAccounts()
        signIns.refuses = true
        val app = connected()
        hubSaysYes()
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertEquals(MovePhase.Cleanup, disk.saved?.phase)
        assertEquals(HubMoveProblem.CouldNotRemove, movesOf(app).problem)

        app.hub.leave()
        settle()
        app.refresh(null)
        settle()
        assertTrue(isDemo(app))
        assertEquals(emptyList(), own.refreshes)

        signIns.refuses = false
        app.moves.tryAgain()
        settle()
        assertNull(disk.saved)
        assertEquals(emptyList(), own.accounts.value)
    }

    @Test
    fun `who does not wait for the hub loses the accounts of the move and no others`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(commit = { HubAnswer.Unreachable }, abort = { HubAnswer.Unreachable })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertTrue(movesOf(app).canGiveUp)
        app.moves.giveUp()
        settle()
        assertEquals(listOf("other"), own.accounts.value.map { it.account.id })
        assertNull(signIns.load("mine"))
        assertNotNull(signIns.load("other"))
        assertEquals(listOf("Claude"), movesOf(app).lostProviders)

        app.hub.leave()
        settle()
        val again = Account("again", Provider.Claude, "me@example.com")
        val settling = app.resets.redeem.settling.of(again)
        val key = ResetAttemptKey.mint()
        assertEquals(RedeemOutcome.Cooldown, settling.redeem(again, "pool", key))
        assertEquals(0, resets.redeems)

        app.moves.confirmHubIsOff()
        assertNull(disk.saved)
        settling.redeem(again, "pool", key)
        assertEquals(1, resets.redeems)
    }

    @Test
    fun `the hub of a lost move can come back`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(commit = { HubAnswer.Unreachable })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        hub.goAway()
        app.moves.giveUp()
        settle()
        assertEquals(1, disk.saved?.lost?.size)

        hubSaysYes(abort = { ends(MoveState.Committed) })
        hub.isAway = false
        send()
        advanceTimeBy(2.minutes)
        assertNull(disk.saved)
    }

    @Test
    fun `a lost move is asked about until the hub answers`() = runTest {
        addAccounts()
        val app = connected()
        hubSaysYes(commit = { HubAnswer.Unreachable }, abort = { HubAnswer.Unreachable })
        app.moves.start(setOf("mine"), emptyList())
        settle()
        // The connection stays, and still this one question gets no answer.
        app.moves.giveUp()
        settle()
        assertEquals(listOf("Claude"), movesOf(app).lostProviders)

        hubSaysYes()
        advanceTimeBy(2.minutes)
        assertNull(disk.saved)
        assertEquals(emptyList(), movesOf(app).lostProviders)
    }

    @Test
    fun `an older hub gets no accounts`() = runTest {
        addAccounts()
        val app = connected(can = emptySet())
        app.moves.start(setOf("mine"), emptyList())
        settle()
        assertFalse(movesOf(app).canStart)
        assertEquals(emptyList(), hub.moveRequests)
        assertNull(disk.saved)
    }

    @Test
    fun `the app knows which accounts the hub has already`() = runTest {
        addAccounts()
        val saved = checkNotNull(signIns.load("mine"))
        val whose =
            saved.copy(
                providerAccountId = "user-1",
                extras = mapOf(CredentialExtras.CLAUDE_ORGANIZATION_ID to "org-1"),
            )
        signIns.save(whose, expectedRevision = saved.revision)
        val app = connected()
        settle()
        assertEquals(emptyList(), movesOf(app).waiting.filter { it.isOnHub })

        val onHub = LiveAccount("h", "claude", "Claude", "me", mark = whose.markFor("hub-1"))
        send(accounts = listOf(onHub), number = 2)
        settle()
        val waiting = movesOf(app).waiting
        assertEquals(
            mapOf("mine" to true, "other" to false),
            waiting.associate { it.id to it.isOnHub },
        )
        // Nobody asked for a move, so the system must not ask for a password.
        assertEquals(emptyList(), records.readForSure)
    }

    @Test
    fun `an account that the app cannot read counts as new`() = runTest {
        addAccounts()
        records.locked += "mine"
        val app = connected()
        send(accounts = listOf(LiveAccount("h", "claude", "Claude", "me", mark = "x")), number = 2)
        settle()
        assertFalse(movesOf(app).waiting.any { it.isOnHub })
    }

    private suspend fun addAccounts() {
        listOf(
                Account("mine", Provider.Claude, "me@example.com"),
                Account("other", Provider.Codex, "me@example.com"),
            )
            .forEach {
                own.add(it)
                own.storeSnapshot(QuotaSnapshot(it.provider, it.id, null, listOf(weekly), now))
                signIns.add(it.id)
            }
    }

    private fun saved(phase: MovePhase) =
        SavedMove(
            phase,
            "0123456789abcdef",
            "hub-1",
            listOf(MovingAccount("mine", "claude", "Claude")),
        )

    private fun receipts(id: String, hubId: String) = listOf(MoveReceipt(id, hubId = hubId))

    private fun hubSaysYes(
        prepare: (HubMoveRequest.Prepare) -> HubAnswer<HubMoveAnswer> = { it.arrived() },
        commit: (HubMoveRequest) -> HubAnswer<HubMoveAnswer> = {
            ends(MoveState.Committed, receipts("mine", "hub-mine"))
        },
        abort: (HubMoveRequest) -> HubAnswer<HubMoveAnswer> = { ends(MoveState.Aborted) },
    ) {
        hub.onMove = {
            when (it) {
                is HubMoveRequest.Prepare -> prepare(it)
                is HubMoveRequest.Commit -> commit(it)
                is HubMoveRequest.Abort -> abort(it)
                is HubMoveRequest.Look -> error("The app does not look")
            }
        }
    }

    private fun HubMoveRequest.Prepare.arrived() =
        ends(MoveState.Prepared, content.accounts.map { MoveReceipt(it.id, it.links.keys) })

    private fun ends(state: MoveState, receipts: List<MoveReceipt> = emptyList()) =
        HubAnswer.Ok(HubMoveAnswer.Is(MoveAnswer(state, receipts)))

    private val HubMoveRequest.name: String
        get() = this::class.simpleName.orEmpty()

    private fun TestScope.open(job: Job? = null): Headroom {
        val own = job ?: Job(backgroundScope.coroutineContext[Job])
        val scope = CoroutineScope(backgroundScope.coroutineContext + own)
        return Headroom(
            HeadroomParts(
                repository = this@AccountMoveTest.own,
                tokenStore = signIns,
                signInSteps = ApiKeySteps,
                settings = InMemorySettingsRepository(),
                alerts = alerts,
                resetProvider = resets,
                clock = { now },
                zone = { TimeZone.UTC },
                compute = StandardTestDispatcher(testScheduler),
                records = records,
                moveStore = disk,
                onNewIds = { newIds += it },
                openHub = { HubLink(hub, memory, ForgetfulHubState(), it) },
            ),
            scope,
        )
    }

    private suspend fun TestScope.connected(
        job: Job? = null,
        can: Set<String> = setOf(LiveCapability.MOVE_ACCOUNTS),
    ): Headroom = open(job).also { connect(it, can) }

    private suspend fun TestScope.connect(
        app: Headroom,
        can: Set<String> = setOf(LiveCapability.MOVE_ACCOUNTS),
    ) {
        app.hub.open(pairingLinkToHub.text)
        app.hub.confirm("Studio")
        settle()
        app.hub.enter("123456")
        settle()
        send(can)
    }

    private suspend fun TestScope.send(
        can: Set<String> = setOf(LiveCapability.MOVE_ACCOUNTS),
        accounts: List<LiveAccount> = emptyList(),
        number: Long = 1,
    ) {
        val settings = LiveSettings(syncMinutes = 15, keepLongHistory = true)
        hub.states.emit(HubAnswer.Ok(LiveState(number, accounts, settings, can = can)))
        runCurrent()
    }

    private fun TestScope.movesOf(app: Headroom): HubMoveUi = latest { app.moves.watch(it) }

    private fun TestScope.isDemo(app: Headroom): Boolean = latest { app.watchOverview(it) }.isDemo

    private fun <T : Any> TestScope.latest(watch: ((T) -> Unit) -> Watch): T {
        var latest: T? = null
        val running = watch { latest = it }
        runCurrent()
        running.cancel()
        return checkNotNull(latest)
    }

    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }
}

internal class TestMoveStore : MoveStore {
    var saved: SavedMove? = null
    var isFull = false

    override fun load(): SavedMove? = saved

    override fun save(move: SavedMove?): Boolean {
        if (!isFull) saved = move
        return !isFull
    }
}

/** Fake sign-ins. It can refuse to delete them, as a locked Keychain does. */
internal class StubbornTokenStore(private val real: InMemoryTokenStore = InMemoryTokenStore()) :
    TokenStore by real {
    var refuses = false

    suspend fun add(id: String) {
        save(fakeSignIn(id, "token of $id"), expectedRevision = null)
    }

    suspend fun replace(id: String, token: String) {
        save(fakeSignIn(id, token), expectedRevision = load(id)?.revision)
    }

    override suspend fun delete(accountId: String) {
        if (refuses) throw IOException("Locked")
        real.delete(accountId)
    }
}

internal fun fakeSignIn(id: String, token: String): StoredCredential =
    TokenSet(Provider.Claude, CredentialKind.OAuth, token, "refresh of $id", expiresAt = null)
        .toCredential(id)

internal class TestRecords(private val signIns: TokenStore) : AccountRecords {
    /** Those that cannot be read. */
    val locked = mutableSetOf<String>()
    var history = StoredHistory(emptyList(), emptyList())
    var attempts = emptyList<ResetAttempt>()

    /** The sign-ins for which the system could have asked the user. */
    val readForSure = mutableListOf<String>()

    override suspend fun signIn(id: String): StoredCredential? {
        readForSure += id
        if (id in locked) throw IOException("Locked")
        return signIns.load(id)
    }

    override suspend fun signInQuietly(id: String): StoredCredential? =
        if (id in locked) null else signIns.load(id)

    override suspend fun history(accountId: String): StoredHistory = history

    override suspend fun attempts(accountId: String): List<ResetAttempt> = attempts
}
