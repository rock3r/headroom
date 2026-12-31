package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.toState
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubResetAnswer
import dev.sebastiano.headroom.hub.client.HubResetRequest
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotice
import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.hub.protocol.LiveNotices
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
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
    private val follows = MutableStateFlow(true)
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
    fun `an app that nobody looks at reads the hub once and asks for no sync`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs", used = 40.0)))

        app.hub.isFollowed = false
        settle()
        assertEquals(false, latest(this) { app.hub.watchLive(it) }?.isLive)
        assertEquals(0, hub.states.subscriptionCount.value)

        send(state(account("theirs", used = 90.0)))
        assertEquals(40.0, app.overview(this).accounts.single().windows.single().usedPercent)
        app.refreshAll()
        assertEquals(
            90.0,
            app.overview(this).accounts.single().windows.single().usedPercent,
        )
        assertEquals(0, hub.states.subscriptionCount.value)
        assertEquals(emptyList(), hub.requests)

        app.hub.isFollowed = true
        settle()
        assertEquals(1, hub.states.subscriptionCount.value)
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
    fun `the app uses no reset of a hub account by itself`() = runTest {
        val app = headroom(this)
        app.connect(this)
        send(state(account("theirs", used = 100.0, resets = expiringReset("ticket"))))

        val used = mutableListOf<AutoResetUi>()
        app.resets.automatic.useExpiring({ 60 }, emptyList(), used::add)
        assertEquals(emptyList(), used)
        assertEquals(0, resets.redeems)
        assertEquals(emptyList(), hub.resetRequests)
    }

    @Test
    fun `the app offers a reset only when this device may use it`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val out = account("theirs", used = 100.0, resets = expiringReset("ticket"))
        send(state(out))
        assertEquals(false, app.overview(this).accounts.single().resets?.canRedeem)
        assertEquals(emptyList(), app.notifications.resetOffers(emptyList()).post)

        send(state(out.copy(can = setOf(LiveCapability.USE_RESET))).copy(number = 2))
        assertEquals(true, app.overview(this).accounts.single().resets?.canRedeem)
        assertEquals(1, app.notifications.resetOffers(emptyList()).post.size)
    }

    @Test
    fun `an unclear attempt can be opened when no reset is left`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val unclear =
            LiveAttempt("k", "gone", "Weekly reset", LiveAttemptState.Unconfirmed, at = 1_000)
                .copy(can = setOf(LiveAttemptAction.CHECK))
        val none = LiveResets(emptyList())
        val out = account("theirs", 100.0, none).copy(can = canUseResets)
        send(state(out.copy(attempts = listOf(unclear))))
        val shown = app.overview(this).accounts.single().resets
        assertEquals(true, shown?.hasUnclearAttempt)
        assertEquals(listOf("Weekly reset" to 0), shown?.pools?.map { it.label to it.available })

        app.resets.redeem.start("theirs", askForMore = false)
        runCurrent()
        val step = assertIs<RedeemUi.Finished>(latest(this) { app.resets.redeem.watch(it) })
        assertTrue(step.canCheckAgain)

        send(state(out).copy(number = 2))
        assertEquals(false, app.overview(this).accounts.single().resets?.hasUnclearAttempt)
    }

    @Test
    fun `the app asks for another reset only when the hub can do it`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val resets = expiringReset("ticket").copy(canAskForMore = true)
        val out = account("theirs", used = 100.0, resets = resets).copy(can = canUseResets)
        send(state(out))
        assertEquals(false, app.overview(this).accounts.single().resets?.canAskForMore)

        send(state(out.copy(can = canUseResets + LiveCapability.ASK_FOR_RESET)).copy(number = 2))
        assertEquals(true, app.overview(this).accounts.single().resets?.canAskForMore)
    }

    @Test
    fun `the user sees the new resets when they have changed`() = runTest {
        val app = headroom(this)
        app.connect(this)
        fun step() = latest<RedeemUi>(this) { app.resets.redeem.watch(it) }
        val out = account("theirs", 100.0, expiringReset("old")).copy(can = canUseResets)
        send(state(out))
        app.resets.redeem.start("theirs", askForMore = false)
        runCurrent()
        assertIs<RedeemUi.Confirm>(step())
        val refused = HubResetAnswer.Refused(ResetRefusalReason.OldTicket)
        hub.onReset = { HubAnswer.Ok(refused) }
        app.resets.redeem.confirm()
        settle()
        assertEquals("changed", assertIs<RedeemUi.Finished>(step()).outcome)

        send(state(out.copy(quota = quotaWith("new"))).copy(number = 2))
        app.resets.redeem.tryAgain()
        runCurrent()
        // The user decides again, so nothing is sent yet.
        assertIs<RedeemUi.Confirm>(step())
        assertEquals(1, hub.resetRequests.size)
        app.resets.redeem.confirm()
        settle()
        val sent = assertIs<HubResetRequest.Use>(hub.resetRequests.last())
        assertEquals("new", sent.content.ticket)
        assertEquals(2, hub.resetRequests.toSet().size)
    }

    @Test
    fun `the user confirms the resets of an account that came from a device`() = runTest {
        val app = headroom(this)
        app.connect(this)
        var live: HubLiveUi? = null
        app.hub.watchLive { live = it }
        val checked = account("checked", 10.0)
        send(
            state(account("moved", 10.0).copy(can = setOf(LiveCapability.CONFIRM_RESETS)), checked),
        )
        settle()
        assertEquals(setOf("moved"), live?.uncheckedAccounts)
        app.hub.confirmResets("moved")
        settle()
        assertEquals(listOf<HubRequest>(HubRequest.ConfirmResets("moved")), hub.requests)
    }

    @Test
    fun `an offered reset opens with new numbers from the hub`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val out = account("theirs", 100.0, expiringReset("old")).copy(can = canUseResets)
        send(state(out))
        val opened = async { app.resets.redeem.startOffered("theirs") }
        runCurrent()
        assertEquals(listOf<HubRequest>(HubRequest.Refresh("theirs")), hub.requests)
        assertFalse(opened.isCompleted)
        val synced = checkNotNull(quotaWith("new"))
        send(
            state(out.copy(quota = synced.copy(fetchedAt = synced.fetchedAt + 1))).copy(number = 2),
        )
        assertTrue(opened.await())

        app.resets.redeem.close()
        // The hub brings no new numbers this time.
        assertFalse(app.resets.redeem.startOffered("theirs"))
    }

    @Test
    fun `a reset without a ticket cannot be used now`() {
        val account = account("a", resets = expiringReset(ticket = null))
        fun status(of: LiveAccount) = of.toState()?.snapshot?.resets?.pools?.single()?.status
        assertEquals(ResetPoolStatus.NotUsableYet, status(account))
        // The user must still be able to open the resets, to say what happens with this one.
        val open = LiveAttempt("k", "pool", "Resets", LiveAttemptState.Unconfirmed, at = 0)
        assertEquals(ResetPoolStatus.Ready, status(account.copy(attempts = listOf(open))))
    }

    @Test
    fun `the user can tell the hub to use resets that expire`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val settings = LiveSettings(15, keepLongHistory = true, useResetsMinutes = 30)
        val can = setOf(LiveCapability.CHANGE_SETTINGS)
        send(state().copy(settings = settings, can = can, lastNotice = 7))
        val shown = checkNotNull(latest<HubLiveUi?>(this) { app.hub.watchLive(it) })
        assertEquals(30, shown.useResetsMinutes)
        assertTrue(shown.canChangeSettings)
        assertEquals(7, shown.lastNotice)
        assertEquals("hub-1", shown.hubId)

        app.hub.setUseResetsMinutes(5)
        settle()
        assertEquals(
            listOf<HubRequest>(HubRequest.Settings(SettingsChange(useResetsMinutes = 5))),
            hub.requests,
        )
    }

    @Test
    fun `the app says what the hub did in its own words`() = runTest {
        val app = headroom(this)
        app.connect(this)
        fun notice(number: Long, kind: LiveNoticeKind, reason: LiveNoticeReason? = null) =
            LiveNotice(
                number = number,
                at = now.toEpochMilliseconds(),
                kind = kind,
                accountId = "theirs",
                provider = "codex",
                accountName = "Work",
                poolLabel = "Resets",
                expiresAt = (now + 5.minutes).toEpochMilliseconds(),
                reason = reason,
            )
        hub.notices =
            LiveNotices(
                listOf(
                    notice(3, LiveNoticeKind.ResetUsed),
                    notice(4, LiveNoticeKind.ResetMayBeUsed),
                    notice(5, LiveNoticeKind.ResetNotUsed, LiveNoticeReason.SignInAgain),
                    notice(6, LiveNoticeKind.ResetLost, LiveNoticeReason.NotSynced),
                    notice(7, LiveNoticeKind.Unknown),
                ),
                isIncomplete = true,
            )
        val told = checkNotNull(app.hub.notices(after = 2))
        assertEquals(listOf(2L), hub.noticesAfter)
        assertEquals(
            listOf("success", "unconfirmed", "signInAgain", "notSynced"),
            told.notices.map { it.result.outcome },
        )
        assertEquals(listOf(false, false, false, true), told.notices.map { it.isLost })
        assertEquals("Work", told.notices.first().result.accountName)
        // The one that this app does not know counts as seen too.
        assertEquals(7, told.last)
        assertTrue(told.isIncomplete)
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
    fun `the second sign-ins are on the hub when it offers them`() = runTest {
        val app = headroom(this)
        app.connect(this)
        val hidden = LiveResets(emptyList(), requiresSignIn = true)
        val zai = account("z", resets = hidden).copy(provider = "zai")
        val grok = account("g").copy(provider = "grok")
        send(state(zai, grok))
        val (plainZai, plainGrok) = app.overview(this).accounts
        assertNull(plainZai.resets)
        assertNull(plainGrok.cursorPrompt)

        val linked =
            state(
                zai.copy(can = setOf(LiveCapability.LINK_ZCODE)),
                grok.copy(can = setOf(LiveCapability.LINK_CURSOR)),
            )
        send(linked.copy(number = 2))
        assertNull(app.overview(this).accounts.first().resets)
        send(linked.copy(number = 3, can = setOf(LiveCapability.ADD_ACCOUNT)))
        val (shownZai, shownGrok) = app.overview(this).accounts
        assertEquals(true, shownZai.resets?.requiresSignIn)
        assertEquals(true, shownZai.resets?.canSignIn)
        assertEquals("notLinked", shownGrok.cursorPrompt)

        app.resets.zCode.start("z")
        app.resets.cursor.start("g")
        settle()
        assertEquals<List<HubSignInRequest>>(
            listOf(
                HubSignInRequest.Start(
                    SignInRequest("zai", "z", link = SignInRequest.ZCODE),
                ),
                HubSignInRequest.Start(
                    SignInRequest("grok", "g", link = SignInRequest.CURSOR),
                ),
            ),
            hub.signIns,
        )
        val failed = latest<ServiceSignInUi>(this) { app.resets.zCode.watch(it) }
        assertEquals(ServiceSignInUi.Failed("hub"), failed)
        app.resets.zCode.cancel()
        val ended = latest<ServiceSignInUi>(this) { app.resets.zCode.watch(it) }
        assertEquals(ServiceSignInUi.Idle, ended)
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
            account("a", used = 30.0, resets = expiringReset("ticket"))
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
                openHub = {
                    HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), it, follows)
                },
                follows = follows,
            ),
            scope.backgroundScope,
        )

    private fun Headroom.connect(scope: TestScope) {
        hub.open(pairingLinkToHub.text)
        hub.confirm("Studio")
        scope.settle()
        hub.enter("123456")
        scope.settle()
    }

    private fun HubController.connect(scope: TestScope) {
        open(pairingLinkToHub.text)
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

    private val canUseResets = setOf(LiveCapability.USE_RESET)

    private fun quotaWith(ticket: String) = account("theirs", 100.0, expiringReset(ticket)).quota

    private fun expiringReset(ticket: String?) =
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
                    ticket = ticket,
                ),
            ),
        )
}
