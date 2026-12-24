package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class SampleHeadroomTest {
    private val now = Instant.parse("2026-09-27T12:32:00Z")
    private val scope = TestScope()
    private val headroom =
        Headroom(
            sampleParts(
                tokenStore = InMemoryTokenStore(),
                settings = InMemorySettingsRepository(),
                alerts = MemoryAlertPreferences(),
                clock = { now },
                zone = { TimeZone.UTC },
                compute = StandardTestDispatcher(scope.testScheduler),
            ),
            scope,
        )

    private fun <T> latest(watch: ((T) -> Unit) -> Watch): T {
        var latest: T? = null
        val running = watch { latest = it }
        scope.runCurrent()
        running.cancel()
        return checkNotNull(latest)
    }

    private fun overview(): OverviewUi = latest(headroom::watchOverview)

    private fun account(id: String): AccountUi = overview().accounts.single { it.id == id }

    private fun settle() {
        scope.advanceTimeBy(ENOUGH_MILLIS)
        scope.runCurrent()
    }

    @Test
    fun `the demo accounts behave as signed in`() {
        val overview = overview()

        assertFalse(overview.isDemo)
        assertEquals(
            DemoData.accounts(now).map { it.account.id to it.snapshot?.windows?.size },
            overview.accounts.map { it.id to it.windows.size },
        )
        assertTrue(account("demo-grok").primary?.canAlert == true)
    }

    @Test
    fun `a sync ends and brings new numbers`() {
        val before = checkNotNull(account("demo-claude").primary).usedPercent

        headroom.refresh("demo-claude")
        scope.runCurrent()
        assertTrue(account("demo-claude").isRefreshing)
        assertFalse(account("demo-codex").isRefreshing)
        settle()

        assertFalse(account("demo-claude").isRefreshing)
        assertTrue(checkNotNull(account("demo-claude").primary).usedPercent > before)
    }

    @Test
    fun `a used reset empties the limit and is gone`() {
        assertEquals(1, account("demo-grok").resets?.availableNow)

        headroom.resets.redeem.start("demo-grok", askForMore = false)
        scope.runCurrent()
        headroom.resets.redeem.confirm()
        settle()

        val step = latest(headroom.resets.redeem::watch)
        assertEquals("success", (step as RedeemUi.Finished).outcome)
        assertEquals(0.0, account("demo-grok").primary?.usedPercent)
        assertEquals(0, account("demo-grok").resets?.availableNow)
    }

    @Test
    fun `an API key adds an account with numbers`() {
        headroom.signIn.start(Provider.ZAi.id, accountId = null)
        scope.runCurrent()
        headroom.signIn.submitApiKey("0123456789abcdef.0123456789abcdef")
        settle()

        val added = overview().accounts.last()
        assertEquals(Provider.ZAi.id, added.providerId)
        assertTrue(added.windows.isNotEmpty())
    }

    @Test
    fun `a pasted code finishes a browser sign-in and an empty one does not`() {
        headroom.signIn.start(Provider.Claude.id, accountId = null)
        scope.runCurrent()
        headroom.signIn.submitCode(" ")
        scope.runCurrent()
        assertTrue((latest(headroom.signIn::watch) as SignInUi.Browser).codeRejected)

        headroom.signIn.submitCode("code#state")
        settle()

        assertTrue(latest(headroom.signIn::watch) is SignInUi.Success)
        assertEquals(DemoData.accounts(now).size + 1, overview().accounts.size)
    }

    @Test
    fun `a device sign-in shows a code and waits`() {
        headroom.signIn.start(Provider.Copilot.id, accountId = null)
        settle()

        val step = latest(headroom.signIn::watch) as SignInUi.DeviceCode
        assertTrue(step.userCode.isNotBlank())
    }

    @Test
    fun `accounts can be named reordered and removed`() {
        headroom.accounts.rename("demo-codex", "Work")
        headroom.accounts.remove("demo-claude")
        scope.runCurrent()

        assertEquals("Work", account("demo-codex").title)
        assertFalse(overview().accounts.any { it.id == "demo-claude" })
    }

    private companion object {
        const val ENOUGH_MILLIS = 10_000L
    }
}
