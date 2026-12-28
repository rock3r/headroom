package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenRefresher
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.db.roomResetEvents
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetEvent
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.QuotaFetcher
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetClients
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.first

internal const val ACCOUNT = "account-1"
internal const val REFRESH_TOKEN = "refresh-1"
internal val START: Instant = Instant.parse("2027-01-01T00:00:00Z")

internal fun credential(accessToken: String = "access-1", expiresAt: Instant? = null) =
    StoredCredential(
        provider = Provider.Claude,
        accountId = ACCOUNT,
        kind = CredentialKind.OAuth,
        accessToken = accessToken,
        refreshToken = REFRESH_TOKEN,
        expiresAt = expiresAt,
    )

internal fun state(
    fetchedAt: Instant? = START,
    resetsAt: Instant? = null,
    lastError: QuotaErrorKind? = null,
) =
    AccountState(
        account = Account(ACCOUNT, Provider.Claude, "somebody@example.com"),
        snapshot = fetchedAt?.let { snapshot(it, resetsAt) },
        lastError = lastError,
    )

internal fun snapshot(fetchedAt: Instant, resetsAt: Instant? = null) =
    QuotaSnapshot(
        provider = Provider.Claude,
        accountId = ACCOUNT,
        planLabel = null,
        windows =
            listOf(
                QuotaWindow(
                    id = "five_hour",
                    label = "Session",
                    kind = WindowKind.Session,
                    usedPercent = 40.0,
                    resetsAt = resetsAt,
                    length = 5.hours,
                ),
            ),
        fetchedAt = fetchedAt,
    )

/** Claude, as far as the hub's tests need it. It gives new tokens and [answer]. */
internal class FakeClaude(
    private val now: () -> Instant,
    override val provider: Provider = Provider.Claude,
) : QuotaFetcher, TokenRefresher {
    val fetches = mutableListOf<Pair<Instant, String>>()
    var refreshes = 0
    var beforeNewTokens: suspend () -> Unit = {}
    var answer: suspend () -> QuotaResult = {
        QuotaResult.Success(snapshot(now()).copy(provider = provider))
    }

    fun access(resets: ResetClients = ResetClients.None): ProviderAccess =
        ProviderAccess(
            AuthMethods(http = { error("No sign-in in this test") }),
            mapOf(provider to this),
            QuotaFetchers(listOf(this)),
            resets,
        )

    override suspend fun fetch(credentials: ProviderCredentials): QuotaResult {
        fetches += now() to credentials.accessToken
        return answer()
    }

    override suspend fun refresh(credential: StoredCredential): TokenSet {
        refreshes++
        beforeNewTokens()
        return TokenSet(
            provider = provider,
            kind = CredentialKind.OAuth,
            accessToken = "access-new",
            refreshToken = "refresh-new",
            expiresAt = null,
        )
    }
}

internal suspend fun HubDatabase.events(now: () -> Instant): List<ResetEvent> =
    roomResetEvents(quotaDao(), now).events(Instant.DISTANT_PAST).first()
