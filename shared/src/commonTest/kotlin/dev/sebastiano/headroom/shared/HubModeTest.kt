package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubConnection
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LivePoint
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveResetStatus
import dev.sebastiano.headroom.hub.protocol.LiveResetTiming
import dev.sebastiano.headroom.hub.protocol.LiveResets
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.LiveWindow
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.LiveWindowPart
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AuthFailureReason
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetEvent
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTiming
import dev.sebastiano.headroom.model.SyncFrequency
import dev.sebastiano.headroom.model.UsagePoint
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.model.WindowPart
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class HubModeTest {
    private val now = Instant.parse("2026-12-27T12:00:00Z")
    private val hub = FakeHub()
    private val own = MemoryAccountsRepository()
    private val ownSettings = InMemorySettingsRepository()
    private val resets = CountingResetProvider { now }

    @Test
    fun `the accounts of the hub take the place of the own ones until the app leaves`() = runTest {
        own.add(Account("mine", Provider.Claude, "me@example.com"))
        val app = headroom(this)
        assertEquals(listOf("mine"), app.accounts(this))
        assertNull(latest(this) { app.hub.watchLive(it) })

        app.connect(this)
        assertEquals(emptyList(), app.accounts(this))
        assertFalse(app.overview(this).isDemo)
        assertEquals(false, latest(this) { app.hub.watchLive(it) }?.hasState)

        send(state(account("theirs")))
        assertEquals(listOf("theirs"), app.accounts(this))
        assertEquals(true, latest(this) { app.hub.watchLive(it) }?.hasState)

        app.hub.leave()
        settle()
        assertEquals(listOf("mine"), app.accounts(this))
    }

    @Test
    fun `nothing syncs the own accounts and only the user asks the hub to sync`() = runTest {
        own.add(Account("mine", Provider.Claude, "me@example.com"))
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs")))

        app.refreshAll()
        assertEquals(emptyList(), hub.requests)
        app.refresh("theirs")
        app.accounts.rename("theirs", "Work")
        app.accounts.rename("theirs", null)
        app.accounts.reorder(listOf("theirs"))
        app.accounts.remove("theirs")
        settle()
        assertEquals(
            listOf(
                HubRequest.Refresh("theirs"),
                HubRequest.Rename("theirs", "Work"),
                HubRequest.Rename("theirs", ""),
                HubRequest.Sort(listOf("theirs")),
                HubRequest.Remove("theirs"),
            ),
            hub.requests,
        )
        assertEquals(emptyList(), own.refreshes)
        assertEquals(listOf("mine"), own.accounts.value.map { it.account.id })
    }

    @Test
    fun `an account is not busy while the hub does not answer`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs").copy(isRefreshing = true)))
        assertTrue(app.overview(this).accounts.single().isRefreshing)

        hub.goAway()
        advanceTimeBy(5.seconds)
        val shown = app.overview(this).accounts.single()
        assertEquals("theirs", shown.id)
        assertFalse(shown.isRefreshing)
    }

    @Test
    fun `open stats follow the accounts to the hub and back`() = runTest {
        own.add(Account("mine", Provider.Claude, "me@example.com"))
        hub.history = LiveHistory(listOf(LivePoint(now.toEpochMilliseconds(), 10.0)))
        val used = ResetEvent("mine", Provider.Claude, "pool", "Resets", ResetEventKind.Used, now)
        val log =
            object : ResetEventLog by ResetEventLog.None {
                override fun events(since: Instant) = flowOf(listOf(used))
            }
        val hubLink = HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), backgroundScope)
        val accounts = HubAccounts(hubLink.live, backgroundScope)
        val sources = Sources(own, log, { now }, { TimeZone.UTC }, ownSettings, accounts)
        var events: List<ResetEvent>? = null
        var points: List<UsagePoint>? = null
        val week = QuotaWindow("seven_day", "Weekly", WindowKind.Weekly, 10.0, now + 2.days, 7.days)
        backgroundScope.launch { sources.resetEvents(now).collect { events = it } }
        backgroundScope.launch { sources.history("mine", week).collect { points = it } }
        runCurrent()
        assertEquals(listOf(used), events)
        assertEquals(emptyList(), points)

        hubLink.controller.connect(this)
        send(state(account("mine")))
        assertEquals(emptyList(), events)
        assertEquals(listOf(10.0), points?.map { it.usedPercent })

        hubLink.controller.leave()
        settle()
        assertEquals(listOf(used), events)
        assertEquals(emptyList(), points)
    }

    @Test
    fun `the app uses no reset of a hub account`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs", used = 100.0, resets = expiringReset())))

        val shown = app.overview(this).accounts.single().resets
        assertEquals(1, shown?.availableNow)
        assertEquals(false, shown?.canRedeem)
        assertEquals(emptyList(), app.notifications.resetOffers(emptyList()).post)
        assertFalse(app.resets.redeem.startOffered("theirs"))
        app.resets.redeem.start("theirs", askForMore = false)
        runCurrent()
        assertEquals(RedeemUi.Idle, latest<RedeemUi>(this) { app.resets.redeem.watch(it) })
        val used = mutableListOf<AutoResetUi>()
        app.resets.automatic.useExpiring({ 60 }, emptyList(), used::add)
        assertEquals(emptyList(), used)
        assertEquals(0, resets.redeems)
        assertEquals(emptyList(), hub.requests)
    }

    @Test
    fun `sync interval and history length are those of the hub`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state().copy(settings = LiveSettings(syncMinutes = 60, keepLongHistory = false)))
        val shown = checkNotNull(latest<SettingsUi>(this) { app.settings.watch(it) })
        assertEquals("hour1", shown.syncFrequency)
        assertFalse(shown.keepLongHistory)

        app.settings.setSyncFrequency("onOpen")
        app.settings.setSwitch("keepLongHistory", true)
        app.settings.setTheme("dark")
        settle()
        assertEquals(
            listOf<HubRequest>(
                HubRequest.Settings(SettingsChange(syncMinutes = 0)),
                HubRequest.Settings(SettingsChange(keepLongHistory = true)),
            ),
            hub.requests,
        )
        assertEquals("dark", latest<SettingsUi>(this) { app.settings.watch(it) }?.theme)
        assertEquals(SyncFrequency.Minutes15, ownSettings.settings.value.syncFrequency)
    }

    @Test
    fun `a sign-in is on the hub while there is one`() = runTest {
        val app = headroom(this)
        app.signIn.start("zai", null)
        assertIs<SignInUi.ApiKey>(latest<SignInUi>(this) { app.signIn.watch(it) })
        assertEquals(emptyList(), hub.signIns)

        app.connect(this)
        assertEquals(false, latest(this) { app.hub.watchLive(it) }?.canSignIn)
        send(state().copy(can = setOf(LiveCapability.ADD_ACCOUNT)))
        assertEquals(true, latest(this) { app.hub.watchLive(it) }?.canSignIn)
        app.signIn.start("zai", null)
        settle()
        assertEquals<List<HubSignInRequest>>(
            listOf(HubSignInRequest.Start(SignInRequest("zai"))),
            hub.signIns,
        )
        val failed = assertIs<SignInUi.Failed>(latest<SignInUi>(this) { app.signIn.watch(it) })
        assertEquals("hub", failed.error)
        app.signIn.cancel()
        assertIs<SignInUi.Idle>(latest<SignInUi>(this) { app.signIn.watch(it) })
    }

    @Test
    fun `an account of an unknown provider is in its own list`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val new = account("new").copy(provider = "tomorrow", providerName = "Tomorrow AI")
        send(state(account("theirs"), new))
        assertEquals(listOf("theirs"), app.accounts(this))
        assertEquals(
            listOf(UnknownAccountUi("new", "Tomorrow AI", "alex@example.com")),
            latest(this) { app.hub.watchLive(it) }?.unknownAccounts,
        )
    }

    @Test
    fun `the history comes from the hub`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs")))
        val at = (now - 1.days).toEpochMilliseconds()
        hub.history = LiveHistory(listOf(LivePoint(at, 20.0), LivePoint(at + 1, 40.0)))
        assertNotNull(latest(this) { app.accounts.watchHistory("theirs", it) })
        assertTrue("theirs/weekly" in hub.histories)
    }

    @Test
    fun `an open history comes back with the hub and stays while the hub is away`() = runTest {
        val hubLink = HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), backgroundScope)
        val accounts = HubAccounts(hubLink.live, backgroundScope)
        hubLink.controller.connect(this)
        send(state(account("theirs")))
        hub.goAway()
        advanceTimeBy(5.seconds)

        var points: List<Double>? = null
        backgroundScope.launch {
            accounts.history("theirs", "weekly").collect { all ->
                points = all.map { it.usedPercent }
            }
        }
        runCurrent()
        assertEquals(emptyList(), points)

        hub.history = LiveHistory(listOf(LivePoint(now.toEpochMilliseconds(), 20.0)))
        hub.isAway = false
        hub.states.emit(HubAnswer.Ok(state(account("theirs"))))
        advanceTimeBy(1.minutes)
        assertEquals(listOf(20.0), points)

        hub.goAway()
        advanceTimeBy(1.minutes)
        assertEquals(listOf(20.0), points)
    }

    @Test
    fun `a history that fails once is read again`() = runTest {
        val hubLink = HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), backgroundScope)
        val accounts = HubAccounts(hubLink.live, backgroundScope)
        hubLink.controller.connect(this)
        send(state(account("theirs")))
        hub.history = LiveHistory(listOf(LivePoint(now.toEpochMilliseconds(), 20.0)))
        hub.failingHistories = 1

        var points: List<Double>? = null
        backgroundScope.launch {
            accounts.history("theirs", "weekly").collect { all ->
                points = all.map { it.usedPercent }
            }
        }
        runCurrent()
        assertEquals(emptyList(), points)
        advanceTimeBy(5.seconds)
        assertEquals(listOf(20.0), points)
        assertEquals(2, hub.histories.size)
        advanceTimeBy(5.minutes)
        assertEquals(2, hub.histories.size)
    }

    @Test
    fun `every part of an account arrives`() {
        val part = LiveWindowPart("p", "Part", 5.0, colorSlot = 2)
        val message =
            account("a", used = 30.0, resets = expiringReset())
                .copy(nickname = "Work", error = LiveError.SignIn, isKeyExpired = true)
        val quota = checkNotNull(message.quota)
        val window = quota.windows.single().copy(parts = listOf(part), isSecondary = true)
        val state =
            checkNotNull(message.copy(quota = quota.copy(windows = listOf(window))).toState())

        assertEquals(Account("a", Provider.Codex, "alex@example.com", "Work"), state.account)
        assertEquals(QuotaErrorKind.Auth, state.lastError)
        assertEquals(AuthFailureReason.KeyExpired, state.authReason)
        val shown = checkNotNull(state.snapshot).windows.single()
        assertEquals(WindowKind.Weekly, shown.kind)
        assertEquals(now + 2.days, shown.resetsAt)
        assertEquals(7.days, shown.length)
        assertTrue(shown.isSecondary)
        assertEquals(listOf(WindowPart("p", "Part", 5.0, 2)), shown.parts)
        assertEquals(
            ResetPool(
                "pool",
                "Resets",
                available = 1,
                scope = ResetScope.of(WindowKind.Weekly),
                expiries = listOf(now + 20.minutes),
                status = ResetPoolStatus.Ready,
                timing = ResetTiming.AnyTime,
            ),
            state.snapshot?.resets?.pools?.single(),
        )
    }

    private fun headroom(scope: TestScope) =
        Headroom(
            HeadroomParts(
                repository = own,
                tokenStore = InMemoryTokenStore(),
                signInSteps = ApiKeySteps,
                settings = ownSettings,
                alerts = MemoryAlertPreferences(),
                resetProvider = resets,
                clock = { now },
                zone = { TimeZone.UTC },
                compute = StandardTestDispatcher(scope.testScheduler),
                openHub = { HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), it) },
            ),
            scope.backgroundScope,
        )

    private fun Headroom.connect(scope: TestScope) {
        hub.open(link.text)
        hub.confirm("Studio")
        scope.settle()
        hub.enter("123456")
        scope.settle()
    }

    private fun HubController.connect(scope: TestScope) {
        open(link.text)
        confirm("Studio")
        scope.settle()
        enter("123456")
        scope.settle()
    }

    private fun Headroom.overview(scope: TestScope): OverviewUi =
        checkNotNull(latest(scope) { watchOverview(it) })

    private fun Headroom.accounts(scope: TestScope) = overview(scope).accounts.map { it.id }

    private fun <T> latest(scope: TestScope, watch: ((T) -> Unit) -> Watch): T? {
        var latest: T? = null
        val running = watch { latest = it }
        scope.runCurrent()
        running.cancel()
        return latest
    }

    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    private suspend fun TestScope.send(state: LiveState) {
        hub.states.emit(HubAnswer.Ok(state))
        runCurrent()
    }

    private fun state(vararg accounts: LiveAccount) =
        LiveState(1, accounts.toList(), LiveSettings(syncMinutes = 15, keepLongHistory = true))

    private fun account(id: String, used: Double = 40.0, resets: LiveResets? = null) =
        LiveAccount(
            id = id,
            provider = "codex",
            providerName = "ChatGPT Codex",
            label = "alex@example.com",
            quota =
                LiveQuota(
                    fetchedAt = now.toEpochMilliseconds(),
                    windows =
                        listOf(
                            LiveWindow(
                                "weekly",
                                "Weekly",
                                LiveWindowKind.Weekly,
                                used,
                                resetsAt = (now + 2.days).toEpochMilliseconds(),
                                lengthSeconds = 7.days.inWholeSeconds,
                            ),
                        ),
                    resets = resets,
                ),
        )

    private fun expiringReset() =
        LiveResets(
            listOf(
                LiveResetPool(
                    "pool",
                    "Resets",
                    available = 1,
                    status = LiveResetStatus.Ready,
                    timing = LiveResetTiming.AnyTime,
                    coversKinds = setOf(LiveWindowKind.Weekly),
                    expiries = listOf((now + 20.minutes).toEpochMilliseconds()),
                ),
            ),
        )
}

