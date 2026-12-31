package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetScope
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.html.body
import kotlinx.html.html
import kotlinx.html.stream.createHTML

class CheckResetsPageTest {
    private val now = START

    @Test
    fun `each account shows the resets that the user must check`() {
        val pool =
            ResetPool(
                id = "week",
                label = "Weekly reset",
                available = 3,
                scope = ResetScope.Unknown,
                expiries = listOf(now + 9.days, now + 3.days, now + 3.days),
            )
        val page = page(account("a", ResetAvailability(listOf(pool))))
        assertContains(page, "Weekly reset")
        assertContains(page, "2 expire in 3 days")
        assertContains(page, "1 expires in 9 days")
        assertEquals(listOf("a"), confirmed(page))
    }

    @Test
    fun `the accounts without spare resets are one closed line`() {
        val empty = ResetPool("week", "Weekly reset", available = 0, scope = ResetScope.Unknown)
        val page =
            page(
                account("a", null),
                account("b", ResetAvailability.None),
                account("c", ResetAvailability(listOf(empty))),
            )
        assertContains(page, "<details><summary>3 accounts without spare resets</summary>")
        assertFalse("No spare resets" in page)
        assertFalse("devices" in page)
        assertFalse("Weekly reset" in page)
        assertEquals(listOf("a", "b", "c"), confirmed(page))
    }

    @Test
    fun `the accounts with something to check come first`() {
        val pool = ResetPool("week", "Weekly reset", available = 1, scope = ResetScope.Unknown)
        val page = page(account("a", null), account("b", ResetAvailability(listOf(pool))))
        assertTrue(page.indexOf("Weekly reset") < page.indexOf("1 account without spare resets"))
    }

    @Test
    fun `the user can only check resets that the hub has read`() {
        val read = account("a", null)
        assertTrue(read.canCheckResets)
        assertFalse(read.copy(needsCheck = false).canCheckResets)
        assertFalse(HubAccount(state(fetchedAt = null), needsCheck = true).canCheckResets)
        val snapshot = snapshot(START).copy(resetsReadFailed = true)
        assertFalse(read.copy(state = read.state.copy(snapshot = snapshot)).canCheckResets)
        val hidden = ResetAvailability(emptyList(), requiresSignIn = true)
        assertFalse(account("a", hidden).canCheckResets)
    }

    @Test
    fun `resets that wait say so`() {
        val page = page(account("a", launch))
        assertContains(page, "1 ready")
        assertContains(page, "1 queued")
    }

    @Test
    fun `the card of an account shows its spare resets`() {
        val card = card(launch)
        assertContains(card, "Spare resets")
        assertContains(card, "1 ready, 2 queued")
        assertContains(card, "The first one expires in 69 days")
        assertContains(card(ResetAvailability.None), "None")
        assertFalse("Spare resets" in card(null))
        assertFalse(
            "Spare resets" in card(ResetAvailability(emptyList(), requiresSignIn = true)),
        )
    }

    @Test
    fun `a date that has passed or is missing has its own words`() {
        val pool =
            ResetPool(
                id = "week",
                label = "Weekly reset",
                available = 2,
                scope = ResetScope.Unknown,
                expiries = listOf(now),
            )
        val page = page(account("a", ResetAvailability(listOf(pool))))
        assertContains(page, "1 expires now")
        assertContains(page, "1 without an expiry date")
    }

    private val launch =
        ResetAvailability(
            listOf(ResetPoolStatus.Ready, ResetPoolStatus.Queued, ResetPoolStatus.Queued)
                .mapIndexed { index, status ->
                    ResetPool(
                        id = "$index",
                        label = "One Fable reset",
                        available = 1,
                        scope = ResetScope.Unknown,
                        expiries = listOf(now + 69.days),
                        status = status,
                    )
                },
        )

    private fun card(resets: ResetAvailability?): String =
        createHTML().html {
            body {
                accountsSection(listOf(account("a", resets))) {
                    (now.toEpochMilliseconds() - it).milliseconds
                }
            }
        }

    private fun account(id: String, resets: ResetAvailability?): HubAccount {
        val state = state()
        return HubAccount(
            state.copy(
                account = state.account.copy(id = id),
                snapshot = snapshot(START).copy(resets = resets),
            ),
            needsCheck = true,
        )
    }

    private fun page(vararg accounts: HubAccount): String =
        createHTML().html {
            checkResetsPage(accounts.toList()) { (now.toEpochMilliseconds() - it).milliseconds }
        }

    private fun confirmed(page: String): List<String> =
        Regex("""name="id" value="(.)"""").findAll(page).map { it.groupValues[1] }.toList()
}
