package dev.sebastiano.headroom.quota

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.model.WindowPart
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class GrokQuotaFetcherTest {
    private val server = MockWebServer()
    private val fetcher = GrokQuotaFetcher(KtorQuotaHttpClient(), FIXED_CLOCK)

    @BeforeEach
    fun setUp() {
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    private fun credentials(cursor: CursorSignIn? = null) =
        ProviderCredentials(
            accessToken = "test-access-token",
            baseUrl = server.baseUrl(),
            cursor = cursor,
        )

    private fun respond(
        weekly: MockResponse,
        monthly: MockResponse? = null,
        user: MockResponse? = null,
        settings: MockResponse? = null,
        cursorPeriod: MockResponse? = null,
        cursorSand: MockResponse? = null,
    ) {
        server.respondByTarget(
            buildMap {
                put(WEEKLY_TARGET, weekly)
                monthly?.let { put(MONTHLY_TARGET, it) }
                user?.let { put(USER_TARGET, it) }
                settings?.let { put(SETTINGS_TARGET, it) }
                cursorPeriod?.let { put(CURSOR_PERIOD_TARGET, it) }
                cursorSand?.let { put(CURSOR_SAND_TARGET, it) }
            },
        )
    }

    private fun requestedTargets(): List<String> =
        List(server.requestCount) { server.takeRequest().target }

    private suspend fun fetchSnapshot(): QuotaSnapshot =
        assertIs<QuotaResult.Success>(fetcher.fetch(credentials())).snapshot

    @Test
    fun `sends the weekly credits request with the CLI token header`() = runTest {
        respond(weekly = jsonResponse(fixture("grok/billing_weekly.json")))

        fetcher.fetch(credentials())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(WEEKLY_TARGET, request.target)
        assertEquals("Bearer test-access-token", request.headers["Authorization"])
        assertEquals("application/json", request.headers["Accept"])
        assertEquals("xai-grok-cli", request.headers["X-XAI-Token-Auth"])
    }

    @Test
    fun `maps the weekly credit pool and its period`() = runTest {
        respond(weekly = jsonResponse(fixture("grok/billing_weekly.json")))

        val snapshot = fetchSnapshot()

        assertEquals(Provider.Grok, snapshot.provider)
        assertEquals("SuperGrok", snapshot.planLabel)
        val weekly = snapshot.windows.single()
        assertEquals("weekly", weekly.id)
        assertEquals("Weekly", weekly.label)
        assertEquals(37.5, weekly.usedPercent)
        assertEquals(WindowKind.Weekly, weekly.kind)
        assertEquals(7.days, weekly.length)
        assertEquals(Instant.parse("2026-04-07T09:00:00Z"), weekly.resetsAt)
        // The plan was in the billing payload, so the user profile is not requested.
        assertEquals(listOf(WEEKLY_TARGET), requestedTargets())
    }

    @Test
    fun `loads the plan from the user profile when billing omits it`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly_no_tier.json")),
            user = jsonResponse(fixture("grok/user.json")),
        )

        val snapshot = fetchSnapshot()

        assertEquals("SuperGrok", snapshot.planLabel)
        assertEquals(88.0, snapshot.windows.single().usedPercent)
        assertEquals(ONE_WEEK, snapshot.windows.single().length)
        assertEquals(listOf(WEEKLY_TARGET, SETTINGS_TARGET, USER_TARGET), requestedTargets())
    }

    @Test
    fun `bounds the user profile request to five seconds`() = runTest {
        val client = FakeQuotaHttpClient { request ->
            val body =
                if (request.url.endsWith("/v1/user")) "{}"
                else fixture("grok/billing_weekly_no_tier.json")
            QuotaHttpResponse(statusCode = 200, body = body)
        }

        GrokQuotaFetcher(client, FIXED_CLOCK).fetch(ProviderCredentials("test-access-token"))

        assertEquals(
            "https://cli-chat-proxy.grok.com/v1/billing?format=credits",
            client.requests.first().url,
        )
        assertEquals(5.seconds, client.requests.last().timeout)
    }

    @Test
    fun `treats an omitted percentage as zero while the weekly period is present`() = runTest {
        respond(weekly = jsonResponse(fixture("grok/billing_weekly_after_reset.json")))

        val snapshot = fetchSnapshot()

        val weekly = snapshot.windows.single()
        assertEquals(0.0, weekly.usedPercent)
        assertEquals(Instant.parse("2026-04-09T17:44:04.345489Z"), weekly.resetsAt)
        assertEquals("SuperGrok", snapshot.planLabel)
    }

    @Test
    fun `falls back to the monthly budget when there is no weekly period`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_unified.json")),
            monthly = jsonResponse(fixture("grok/billing_monthly.json")),
        )

        val snapshot = fetchSnapshot()

        assertEquals("SuperGrok Heavy", snapshot.planLabel)
        val monthly = snapshot.windows.single()
        assertEquals("monthly", monthly.id)
        assertEquals("Monthly", monthly.label)
        assertEquals(30.0, monthly.usedPercent)
        assertEquals(WindowKind.Monthly, monthly.kind)
        assertEquals(30.days, monthly.length)
        assertEquals(Instant.parse("2026-05-01T00:00:00Z"), monthly.resetsAt)
        assertEquals(listOf(WEEKLY_TARGET, MONTHLY_TARGET), requestedTargets())
    }

    @Test
    fun `does not treat a malformed weekly percentage as zero`() = runTest {
        respond(
            weekly =
                jsonResponse(
                    """
                    {
                      "config": {
                        "creditUsagePercent": "unknown",
                        "currentPeriod": { "end": "2026-04-07T09:00:00Z" }
                      }
                    }
                    """,
                ),
            monthly = jsonResponse("""{"config":{}}"""),
        )

        val failure = assertIs<QuotaResult.Failure>(fetcher.fetch(credentials()))

        assertEquals(QuotaErrorKind.Parse, failure.kind)
        assertEquals(listOf(WEEKLY_TARGET, MONTHLY_TARGET), requestedTargets())
    }

    @Test
    fun `keeps the weekly window when the user profile is malformed`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly_no_tier.json")),
            user = jsonResponse("not-json"),
        )

        val snapshot = fetchSnapshot()

        assertNull(snapshot.planLabel)
        assertEquals(88.0, snapshot.windows.single().usedPercent)
    }

    @Test
    fun `accepts a weekly payload without the config wrapper`() = runTest {
        respond(
            weekly =
                jsonResponse(
                    """
                    {
                      "creditUsagePercent": 12,
                      "currentPeriod": { "end": "2026-04-07T09:00:00Z" }
                    }
                    """,
                ),
        )

        assertEquals(12.0, fetchSnapshot().windows.single().usedPercent)
    }

    @Test
    fun `maps HTTP errors on the weekly and monthly requests`() = runTest {
        respond(weekly = MockResponse(code = 401))
        assertEquals(
            QuotaErrorKind.Auth,
            assertIs<QuotaResult.Failure>(fetcher.fetch(credentials())).kind,
        )

        respond(
            weekly = jsonResponse(fixture("grok/billing_unified.json")),
            monthly = MockResponse(code = 429),
        )
        assertEquals(
            QuotaErrorKind.RateLimited,
            assertIs<QuotaResult.Failure>(fetcher.fetch(credentials())).kind,
        )
    }

    @Test
    fun `maps a transport failure to Network`() = runTest {
        val credentials = credentials()
        server.close()

        val failure = assertIs<QuotaResult.Failure>(fetcher.fetch(credentials))

        assertEquals(QuotaErrorKind.Network, failure.kind)
    }

    @Test
    fun `maps subscription tiers to plan names`() {
        assertEquals("SuperGrok", grokPlanLabel("super_grok"))
        assertEquals("SuperGrok", grokPlanLabel("SUBSCRIPTION_TIER_SUPERGROK"))
        assertEquals("SuperGrok Heavy", grokPlanLabel("SUBSCRIPTION_TIER_SUPER_GROK_HEAVY"))
        assertEquals("X Premium+", grokPlanLabel("x-premium-plus"))
        assertEquals("X Premium", grokPlanLabel("XPREMIUM"))
        assertEquals("Some New Tier", grokPlanLabel("some_new_tier"))
        assertNull(grokPlanLabel("  "))
    }

    @Test
    fun `loads the plan from the settings when billing omits it`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly_no_tier.json")),
            settings = jsonResponse(fixture("grok/settings.json")),
        )

        val snapshot = fetchSnapshot()

        assertEquals("SuperGrok Heavy", snapshot.planLabel)
        assertEquals(listOf(WEEKLY_TARGET, SETTINGS_TARGET), requestedTargets())
    }

    @Test
    fun `adds the Cursor windows when a Cursor sign-in is ready`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly.json")),
            cursorPeriod = jsonResponse(fixture("cursor/current_period_usage.json")),
            cursorSand = jsonResponse(fixture("cursor/sand_usage_status.json")),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        assertEquals(
            listOf("weekly", "cursor-models", "cursor-other-models", "grok-bot"),
            snapshot.windows.map { it.id },
        )
        assertEquals(false, snapshot.cursorReadFailed)
    }

    @Test
    fun `keeps the Grok window and flags the sync when the Cursor read fails`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly.json")),
            cursorPeriod = MockResponse(code = 500),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        assertEquals(listOf("weekly"), snapshot.windows.map { it.id })
        assertEquals(true, snapshot.cursorReadFailed)
    }

    @Test
    fun `asks to sign in again when Cursor refuses the token`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly.json")),
            cursorPeriod = MockResponse(code = 401),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        // The token has not expired, so a refresh hands the same one back and Cursor refuses it
        // again: asking to try again would loop for as long as the token lives.
        assertEquals(listOf("weekly"), snapshot.windows.map { it.id })
        assertEquals(false, snapshot.cursorReadFailed)
        assertEquals(false, snapshot.cursorLinked)
    }

    @Test
    fun `the Cursor windows never take the account's headline from its own window`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_unified.json")),
            monthly = jsonResponse(fixture("grok/billing_monthly.json")),
            cursorPeriod = jsonResponse(fixture("cursor/current_period_usage.json")),
            cursorSand = jsonResponse(fixture("cursor/sand_usage_status.json")),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        // The account is on the monthly fallback and Grok Bot is weekly: without the distinction
        // the card, the pace and the sorting would all follow Cursor's pool instead of the
        // subscription the account is actually on.
        val account = Account("a1", Provider.Grok, "sam")
        assertEquals("monthly", AccountState(account, snapshot).primaryWindow?.id)
        assertEquals(
            listOf("monthly", "cursor-models", "cursor-other-models", "grok-bot"),
            snapshot.windows.map { it.id },
        )
        assertTrue(snapshot.windows.drop(1).all { it.isSecondary })
    }

    @Test
    fun `shows the X Subscription's shared weekly pool once`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_x_subscription.json")),
            cursorPeriod = jsonResponse(fixture("cursor/current_period_usage_x_subscription.json")),
            cursorSand = jsonResponse(fixture("cursor/sand_usage_status_x_subscription.json")),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        // Grok, Cursor and Grok Bot draw on one pool: three bars would be one meter read three
        // ways. The xAI window is the pool's own meter, so it stays, named for all three.
        val shared = snapshot.windows.single()
        assertEquals("weekly", shared.id)
        assertEquals("Weekly · Grok, Cursor and Grok Bot", shared.label)
        assertEquals(61.0, shared.usedPercent)
        // What fills it, biggest first, each product with the colour it always has.
        assertEquals(
            listOf(
                WindowPart("Api", "Cursor & API", 37.0, colorSlot = 0),
                WindowPart("GrokBot", "Grok Bot", 20.0, colorSlot = 1),
                WindowPart("GrokImagine", "Grok Imagine", 3.0, colorSlot = 3),
                WindowPart("GrokChat", "Grok Chat", 1.0, colorSlot = 2),
            ),
            shared.parts,
        )
        assertEquals(true, snapshot.sharesCursorPool)
        assertEquals(true, snapshot.cursorLinked)
        assertEquals(false, snapshot.cursorReadFailed)
    }

    @Test
    fun `names the X Subscription's pool for all three without a Cursor sign-in`() = runTest {
        respond(weekly = jsonResponse(fixture("grok/billing_x_subscription.json")))

        val snapshot = fetchSnapshot()

        assertEquals("Weekly · Grok, Cursor and Grok Bot", snapshot.windows.single().label)
        // Nothing to connect: the pool already counts Cursor.
        assertEquals(true, snapshot.sharesCursorPool)
    }

    @Test
    fun `unified billing alone does not say that Cursor is included`() = runTest {
        // A SuperGrok account on unified billing, from before The X Subscription existed.
        respond(weekly = jsonResponse(fixture("grok/billing_weekly_after_reset.json")))

        val snapshot = fetchSnapshot()

        assertEquals("Weekly", snapshot.windows.single().label)
        assertEquals(false, snapshot.sharesCursorPool)
    }

    @Test
    fun `an account not merged with Cursor shows the Cursor limits beside its own`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly_after_reset.json")),
            user = jsonResponse("""{"cursorMerged":false}"""),
            cursorPeriod = jsonResponse(fixture("cursor/current_period_usage.json")),
            cursorSand = jsonResponse(fixture("cursor/sand_usage_status.json")),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        assertEquals(
            listOf("weekly", "cursor-models", "cursor-other-models", "grok-bot"),
            snapshot.windows.map { it.id },
        )
        assertEquals("Weekly", snapshot.windows.first().label)
        assertEquals(false, snapshot.sharesCursorPool)
    }

    @Test
    fun `an account merged with Cursor has one pool, even with nothing used`() = runTest {
        // Right after a reset the reply lists no products, so only the profile can tell.
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly_after_reset.json")),
            user = jsonResponse("""{"cursorMerged":true}"""),
        )

        val snapshot = fetchSnapshot()

        assertEquals("Weekly · Grok, Cursor and Grok Bot", snapshot.windows.single().label)
        assertEquals(true, snapshot.sharesCursorPool)
    }

    @Test
    fun `the profile decides, not the products`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_x_subscription.json")),
            user = jsonResponse("""{"cursorMerged":false}"""),
        )

        val snapshot = fetchSnapshot()

        assertEquals("Weekly", snapshot.windows.single().label)
        assertEquals(emptyList(), snapshot.windows.single().parts)
        assertEquals(false, snapshot.sharesCursorPool)
    }

    @Test
    fun `names a product it does not know from its id and gives it a colour of its own`() =
        runTest {
            respond(
                weekly =
                    jsonResponse(
                        """{"config":{"isUnifiedBillingUser":true,"creditUsagePercent":30.0,""" +
                            """"currentPeriod":{"start":"2026-11-03T04:10:13Z",""" +
                            """"end":"2026-11-10T04:10:13Z"},"productUsage":[""" +
                            """{"product":"GrokChat","usagePercent":10.0},""" +
                            """{"product":"GrokVoiceMode","usagePercent":20.0},""" +
                            """{"product":"Api","usagePercent":0.0},""" +
                            """{"product":"GrokBot"}]}}""",
                    ),
            )

            val parts = fetchSnapshot().windows.single().parts

            // A product with nothing used, or no share at all, has nothing to show.
            assertEquals(
                listOf(
                    WindowPart("GrokVoiceMode", "Grok Voice Mode", 20.0, colorSlot = 5),
                    WindowPart("GrokChat", "Grok Chat", 10.0, colorSlot = 2),
                ),
                parts,
            )
        }

    @Test
    fun `keeps a weekly Cursor pool apart on other subscriptions`() = runTest {
        respond(
            weekly = jsonResponse(fixture("grok/billing_weekly.json")),
            cursorPeriod = jsonResponse(fixture("cursor/current_period_usage_x_subscription.json")),
            cursorSand = jsonResponse(fixture("cursor/sand_usage_status_x_subscription.json")),
        )

        val snapshot =
            assertIs<QuotaResult.Success>(
                    fetcher.fetch(credentials(CursorSignIn.Ready("cursor-token"))),
                )
                .snapshot

        assertEquals(listOf("weekly", "cursor-models", "grok-bot"), snapshot.windows.map { it.id })
        assertEquals("Weekly", snapshot.windows.first().label)
        // Its product shares are not one pool's breakdown: they do not add up to it.
        assertEquals(emptyList(), snapshot.windows.first().parts)
        assertEquals(false, snapshot.sharesCursorPool)
    }

    @Test
    fun `makes no Cursor requests without a ready Cursor sign-in`() = runTest {
        respond(weekly = jsonResponse(fixture("grok/billing_weekly.json")))

        assertIs<QuotaResult.Success>(fetcher.fetch(credentials(CursorSignIn.Missing)))
        assertIs<QuotaResult.Success>(fetcher.fetch(credentials(CursorSignIn.Unavailable)))

        assertEquals(listOf(WEEKLY_TARGET, WEEKLY_TARGET), requestedTargets())
    }

    private companion object {
        const val WEEKLY_TARGET = "/v1/billing?format=credits"
        const val MONTHLY_TARGET = "/v1/billing"
        const val USER_TARGET = "/v1/user"
        const val SETTINGS_TARGET = "/v1/settings"
        const val CURSOR_PERIOD_TARGET = "/aiserver.v1.DashboardService/GetCurrentPeriodUsage"
        const val CURSOR_SAND_TARGET = "/aiserver.v1.DashboardService/GetSandUsageStatus"
    }
}
