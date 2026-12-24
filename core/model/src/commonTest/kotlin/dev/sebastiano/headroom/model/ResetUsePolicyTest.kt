package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ResetUsePolicyTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val soon = now + 20.minutes

    private fun window(
        id: String,
        kind: WindowKind,
        used: Double,
        resetsAt: Instant? = now + 48.hours,
    ) = QuotaWindow(id, id, kind, used, resetsAt, length = null)

    private val session = window("five_hour", WindowKind.Session, 100.0, now + 3.hours)
    private val weekly = window("seven_day", WindowKind.Weekly, 100.0)
    private val fable = window("weekly_scoped_fable", WindowKind.Weekly, 100.0)

    private fun QuotaWindow.at(used: Double) = copy(usedPercent = used)

    private fun pool(
        scope: ResetScope,
        expiries: List<Instant> = listOf(soon),
        available: Int = 1,
        status: ResetPoolStatus = ResetPoolStatus.Ready,
        id: String = "pool",
    ) = ResetPool(id, "Resets", available, scope, expiries, status = status)

    private fun state(
        provider: Provider,
        windows: List<QuotaWindow>,
        vararg pools: ResetPool,
        error: QuotaErrorKind? = null,
    ) =
        AccountState(
            Account(id = "a", provider = provider, label = "sam@example.com"),
            QuotaSnapshot(
                provider = provider,
                accountId = "a",
                planLabel = null,
                windows = windows,
                fetchedAt = now,
                resets = ResetAvailability(pools.toList()),
            ),
            lastError = error,
        )

    private val bothClaude = ResetScope.ofWindows("five_hour", "seven_day")
    private val onlyFable = ResetScope.ofWindows("weekly_scoped_fable")
    private val codexScope = ResetScope.of(WindowKind.Session, WindowKind.Weekly)

    private fun due(state: AccountState, minutes: Int = 30) =
        ResetUsePolicy.expiring(listOf(state), minutes.minutes, now)

    private fun offers(state: AccountState) = ResetUsePolicy.offers(listOf(state), now)

    // Using a reset that is about to expire

    @Test
    fun `a reset is used once it expires within the chosen time`() {
        val state = state(Provider.Codex, listOf(weekly.at(40.0)), pool(codexScope))

        assertEquals(listOf(soon), due(state, minutes = 30).map { it.expiresAt })
        assertEquals(emptyList(), due(state, minutes = 15))
    }

    @Test
    fun `an expired reset and one without a date are left alone`() {
        val windows = listOf(weekly.at(40.0))

        assertEquals(
            emptyList(),
            due(state(Provider.Codex, windows, pool(codexScope, listOf(now - 1.minutes)))),
        )
        assertEquals(
            emptyList(),
            due(state(Provider.Codex, windows, pool(codexScope, emptyList()))),
        )
    }

    /** The request could arrive after it expired, and the provider would use the next one. */
    @Test
    fun `a reset that expires in a moment is left alone`() {
        fun count(left: Duration) =
            due(
                    state(
                        Provider.Codex,
                        listOf(weekly.at(40.0)),
                        pool(codexScope, listOf(now + left)),
                    ),
                )
                .size

        assertEquals(1, count(2.minutes))
        assertEquals(0, count(2.minutes - 1.seconds))
    }

    @Test
    fun `only the reset that a redeem takes counts`() {
        val pool = pool(codexScope, listOf(soon + 3.minutes, soon), available = 2)

        assertEquals(
            listOf(soon),
            due(state(Provider.Codex, listOf(weekly.at(40.0)), pool)).map { it.expiresAt },
        )
    }

    @Test
    fun `a reset that would give nothing back is not used`() {
        val claude = listOf(weekly.at(70.0), fable.at(0.0))

        assertEquals(emptyList(), due(state(Provider.Claude, claude, pool(onlyFable))))
        assertEquals(1, due(state(Provider.Claude, claude, pool(bothClaude))).size)
    }

    @Test
    fun `a reset that cannot be used now is left alone`() {
        val windows = listOf(weekly.at(40.0))
        for (status in ResetPoolStatus.entries - ResetPoolStatus.Ready) {
            assertEquals(
                emptyList(),
                due(state(Provider.Claude, windows, pool(bothClaude, status = status))),
                "$status",
            )
        }
        assertEquals(emptyList(), due(state(Provider.Copilot, windows, pool(codexScope))))
    }

    @Test
    fun `a reset that needs a sign-in first says so`() {
        val windows = listOf(weekly.at(40.0))
        fun reset(error: QuotaErrorKind?) =
            due(state(Provider.Codex, windows, pool(codexScope), error = error)).single()

        assertTrue(reset(QuotaErrorKind.Auth).needsSignIn)
        assertFalse(reset(null).needsSignIn)
    }

    @Test
    fun `a reset is known by its account and pool and by about when it expires`() {
        val windows = listOf(weekly.at(40.0))
        fun reset(expiry: Instant, count: Int = 1, pool: String = "pool") =
            due(
                    state(
                        Provider.Claude,
                        windows,
                        pool(bothClaude, List(count) { expiry }, count, id = pool),
                    ),
                )
                .single()
        val key = reset(soon).key

        assertTrue(reset(soon + 2.seconds).isKnownAs(key))
        // Another reset that came in does not make this one new.
        assertTrue(reset(soon, count = 2).isKnownAs(key))
        assertFalse(reset(soon + 5.minutes).isKnownAs(key))
        assertFalse(reset(soon, pool = "other").isKnownAs(key))
    }

    // Offering a reset when a limit runs out

    @Test
    fun `a limit that ran out offers the reset that restores it`() {
        val offer =
            offers(state(Provider.Codex, listOf(session.at(30.0), weekly), pool(codexScope)))

        assertEquals("pool", offer.single().pool.id)
        assertEquals(listOf("seven_day"), offer.single().restored.map { it.id })
        assertEquals(weekly.resetsAt, offer.single().backAt)
    }

    @Test
    fun `nothing is offered below the limit or without a usable reset`() {
        assertEquals(
            emptyList(),
            offers(state(Provider.Codex, listOf(weekly.at(99.0)), pool(codexScope))),
        )
        assertEquals(emptyList(), offers(state(Provider.Codex, listOf(weekly))))
        assertEquals(
            emptyList(),
            offers(
                state(
                    Provider.Claude,
                    listOf(weekly),
                    pool(bothClaude, status = ResetPoolStatus.Paused),
                ),
            ),
        )
    }

    @Test
    fun `a reset for one model is not offered when the whole account is out`() {
        assertEquals(
            emptyList(),
            offers(state(Provider.Claude, listOf(weekly, fable), pool(onlyFable))),
        )
        assertEquals(
            emptyList(),
            offers(state(Provider.Claude, listOf(session, fable), pool(onlyFable))),
        )
    }

    @Test
    fun `a reset for one model is offered when only that model is out`() {
        val offer =
            offers(state(Provider.Claude, listOf(weekly.at(60.0), fable), pool(onlyFable))).single()

        assertEquals(listOf("weekly_scoped_fable"), offer.restored.map { it.id })
    }

    @Test
    fun `a reset for the whole account is not offered for a model it leaves out`() {
        assertEquals(
            emptyList(),
            offers(state(Provider.Claude, listOf(weekly.at(60.0), fable), pool(bothClaude))),
        )
        // Codex names kinds of limits, which are the account's own, not those of an extra model.
        val spark = window("codex_spark:secondary_window", WindowKind.Weekly, 100.0)
        assertEquals(
            emptyList(),
            offers(state(Provider.Codex, listOf(weekly.at(60.0), spark), pool(codexScope))),
        )
    }

    @Test
    fun `a reset that leaves another account limit used up is not offered`() {
        val fiveHour = ResetScope.of(WindowKind.Session)

        assertEquals(
            emptyList(),
            offers(state(Provider.ZAi, listOf(session, weekly), pool(fiveHour))),
        )
        assertEquals(
            1,
            offers(state(Provider.ZAi, listOf(session, weekly.at(50.0)), pool(fiveHour))).size,
        )
    }

    @Test
    fun `a model that stays out is named`() {
        val offer = offers(state(Provider.Claude, listOf(weekly, fable), pool(bothClaude))).single()

        assertEquals(listOf("seven_day"), offer.restored.map { it.id })
        assertEquals(listOf("weekly_scoped_fable"), offer.stillOut.map { it.id })
    }

    @Test
    fun `a reset that does not say what it restores is not offered`() {
        assertEquals(
            emptyList(),
            offers(state(Provider.Claude, listOf(weekly), pool(ResetScope.Unknown))),
        )
    }

    @Test
    fun `nothing is offered on numbers that may be old`() {
        val state = state(Provider.Codex, listOf(weekly), pool(codexScope))
        val unread = state.copy(snapshot = state.snapshot!!.copy(resetsReadFailed = true))

        assertEquals(1, offers(state).size)
        assertEquals(emptyList(), offers(state.copy(lastError = QuotaErrorKind.Network)))
        assertEquals(emptyList(), offers(unread))
    }

    @Test
    fun `a Claude limit that Headroom does not know counts for the whole account`() {
        val new = window("monthly_total", WindowKind.Monthly, 100.0)

        assertEquals(
            emptyList(),
            offers(state(Provider.Claude, listOf(new, fable), pool(onlyFable))),
        )
    }

    @Test
    fun `an offer lasts until the limit is clearly back`() {
        val state = state(Provider.Codex, listOf(weekly), pool(codexScope))
        val key = offers(state).single().key
        fun lasts(state: AccountState?) = ResetUsePolicy.isStillOut(key, listOfNotNull(state), now)
        fun with(window: QuotaWindow) = state(Provider.Codex, listOf(window), pool(codexScope))

        assertTrue(lasts(state))
        assertTrue(lasts(with(weekly.at(99.0))))
        assertTrue(lasts(with(weekly.at(20.0)).copy(lastError = QuotaErrorKind.Network)))
        assertFalse(lasts(with(weekly.at(20.0))))
        assertFalse(lasts(with(weekly.copy(resetsAt = now - 1.minutes))))
        assertFalse(lasts(null))
    }

    @Test
    fun `a limit that is back in a few minutes is not worth a reset`() {
        val almost = session.copy(resetsAt = now + 10.minutes)

        assertEquals(
            emptyList(),
            offers(state(Provider.Codex, listOf(almost, weekly.at(50.0)), pool(codexScope))),
        )
    }

    @Test
    fun `the reset that expires first is offered`() {
        val later = pool(bothClaude, listOf(soon + 5.hours), id = "later")
        val sooner = pool(bothClaude, listOf(soon), id = "sooner")

        assertEquals(
            "sooner",
            offers(state(Provider.Claude, listOf(weekly), later, sooner)).single().pool.id,
        )
    }
}