private val link =
    PairingLink(
        "hub-1",
        listOf(HubAddress("192.168.1.5", 8750)),
        code = "01".repeat(16),
        fingerprint = "a1".repeat(32),
    )

/** A hub that says yes to everything. */
private class FakeHub : HubConnector {
    val states = MutableSharedFlow<HubAnswer<LiveState>>(replay = 1)
    val requests = mutableListOf<HubRequest>()
    val signIns = mutableListOf<HubSignInRequest>()
    val histories = mutableListOf<String>()
    var history = LiveHistory(emptyList())
    var isAway = false
    var failingHistories = 0

    suspend fun goAway() {
        isAway = true
        states.emit(HubAnswer.Unreachable)
    }

    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        object : HubConnection {
            override val address = address

            override suspend fun hello() =
                if (isAway) HubAnswer.Unreachable
                else
                    HubAnswer.Ok(
                        HubHello(HubProtocol.PRODUCT, "hub-1", "1.8.0", HubProtocol.VERSION, false),
                    )

            override suspend fun pair(request: PairRequest) =
                HubAnswer.Ok(PairAnswer("the token", "Studio", secondsToConfirm = 600))

            override suspend fun device(token: String) =
                HubAnswer.Ok(HubDevice("Studio", paired = true))

            override suspend fun confirm(token: String, number: String) =
                HubAnswer.Ok(NumberAnswer(correct = true, triesLeft = 3))

            override suspend fun leave(token: String) = HubAnswer.Ok(Unit)

            override fun live(token: String): Flow<HubAnswer<LiveState>> = states.transformWhile {
                emit(it)
                it is HubAnswer.Ok
            }

            override suspend fun send(token: String, request: HubRequest): HubAnswer<Boolean> {
                requests += request
                return HubAnswer.Ok(true)
            }

            override suspend fun signIn(token: String, request: HubSignInRequest) =
                HubAnswer.Unreachable.also { signIns += request }

            override suspend fun history(
                token: String,
                accountId: String,
                windowId: String,
            ): HubAnswer<LiveHistory> {
                histories += "$accountId/$windowId"
                if (failingHistories-- > 0) return HubAnswer.Unreachable
                return HubAnswer.Ok(history)
            }

            override fun close(): Unit = Unit
        }
}
